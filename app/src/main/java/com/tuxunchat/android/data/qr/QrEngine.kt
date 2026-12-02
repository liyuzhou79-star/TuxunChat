package com.tuxunchat.android.data.qr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.tuxunchat.android.util.ImageShrink
import com.tuxunchat.android.util.QrStillDecode
import zxingcpp.BarcodeReader

/**
 * The QR engine (§59.11, slimmed §82): the native zxing-cpp
 * 3.0.2 reader as the primary engine, the Java ZXing chain
 * (QrStillDecode's ladder) as fallback. Written fresh in this
 * repo's style; only the library API usage mirrors TuxunQR, no
 * code is copied.
 *
 * §82.1: the native library is built in-house from the pinned
 * source tarball with only the QR reader compiled in — this
 * app scans its own four code kinds plus ordinary QR codes,
 * and every one of those is a QR code, so [FORMATS] asks for
 * QR_CODE and nothing else.
 *
 * Every entry point is failure-proof, under the fault rules of
 * [NativeReadGuard]: a native problem voids the read that hit
 * it, the engine latches off only when it is fundamentally
 * broken, and the Java chain takes over either way — the
 * degradation contract TuxunQR runs.
 */

/** One decoded code; corners are pixel coordinates in the source bitmap. */
data class QrHit(
    val text: String,
    val format: String,
    val corners: List<Pair<Float, Float>>
)

object QrEngine {

    private val FORMATS = setOf(BarcodeReader.Format.QR_CODE)

    private val guard = NativeReadGuard()

    /** True while the native engine is usable (for diagnostics / the scan page). */
    val nativeAvailable: Boolean get() = !guard.latched

    @Volatile
    private var singleReader: BarcodeReader? = null

    @Volatile
    private var multiReader: BarcodeReader? = null

    private fun makeReader(maxSymbols: Int): BarcodeReader? {
        if (guard.latched) return null
        return try {
            BarcodeReader(
                BarcodeReader.Options(
                    formats = FORMATS,
                    tryHarder = true,
                    tryRotate = true,
                    tryInvert = true,
                    tryDownscale = true,
                    maxNumberOfSymbols = maxSymbols,
                    textMode = BarcodeReader.TextMode.PLAIN
                )
            )
        } catch (t: Throwable) {
            guard.onConstructionFailure()
            null
        }
    }

    private fun reader(multi: Boolean): BarcodeReader? {
        if (guard.latched) return null
        return if (multi) {
            multiReader ?: makeReader(0xFF)?.also { multiReader = it }
        } else {
            singleReader ?: makeReader(1)?.also { singleReader = it }
        }
    }

    private fun convert(result: BarcodeReader.Result): QrHit? {
        val text = result.text ?: return null
        val pos = result.position
        return QrHit(
            text = text,
            format = result.format.name,
            corners = listOf(
                pos.topLeft.x.toFloat() to pos.topLeft.y.toFloat(),
                pos.topRight.x.toFloat() to pos.topRight.y.toFloat(),
                pos.bottomRight.x.toFloat() to pos.bottomRight.y.toFloat(),
                pos.bottomLeft.x.toFloat() to pos.bottomLeft.y.toFloat()
            )
        )
    }

    private fun readCpp(bitmap: Bitmap, multi: Boolean): List<QrHit> {
        val active = reader(multi) ?: return emptyList()
        return try {
            val hits = synchronized(active) {
                active.read(bitmap).mapNotNull { convert(it) }
            }
            guard.onReadSuccess()
            hits
        } catch (t: Throwable) {
            guard.onReadFailure()
            emptyList()
        }
    }

    /**
     * Every code in a still bitmap (album import / frozen frame).
     * The native reader goes first; when it finds nothing, the
     * Java ladder answers with at most one hit (whole-frame
     * corners — the marker then covers the picture).
     */
    fun decodeBitmapMulti(bitmap: Bitmap): List<QrHit> {
        val cpp = readCpp(bitmap, multi = true)
        if (cpp.isNotEmpty()) return cpp
        val java = runCatching { QrStillDecode.decodeBitmap(bitmap) }.getOrNull()
            ?: return emptyList()
        return listOf(
            QrHit(
                text = java,
                format = "QR_CODE",
                corners = listOf(
                    0f to 0f,
                    bitmap.width.toFloat() to 0f,
                    bitmap.width.toFloat() to bitmap.height.toFloat(),
                    0f to bitmap.height.toFloat()
                )
            )
        )
    }

