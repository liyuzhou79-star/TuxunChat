package com.tuxunchat.android.util

import android.annotation.SuppressLint
import android.content.Context
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * One-shot current-location fetch for location messages (§18.11):
 * the system LocationManager's current-location request (API 30+)
 * with a last-known fallback, plus a best-effort reverse-geocoded
 * address line. No background tracking, no stored history — the
 * coordinates are taken once, when the user taps "Location".
 * Callers must hold a location permission before calling.
 */
object LocationHelper {

    data class Fix(val lat: Double, val lng: Double, val address: String)

    @SuppressLint("MissingPermission")
    suspend fun currentFix(context: Context): Fix? {
        val appContext = context.applicationContext
        val manager = appContext.getSystemService(LocationManager::class.java)
            ?: return null
        val provider = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER
        ).firstOrNull { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
            ?: return null
        val location: Location? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // §125.3: getCurrentLocation has no timeout of its own —
            // without one a slow GPS leaves the picker hanging on the
            // Beijing default with no word either way. 15 s, then the
            // last-known fallback below.
            kotlinx.coroutines.withTimeoutOrNull(15_000L) {
                suspendCancellableCoroutine { cont ->
                    try {
                        manager.getCurrentLocation(
                            provider,
                            null,
                            appContext.mainExecutor
                        ) { loc ->
                            if (cont.isActive) cont.resume(loc)
                        }
                    } catch (e: Exception) {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            } ?: runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
        } else {
            runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
        }
        val loc = location ?: return null
        val address = reverseGeocode(appContext, loc.latitude, loc.longitude)
        return Fix(loc.latitude, loc.longitude, address)
    }

    /** Public wrapper for the map picker (§76.6). */
    suspend fun addressFor(context: Context, lat: Double, lng: Double): String =
        reverseGeocode(context, lat, lng)

    /**
     * Forward geocoding for the picker's search box (§76.6):
     * the system's geocoder, first hit only. Null when the device
     * has no geocoder backend or the name resolves to nothing —
     * the picker says so honestly and the map stays draggable.
     */
    suspend fun searchPlace(context: Context, query: String): Fix? =
        withContext(Dispatchers.IO) {
            runCatching {
                val geocoder = Geocoder(context, Locale.getDefault())
                @Suppress("DEPRECATION")
                val results = geocoder.getFromLocationName(query, 1)
                val first = results?.firstOrNull() ?: return@runCatching null
                Fix(
                    first.latitude,
                    first.longitude,
                    first.getAddressLine(0)?.takeIf { it.isNotBlank() } ?: ""
                )
            }.getOrNull()
        }

    /** Best-effort address text; empty when the geocoder has nothing. */
    private suspend fun reverseGeocode(
        context: Context,
        lat: Double,
        lng: Double
    ): String = withContext(Dispatchers.IO) {
        runCatching {
            val geocoder = Geocoder(context, Locale.getDefault())
            @Suppress("DEPRECATION")
            val results = geocoder.getFromLocation(lat, lng, 1)
            val first = results?.firstOrNull()
            first?.getAddressLine(0)?.takeIf { it.isNotBlank() } ?: ""
        }.getOrDefault("")
    }
}
