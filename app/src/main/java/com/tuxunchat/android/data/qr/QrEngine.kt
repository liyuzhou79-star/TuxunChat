package com.tuxunchat.android.data.qr

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.tuxunchat.android.util.QrStillDecode
import zxingcpp.BarcodeReader

/**
 * The QR/barcode engine (§59.11): TuxunQR's recognition core
 * brought over — the native zxing-cpp 3.0.2 reader as the primary
 * engine, the existing Java ZXing chain (QrStillDecode's ladder)
 * as fallback. Written fresh in this repo's style; only the
 * library API usage mirrors TuxunQR, no code is copied.
 *
 * Every entry point is failure-proof: any native problem latches
 * the cpp engine off for the session and the Java chain takes
 * over, exactly the degradation contract TuxunQR runs.
 */

/** One decoded code; corners are pixel coordinates in the source bitmap. */
data class QrHit(
    val text: String,
    val format: String,
    val corners: List<Pair<Float, Float>>
)

object QrEngine {

    private val FORMATS = setOf(
        BarcodeReader.Format.QR_CODE,
        BarcodeReader.Format.DATA_MATRIX,
        BarcodeReader.Format.AZTEC,
        BarcodeReader.Format.PDF_417,
        BarcodeReader.Format.EAN_13,
        BarcodeReader.Format.EAN_8,
        BarcodeReader.Format.UPC_A,
        BarcodeReader.Format.UPC_E,
        BarcodeReader.Format.CODE_128,
        BarcodeReader.Format.CODE_39,
        BarcodeReader.Format.CODE_93,
        BarcodeReader.Format.ITF,
        BarcodeReader.Format.CODABAR
    )

    @Volatile
    private var failed = false

    /** True while the native engine is usable (for diagnostics / the scan page). */
    val nativeAvailable: Boolean get() = !failed

    @Volatile
    private var singleReader: BarcodeReader? = null

    @Volatile
    private var multiReader: BarcodeReader? = null

    private fun makeReader(maxSymbols: Int): BarcodeReader? {
        if (failed) return null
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
            failed = true
            null
        }
    }

    private fun reader(multi: Boolean): BarcodeReader? {
        if (failed) return null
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
            synchronized(active) {
                active.read(bitmap).mapNotNull { convert(it) }
            }
        } catch (t: Throwable) {
            failed = true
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
        if (!failed) {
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
}