    /** First code in a still bitmap, or null. */
    fun decodeBitmap(bitmap: Bitmap): QrHit? = decodeBitmapMulti(bitmap).firstOrNull()

    /**
     * Full still pipeline for a picked image (§82.2): read the
     * bytes, bounded-decode them, then [decodeBitmapMulti] —
     * the native reader first, the Java ladder inside it as
     * fallback. Rotation needs no EXIF pass here: the native
     * reader has tryRotate on and the ladder tries rotations
     * itself. The result type is QrStillDecode's, with the
     * semantics the album callers have always run: a picture
     * that cannot be read at all is [QrStillDecode.Result.Unreadable],
     * a readable picture without a code is
     * [QrStillDecode.Result.NoCode]. Never throws.
     */
    fun decodeUri(context: Context, uri: Uri): QrStillDecode.Result {
        val raw = try {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (e: Throwable) {
            null
        } ?: return QrStillDecode.Result.Unreadable
        val decoded = try {
            ImageShrink.decodeBounded(raw, STILL_TARGET_EDGE)
        } catch (e: Throwable) {
            null
        } ?: return QrStillDecode.Result.Unreadable
        val hit = try {
            decodeBitmap(decoded)
        } catch (e: Throwable) {
            null
        }
        decoded.recycle()
        return if (hit != null) {
            QrStillDecode.Result.Found(hit.text)
        } else {
            QrStillDecode.Result.NoCode
        }
    }

    // Scratch bitmap for the camera path: one grayscale bitmap
    // reused across frames instead of allocating per frame.
    private var scratch: Bitmap? = null
    private var scratchPixels: IntArray? = null

    /**
     * Decodes one camera luminance frame. The Y plane becomes a
     * grayscale bitmap for the native reader; the Java ladder is
     * the fallback and works on the raw bytes directly.
     */
    fun decodeLuminanceFrame(lum: ByteArray, width: Int, height: Int): QrHit? {
        if (width <= 0 || height <= 0 || lum.size < width * height) return null
        if (!guard.latched) {
            val bitmap = scratchBitmapFor(lum, width, height)
            if (bitmap != null) {
                readCpp(bitmap, multi = false).firstOrNull()?.let { return it }
            }
        }
        val text = runCatching { QrStillDecode.decodeLuminance(lum, width, height) }
            .getOrNull() ?: return null
        return QrHit(text, "QR_CODE", emptyList())
    }

    @Synchronized
    private fun scratchBitmapFor(lum: ByteArray, width: Int, height: Int): Bitmap? {
        return try {
            var bitmap = scratch
            var pixels = scratchPixels
            if (bitmap == null || bitmap.width != width || bitmap.height != height) {
                bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                pixels = IntArray(width * height)
                scratch = bitmap
                scratchPixels = pixels
            }
            val px = pixels!!
            for (i in 0 until width * height) {
                val v = lum[i].toInt() and 0xFF
                px[i] = Color.rgb(v, v, v)
            }
            bitmap.setPixels(px, 0, width, 0, 0, width, height)
            bitmap
        } catch (t: Throwable) {
            null
        }
    }

    /** Renders [text] as a QR bitmap (the "make a code" tab, §59.11). */
    fun generate(text: String, sizePx: Int): Bitmap? {
        if (text.isBlank() || sizePx <= 0) return null
        return runCatching {
            val matrix = QRCodeWriter().encode(
                text, com.google.zxing.BarcodeFormat.QR_CODE, sizePx, sizePx,
                mapOf(EncodeHintType.CHARACTER_SET to "UTF-8")
            )
            val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            for (x in 0 until sizePx) {
                for (y in 0 until sizePx) {
                    bitmap.setPixel(x, y, if (matrix[x, y]) Color.BLACK else Color.WHITE)
                }
            }
            bitmap
        }.getOrNull()
    }

    /** Longest edge the still decode works at — the same bound
     *  the Java still pipeline has always used (§27.1). */
    private const val STILL_TARGET_EDGE = 3000
}
