package com.tuxunchat.android.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.ByteArrayOutputStream

/**
 * Shrinks a picked or captured photo before it is encrypted and sent:
 * longest edge capped at [MAX_EDGE], re-encoded as JPEG. Keeps chat
 * images small without any visible quality loss on phone screens.
 */
object ImageShrink {

    const val MAX_EDGE = 1600
    private const val JPEG_QUALITY = 82

    /** Reads [uri] and returns shrunk JPEG bytes, or null when unreadable. */
    fun readAndShrink(context: Context, uri: Uri): ByteArray? {
        val raw = try {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (e: Exception) {
            null
        } ?: return null
        return shrinkToJpeg(raw)
    }

    fun shrinkToJpeg(raw: ByteArray): ByteArray? {
        val bitmap = try {
            BitmapFactory.decodeByteArray(raw, 0, raw.size)
        } catch (e: Exception) {
            null
        } ?: return null
        val longest = maxOf(bitmap.width, bitmap.height)
        val scaled = if (longest > MAX_EDGE) {
            val ratio = MAX_EDGE.toFloat() / longest
            val width = (bitmap.width * ratio).toInt().coerceAtLeast(1)
            val height = (bitmap.height * ratio).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(bitmap, width, height, true)
        } else {
            bitmap
        }
        val out = ByteArrayOutputStream()
        val ok = scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        if (scaled !== bitmap) scaled.recycle()
        bitmap.recycle()
        return if (ok) out.toByteArray() else null
    }
}
