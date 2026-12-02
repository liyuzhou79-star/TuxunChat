package com.tuxunchat.android.util

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Saves the QR card image into the public Download/TuxunChat folder
 * through MediaStore, publishing with IS_PENDING so the gallery sees
 * it only once the bytes are fully written. Returns false on any
 * failure — callers must tell the user, never fail silently.
 */
object QrSave {

    /**
     * Saves an arbitrary bitmap (e.g. a TCPay receive code, §85.4)
     * to the Downloads/TuxunChat folder. Unlike [saveQrCard] this
     * does not rebuild a friend-code card — the caller supplies the
     * exact bitmap to store.
     */
    suspend fun saveBitmap(
        context: Context,
        bitmap: android.graphics.Bitmap,
        filePrefix: String
    ): Boolean =
        withContext(Dispatchers.IO) {
            try {
                val resolver = context.contentResolver
                val fileName = "$filePrefix-${System.currentTimeMillis() / 1000}.png"
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "image/png")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.Downloads.RELATIVE_PATH, "Download/TuxunChat")
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: return@withContext false
                var published = false
                try {
                    val stream = resolver.openOutputStream(uri, "w")
                        ?: return@withContext false
                    stream.use { out ->
                        if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                            return@withContext false
                        }
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val done = ContentValues().apply {
                            put(MediaStore.Downloads.IS_PENDING, 0)
                        }
                        resolver.update(uri, done, null, null)
                    }
                    published = true
                    true
                } finally {
                    if (!published) {
                        resolver.delete(uri, null, null)
                    }
                }
            } catch (e: Exception) {
                false
            }
        }

    suspend fun saveQrCard(
        context: Context,
        payloadId: String,
        displayName: String,
        handle: String = payloadId
    ): Boolean =
        withContext(Dispatchers.IO) {
            try {
                val bitmap = QrBitmap.cardBitmap(payloadId, displayName, handle = handle)
                    ?: return@withContext false
                val resolver = context.contentResolver
                val fileName = "tuxunchat-qr-$payloadId-${System.currentTimeMillis() / 1000}.png"
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "image/png")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.Downloads.RELATIVE_PATH, "Download/TuxunChat")
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: return@withContext false
                var published = false
                try {
                    val stream = resolver.openOutputStream(uri, "w")
                        ?: return@withContext false
                    stream.use { out ->
                        if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                            return@withContext false
                        }
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val done = ContentValues().apply {
                            put(MediaStore.Downloads.IS_PENDING, 0)
                        }
                        resolver.update(uri, done, null, null)
                    }
                    published = true
                    true
                } finally {
                    if (!published) {
                        runCatching { resolver.delete(uri, null, null) }
                    }
                }
            } catch (e: Exception) {
                false
            }
        }
}
