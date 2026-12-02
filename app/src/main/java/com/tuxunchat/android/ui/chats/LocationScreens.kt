package com.tuxunchat.android.ui.chats

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.LocationData
import com.tuxunchat.android.data.LocationPickBus
import com.tuxunchat.android.data.LocationViewBus
import com.tuxunchat.android.util.LocationHelper
import java.io.File
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker

/**
 * Map plumbing shared by the picker and the viewer (§76.6):
 * OpenStreetMap through osmdroid — open source, no key, no
 * account. Tiles are fetched from OSM's public tile servers when
 * the map is on screen (and cached in the app's cache dir); the
 * pages carry a line saying exactly that. Coordinates stay
 * WGS-84 end to end — the system fix, the map and the message
 * envelope all speak the same system.
 */
private fun configuredMap(context: android.content.Context): MapView {
    Configuration.getInstance().apply {
        userAgentValue = context.packageName
        tileFileSystemCacheDirectory = File(context.cacheDir, "osmdroid")
    }
    return MapView(context).apply {
        setTileSource(TileSourceFactory.MAPNIK)
        setMultiTouchControls(true)
    }
}

/**
 * The location picker (§76.6): a real map replaces the old
 * "send wherever I happen to be" tap. Drag to move the pin (the
 * pin is the map's centre), search a place name, or jump back to
 * the current fix; the bottom card shows the picked point's
 * address and the send button seals it into the existing location
 * envelope, unchanged.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocationPickerScreen(app: TuxunChatApp, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val target = remember { LocationPickBus.consume() }
    val mapView = remember { configuredMap(context) }
    var address by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var searchFailed by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var geoJob by remember { mutableStateOf<Job?>(null) }
    val sendFailedText = stringResource(R.string.chat_send_failed)

    fun refreshAddress(center: org.osmdroid.api.IGeoPoint) {
        geoJob?.cancel()
        geoJob = scope.launch {
            delay(600)
            address = LocationHelper.addressFor(
                context, center.latitude, center.longitude
            )
        }
    }

    DisposableEffect(mapView) {
        mapView.controller.setZoom(16.0)
        mapView.controller.setCenter(GeoPoint(39.9042, 116.4074))
        mapView.onResume()
        val listener = object : MapListener {
            override fun onScroll(event: ScrollEvent?): Boolean {
                refreshAddress(mapView.mapCenter)
                return false
            }

            override fun onZoom(event: ZoomEvent?): Boolean = false
        }
        mapView.addMapListener(listener)
        onDispose {
            mapView.removeMapListener(listener)
            mapView.onPause()
            mapView.onDetach()
        }
    }
    LaunchedEffect(Unit) {
        val fix = LocationHelper.currentFix(context)
        if (fix != null) {
            mapView.controller.animateTo(GeoPoint(fix.lat, fix.lng))
            address = fix.address
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.loc_pick_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.common_back)
                        )
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text(stringResource(R.string.loc_search_hint)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = {
                        val text = query.trim()
                        if (text.isEmpty()) return@IconButton
                        scope.launch {
                            val hit = LocationHelper.searchPlace(context, text)
                            if (hit == null) {
                                searchFailed = true
                            } else {
                                searchFailed = false
                                mapView.controller.animateTo(
                                    GeoPoint(hit.lat, hit.lng)
                                )
                                address = hit.address
                            }
                        }
                    }
                ) {
                    Icon(
                        Icons.Filled.Search,
                        contentDescription = stringResource(R.string.loc_search_hint)
                    )
                }
            }
            if (searchFailed) {
                Text(
                    stringResource(R.string.loc_search_not_found),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                AndroidView(
                    factory = { mapView },
                    modifier = Modifier.fillMaxSize()
                )
                Icon(
                    Icons.Filled.Place,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .offset(y = (-20).dp)
                        .size(40.dp)
                )
                SmallFloatingActionButton(
                    onClick = {
                        scope.launch {
                            val fix = LocationHelper.currentFix(context)
                            if (fix != null) {
                                mapView.controller.animateTo(
                                    GeoPoint(fix.lat, fix.lng)
                                )
                                address = fix.address
                            }
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(16.dp)
                ) {
                    Icon(
                        Icons.Filled.MyLocation,
                        contentDescription = stringResource(R.string.loc_my_location)
                    )
                }
            }
            Surface(tonalElevation = 2.dp) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                ) {
                    Text(
                        address.ifBlank {
                            stringResource(R.string.loc_pick_no_address)
                        },
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        stringResource(R.string.loc_tiles_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        enabled = !sending && target != null,
                        onClick = {
                            val center = mapView.mapCenter
                            val data = LocationData(
                                lat = center.latitude,
                                lng = center.longitude,
                                address = address
                            )
                            sending = true
                            scope.launch {
                                val ok = when (val t = target) {
                                    is LocationPickBus.Target.Peer ->
                                        app.chat.sendLocation(t.id, data)
                                    is LocationPickBus.Target.Group ->
                                        app.groups.sendLocation(t.id, data)
                                    null -> false
                                }
                                sending = false
                                if (ok) {
                                    onBack()
                                } else {
                                    snackbar.showSnackbar(sendFailedText)
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.loc_send))
                    }
                }
            }
        }
    }
}

/**
 * The location viewer (§76.6): tapping a location message opens
 * the point on the map in-app (it used to throw the user out to
 * whatever external app answered a geo: intent). Read-only.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocationViewScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val data = remember { LocationViewBus.consume() }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.loc_view_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.common_back)
                        )
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (data == null) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(stringResource(R.string.loc_view_missing))
                }
            } else {
                val mapView = remember {
                    configuredMap(context).also { map ->
                        val point = GeoPoint(data.lat, data.lng)
                        map.controller.setZoom(16.0)
                        map.controller.setCenter(point)
                        val marker = Marker(map)
                        marker.position = point
                        marker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                        marker.title = data.address
                        map.overlays.add(marker)
                    }
                }
                DisposableEffect(mapView) {
                    mapView.onResume()
                    onDispose {
                        mapView.onPause()
                        mapView.onDetach()
                    }
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    AndroidView(
                        factory = { mapView },
                        modifier = Modifier.fillMaxSize()
                    )
                }
                Surface(tonalElevation = 2.dp) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                    ) {
                        Text(
                            data.address.ifBlank {
                                "%.5f, %.5f".format(data.lat, data.lng)
                            },
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            stringResource(R.string.loc_tiles_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
