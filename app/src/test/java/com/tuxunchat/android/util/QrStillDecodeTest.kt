package com.tuxunchat.android.util

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Still-image QR ladder (§27.1): the same code must be found as-is,
 * inverted, rotated and at a different scale, and a picture without
 * a code must come back null (the page then says so out loud
 * instead of staying silent).
 */
class QrStillDecodeTest {

    private fun qrLuminance(
        content: String,
        size: Int = 240,
        invert: Boolean = false
    ): Triple<ByteArray, Int, Int> {
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size)
        val lum = ByteArray(size * size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                var v = if (matrix.get(x, y)) 0 else 255
                if (invert) v = 255 - v
                lum[y * size + x] = v.toByte()
            }
        }
        return Triple(lum, size, size)
    }

    @Test
    fun decodesPlainCode() {
        val (lum, w, h) = qrLuminance("tuxunchat://user/alice")
        assertEquals("tuxunchat://user/alice", QrStillDecode.decodeLuminance(lum, w, h))
    }

    @Test
    fun decodesInvertedCode() {
        val (lum, w, h) = qrLuminance("https://example.com/inv", invert = true)
        assertEquals("https://example.com/inv", QrStillDecode.decodeLuminance(lum, w, h))
    }

    @Test
    fun decodesRotatedCode() {
        val (lum, w, h) = qrLuminance("plain rotated text")
        // Rotate the frame 90 degrees clockwise before decoding.
        val rotated = ByteArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                rotated[x * h + (h - 1 - y)] = lum[y * w + x]
            }
        }
        assertEquals("plain rotated text", QrStillDecode.decodeLuminance(rotated, h, w))
    }

    @Test
    fun decodesDownscaledCode() {
        val (big, bw, bh) = qrLuminance("https://example.com/big", size = 480)
        val small = ByteArray(240 * 240)
        for (y in 0 until 240) {
            for (x in 0 until 240) {
                small[y * 240 + x] = big[(y * 2) * bw + (x * 2)]
            }
        }
        assertEquals(
            "https://example.com/big",
            QrStillDecode.decodeLuminance(small, 240, 240)
        )
        assertEquals(bw, 480)
        assertEquals(bh, 480)
    }

    @Test
    fun blankAndUniformPicturesHaveNoCode() {
        val white = ByteArray(240 * 240) { 255.toByte() }
        assertNull(QrStillDecode.decodeLuminance(white, 240, 240))
        val grey = ByteArray(240 * 240) { 128.toByte() }
        assertNull(QrStillDecode.decodeLuminance(grey, 240, 240))
    }

    @Test
    fun mismatchedBufferReturnsNull() {
        assertNull(QrStillDecode.decodeLuminance(ByteArray(10), 240, 240))
        assertNull(QrStillDecode.decodeLuminance(ByteArray(0), 0, 0))
    }
}
