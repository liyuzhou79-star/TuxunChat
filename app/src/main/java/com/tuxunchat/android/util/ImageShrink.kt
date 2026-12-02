package com.tuxunchat.android.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * Prepares photos before they leave the device: EXIF orientation is
 * baked into the pixels (so pictures shot sideways show upright
 * everywhere), the longest edge is capped and everything is
 * re-encoded as JPEG. Used by chat images, moment images, avatars
 * and covers — one pipeline, one behaviour.
 */
object ImageShrink {

    const val MAX_EDGE = 1600
    private const val JPEG_QUALITY = 82
    private const val AVATAR_QUALITY = 85

    /** Reads [uri] and returns shrunk, upright JPEG bytes, or null when unreadable. */
    fun readAndShrink(context: Context, uri: Uri): ByteArray? {
        // §54 F6: Throwable, not Exception — reading a huge picked
        // file can die with OutOfMemoryError before any decode runs,
        // and this file's own rule is that preparation failures
        // degrade to "not sent", never crash.
        val raw = try {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (e: Throwable) {
            null
        } ?: return null
        return shrinkToJpeg(raw)
    }

    fun shrinkToJpeg(raw: ByteArray): ByteArray? {
        val bitmap = decodeUpright(raw) ?: return null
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

    /**
     * Avatar pipeline: orientation corrected, centre-cropped to a
     * square and scaled to [ProfileMediaPaths.AVATAR_SIZE_PX].
     */
    fun makeAvatarJpeg(raw: ByteArray): ByteArray? {
        val bitmap = decodeUpright(raw) ?: return null
        val side = minOf(bitmap.width, bitmap.height)
        val left = (bitmap.width - side) / 2
        val top = (bitmap.height - side) / 2
        val square = Bitmap.createBitmap(bitmap, left, top, side, side)
        val target = ProfileMediaPaths.AVATAR_SIZE_PX
        val scaled = if (square.width != target) {
            Bitmap.createScaledBitmap(square, target, target, true)
        } else {
            square
        }
        val out = ByteArrayOutputStream()
        val ok = scaled.compress(Bitmap.CompressFormat.JPEG, AVATAR_QUALITY, out)
        if (scaled !== square) scaled.recycle()
        if (square !== bitmap) square.recycle()
        bitmap.recycle()
        return if (ok) out.toByteArray() else null
    }

    /** Uri variant of [makeAvatarJpeg] for the photo picker. */
    fun readAndMakeAvatar(context: Context, uri: Uri): ByteArray? {
        // §54 F6: same Throwable rule as [readAndShrink].
        val raw = try {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (e: Throwable) {
            null
        } ?: return null
        return makeAvatarJpeg(raw)
    }

    /**
     * Decodes [raw] and rotates/flips it upright according to its
     * EXIF orientation tag. Returns the (possibly same) bitmap, or
     * null when the bytes are not a decodable image.
     *
     * The decode is two-pass and bounded (design card §17.1): the
     * bounds are read first and a sample size chosen so the decoded
     * bitmap stays near [DECODE_TARGET_EDGE]. A full-size decode of
     * a modern phone photo (50MP+) needs hundreds of MB and dies
     * with OutOfMemoryError — an Error, not an Exception — which is
     * why every entry point here catches Throwable: a picture that
     * cannot be prepared must degrade to "not sent", never crash.
     */
    private fun decodeUpright(raw: ByteArray): Bitmap? {
        val bitmap = try {
            decodeBounded(raw)
        } catch (e: Throwable) {
            null
        } ?: return null
        val orientation = try {
            ExifInterface(ByteArrayInputStream(raw))
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } catch (e: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
        if (ExifOrientation.isUpright(orientation)) return bitmap
        val transform = ExifOrientation.transformFor(orientation)
        val matrix = Matrix()
        if (transform.rotateDegrees != 0) {
            matrix.postRotate(transform.rotateDegrees.toFloat())
        }
        if (transform.flipHorizontal || transform.flipVertical) {
            matrix.postScale(
                if (transform.flipHorizontal) -1f else 1f,
                if (transform.flipVertical) -1f else 1f
            )
        }
        val rotated = try {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        } catch (e: Throwable) {
            null
        } ?: return bitmap
        if (rotated !== bitmap) bitmap.recycle()
        return rotated
    }

    /** Longest edge the preparation decode aims for; the final cap is [MAX_EDGE]. */
    private const val DECODE_TARGET_EDGE = 2048

    /**
     * Bounds-first sampled decode of [raw] (design card §17.1), also
     * used by the read-only image surfaces (moment grids, remote
     * cache) with a smaller [targetEdge]. Null when undecodable.
     */
    fun decodeBounded(raw: ByteArray, targetEdge: Int = DECODE_TARGET_EDGE): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        while (longest / (sample * 2) >= targetEdge) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(raw, 0, raw.size, options)
    }
}
