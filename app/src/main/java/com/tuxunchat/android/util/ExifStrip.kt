package com.tuxunchat.android.util

/**
 * Byte-level metadata stripping for the "send original" path
 * (§59.3): removes location-bearing metadata WITHOUT touching a
 * single pixel byte, so the original resolution and quality
 * survive intact. JPEG loses its APP1 segments (EXIF + XMP),
 * PNG loses its eXIf/tEXt/iTXt/zTXt chunks, WebP loses its EXIF
 * and XMP chunks. Anything unrecognised is returned unchanged —
 * the caller then falls back to the decode-re-encode pipeline.
 * Pure byte work: unit-tested.
 */
object ExifStrip {

    /** True when [bytes] are a container this stripper understands. */
    fun supported(bytes: ByteArray): Boolean =
        isJpeg(bytes) || isPng(bytes) || isWebp(bytes)

    fun strip(bytes: ByteArray): ByteArray = when {
        isJpeg(bytes) -> stripJpeg(bytes)
        isPng(bytes) -> stripPng(bytes)
        isWebp(bytes) -> stripWebp(bytes)
        else -> bytes
    }

    fun isJpeg(bytes: ByteArray): Boolean =
        bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()

    fun isPng(bytes: ByteArray): Boolean =
        bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() &&
            bytes[2] == 'N'.code.toByte() && bytes[3] == 'G'.code.toByte()

    fun isWebp(bytes: ByteArray): Boolean =
        bytes.size >= 12 && bytes[0] == 'R'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte()

    private fun stripJpeg(bytes: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream(bytes.size)
        out.write(bytes[0].toInt()); out.write(bytes[1].toInt()) // SOI
        var i = 2
        while (i + 4 <= bytes.size) {
            if (bytes[i] != 0xFF.toByte()) break
            val marker = bytes[i + 1].toInt() and 0xFF
            if (marker == 0xDA) { // SOS: the rest is entropy data, copy verbatim
                out.write(bytes, i, bytes.size - i)
                return out.toByteArray()
            }
            val len = ((bytes[i + 2].toInt() and 0xFF) shl 8) or (bytes[i + 3].toInt() and 0xFF)
            if (len < 2) break
            if (marker != 0xE1) { // keep everything except APP1 (EXIF/XMP)
                out.write(bytes, i, len + 2)
            }
            i += len + 2
        }
        if (i < bytes.size && i > 2) out.write(bytes, i, bytes.size - i)
        return out.toByteArray()
    }

    private fun stripPng(bytes: ByteArray): ByteArray {
        val drop = setOf("eXIf", "tEXt", "iTXt", "zTXt")
        val out = java.io.ByteArrayOutputStream(bytes.size)
        out.write(bytes, 0, 8)
        var i = 8
        while (i + 12 <= bytes.size) {
            val len = ((bytes[i].toInt() and 0xFF) shl 24) or
                ((bytes[i + 1].toInt() and 0xFF) shl 16) or
                ((bytes[i + 2].toInt() and 0xFF) shl 8) or
                (bytes[i + 3].toInt() and 0xFF)
            val type = String(bytes, i + 4, 4, Charsets.US_ASCII)
            val total = 12 + len
            if (i + total > bytes.size) break
            if (type !in drop) out.write(bytes, i, total)
            i += total
            if (type == "IEND") break
        }
        return out.toByteArray()
    }

    private fun stripWebp(bytes: ByteArray): ByteArray {
        val drop = setOf("EXIF", "XMP ")
        val kept = java.io.ByteArrayOutputStream(bytes.size)
        var i = 12
        var vp8xFlags = -1
        var vp8xOffset = -1
        while (i + 8 <= bytes.size) {
            val type = String(bytes, i, 4, Charsets.US_ASCII)
            val len = (bytes[i + 4].toInt() and 0xFF) or
                ((bytes[i + 5].toInt() and 0xFF) shl 8) or
                ((bytes[i + 6].toInt() and 0xFF) shl 16) or
                ((bytes[i + 7].toInt() and 0xFF) shl 24)
            val total = 8 + len + (len % 2)
            if (i + total > bytes.size) break
            if (type == "VP8X") {
                vp8xOffset = kept.size()
                vp8xFlags = bytes[i + 8].toInt() and 0xFF
            }
            if (type !in drop) kept.write(bytes, i, total)
            i += total
        }
        val body = kept.toByteArray()
        // Clear the EXIF/XMP flag bits on VP8X so strict readers
        // do not go looking for chunks that are no longer there.
        if (vp8xOffset >= 0) {
            body[vp8xOffset + 8] = (vp8xFlags and 0xF7 and 0xFB).toByte()
        }
        val out = java.io.ByteArrayOutputStream(body.size + 12)
        out.write(bytes, 0, 8)
        val riffSize = body.size + 4
        out.write(riffSize and 0xFF)
        out.write((riffSize shr 8) and 0xFF)
        out.write((riffSize shr 16) and 0xFF)
        out.write((riffSize shr 24) and 0xFF)
        out.write(body)
        return out.toByteArray()
    }
}
