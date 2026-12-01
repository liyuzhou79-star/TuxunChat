package com.tuxunchat.android.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import java.io.ByteArrayInputStream

/**
 * Still-image QR decoding for the scan page's album import
 * (design card §27.1). The ladder follows the same idea as our
 * TuxunQR still pipeline — try the picture as-is, then inverted,
 * then rotated, then rescaled — re-implemented here on the ZXing
 * core this app already ships; no new dependency.
 *
 * The ladder itself ([decodeLuminance]) is pure: a luminance byte
 * array in, the decoded text (or null) out, so unit tests can feed
 * it synthetic codes. The Android glue only turns a picked image
 * into luminance: bounded decode first (a full-size phone photo
 * would OOM), EXIF orientation baked in, then pixels.
 */
object QrStillDecode {

    sealed interface Result {
        data class Found(val text: String) : Result
        data object NoCode : Result
        data object Unreadable : Result
    }

    /** Longest edge the still decode works at; bigger photos are sampled down first. */
    private const val DECODE_TARGET_EDGE = 3000

    /** Above this longest edge a half-size pass joins the ladder. */
    private const val DOWNSCALE_FROM = 1200

    /** Below this longest edge a double-size pass joins the ladder. */
    private const val UPSCALE_TO = 1600

    // ---- pure ladder (unit-tested) ----

    private class Frame(val lum: ByteArray, val width: Int, val height: Int)

    /** One luminance source over a raw byte array. */
    private class BytesLuminanceSource(
        private val bytes: ByteArray,
        width: Int,
        height: Int
    ) : LuminanceSource(width, height) {
        override fun getRow(y: Int, row: ByteArray?): ByteArray {
            val out = if (row != null && row.size >= width) row else ByteArray(width)
            System.arraycopy(bytes, y * width, out, 0, width)
            return out
        }

        override fun getMatrix(): ByteArray = bytes
    }

    /**
     * Tries to read a QR code out of a luminance frame, walking the
     * rescue ladder until one pass lands. Null when no pass finds a
     * code — the caller says so plainly, never silently.
     */
    fun decodeLuminance(lum: ByteArray, width: Int, height: Int): String? {
        if (width <= 0 || height <= 0 || lum.size < width * height) return null
        val base = Frame(lum.copyOf(width * height), width, height)
        // 1. As-is, both binarizers.
        tryFrame(base)?.let { return it }
        // 2. Inverted (light code on dark background).
        tryFrame(Frame(invert(base.lum), width, height))?.let { return it }
        // 3. Rotations (a saved screenshot can sit at any angle).
        var rotated = base
        repeat(3) {
            rotated = rotate90cw(rotated)
            tryFrame(rotated)?.let { return it }
        }
        // 4. Rescale: up for small pictures (a code in a corner of a
        // chat screenshot), down for very large ones.
        val longest = maxOf(width, height)
        if (longest <= UPSCALE_TO) {
            tryFrame(scale2x(base))?.let { return it }
        }
        if (longest >= DOWNSCALE_FROM) {
            tryFrame(scaleHalf(base))?.let { return it }
        }
        return null
    }

    private fun tryFrame(frame: Frame): String? {
        val source = BytesLuminanceSource(frame.lum, frame.width, frame.height)
        return decodeWith(source, hybrid = true)
            ?: decodeWith(source, hybrid = false)
    }

    private fun decodeWith(source: LuminanceSource, hybrid: Boolean): String? {
        val reader = MultiFormatReader()
        return try {
            reader.setHints(
                mapOf(
                    DecodeHintType.POSSIBLE_FORMATS to
                        listOf(com.google.zxing.BarcodeFormat.QR_CODE),
                    DecodeHintType.TRY_HARDER to true
                )
            )
            val bitmap = BinaryBitmap(
                if (hybrid) HybridBinarizer(source) else GlobalHistogramBinarizer(source)
            )
            reader.decodeWithState(bitmap)?.text?.takeIf { it.isNotBlank() }
        } catch (e: Exception) {
            null
        } finally {
            reader.reset()
        }
    }

    private fun invert(lum: ByteArray): ByteArray {
        val out = ByteArray(lum.size)
        for (i in lum.indices) out[i] = (255 - (lum[i].toInt() and 0xFF)).toByte()
        return out
    }

    /** 90° clockwise: (x, y) -> (height - 1 - y, x); dimensions swap. */
    private fun rotate90cw(frame: Frame): Frame {
        val w = frame.width
        val h = frame.height
        val out = ByteArray(frame.lum.size)
        for (y in 0 until h) {
            for (x in 0 until w) {
                out[x * h + (h - 1 - y)] = frame.lum[y * w + x]
            }
        }
        return Frame(out, h, w)
    }

    private fun scale2x(frame: Frame): Frame {
        val w = frame.width
        val h = frame.height
        val out = ByteArray(w * 2 * h * 2)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val v = frame.lum[y * w + x]
                val dx = x * 2
                val dy = y * 2
                out[dy * w * 2 + dx] = v
                out[dy * w * 2 + dx + 1] = v
                out[(dy + 1) * w * 2 + dx] = v
                out[(dy + 1) * w * 2 + dx + 1] = v
            }
        }
        return Frame(out, w * 2, h * 2)
    }

    private fun scaleHalf(frame: Frame): Frame {
        val w = frame.width
        val h = frame.height
        val nw = (w / 2).coerceAtLeast(1)
        val nh = (h / 2).coerceAtLeast(1)
        val out = ByteArray(nw * nh)
        for (y in 0 until nh) {
            for (x in 0 until nw) {
                out[y * nw + x] = frame.lum[(y * 2) * w + x * 2]
            }
        }
        return Frame(out, nw, nh)
    }

    // ---- Android glue ----

    /**
     * Decodes a bitmap already in memory (used by the glue below;
     * also handy for tests on the Android side). Luminance comes
     * from ZXing's own RGB conversion.
     */
    fun decodeBitmap(bitmap: Bitmap): String? {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= 0 || height <= 0) return null
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val matrix = RGBLuminanceSource(width, height, pixels).matrix
        return decodeLuminance(matrix, width, height)
    }

    /**
     * Full still pipeline for a picked image: read the bytes,
     * bounded-decode them, bake the EXIF orientation in, decode.
     * Every failure is a [Result], never a throw — an undecodable
     * picture is [Result.Unreadable], a readable picture without a
     * code is [Result.NoCode]. Throwable-level guarding throughout:
     * a giant or corrupt image must degrade, not crash (the OOM
     * lesson from the photo pipeline, §17.1).
     */
    fun decodeUri(context: Context, uri: Uri): Result {
        val raw = try {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (e: Throwable) {
            null
        } ?: return Result.Unreadable
        val decoded = try {
            ImageShrink.decodeBounded(raw, DECODE_TARGET_EDGE)
        } catch (e: Throwable) {
            null
        } ?: return Result.Unreadable
        val upright = try {
            bakeOrientation(raw, decoded)
        } catch (e: Throwable) {
            decoded
        }
        val text = try {
            decodeBitmap(upright)
        } catch (e: Throwable) {
            null
        }
        if (upright !== decoded) upright.recycle()
        decoded.recycle()
        return if (text != null) Result.Found(text) else Result.NoCode
    }

    /** Applies the EXIF orientation transform, mirroring the photo pipeline. */
    private fun bakeOrientation(raw: ByteArray, bitmap: Bitmap): Bitmap {
        val orientation = try {
            ExifInterface(ByteArrayInputStream(raw))
                .getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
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
        return try {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        } catch (e: Throwable) {
            bitmap
        }
    }
}
