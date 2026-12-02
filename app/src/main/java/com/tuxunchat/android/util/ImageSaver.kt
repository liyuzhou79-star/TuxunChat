package com.tuxunchat.android.util

import android.content.ContentValues
import android.content.Context
import android.provider.MediaStore

/**
 * Saves decrypted image bytes to the device gallery (§59.17's
 * save button). MediaStore with IS_PENDING publishing, the same
 * shape as [QrSave]: the gallery sees the file only once it is
 * fully written. The MIME type follows the actual bytes (GIF /
 * WebP / PNG / JPEG), so an animated image saves as an animation,
 * not a flattened frame.
 */
object ImageSaver {

    fun saveToGallery(context: Context, bytes: ByteArray): Boolean {
        val (mime, ext) = when {
            bytes.size >= 4 && bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() ->
                "image/gif" to "gif"
            bytes.size >= 12 && bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() ->
                "image/webp" to "webp"
            bytes.size >= 4 && bytes[1] == 'P'.code.toByte() && bytes[2] == 'N'.code.toByte() ->
                "image/png" to "png"
            else -> "image/jpeg" to "jpg"
        }
        val name = "tuxunchat_${System.currentTimeMillis()}.$ext"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, mime)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/TuxunChat")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val resolver = context.contentResolver
        val uri = runCatching {
            resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        }.getOrNull() ?: return false
        val written = runCatching {
            resolver.openOutputStream(uri)?.use { it.write(bytes) }
            true
        }.getOrDefault(false)
        if (!written) {
            runCatching { resolver.delete(uri, null, null) }
            return false
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            runCatching { resolver.update(uri, values, null, null) }
        }
        return true
    }
}
