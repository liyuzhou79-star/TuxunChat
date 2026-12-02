package com.tuxunchat.android.util

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream

/**
 * Prepares a picked picture for the custom sticker pack (design
 * card §54 F1). Stickers are not photos: a transparent PNG or an
 * animated GIF/WebP run through the photo pipeline (decode +
 * re-encode as JPEG) comes out with a black background and frozen
 * on its first frame, while the sticker bubble itself renders on a
 * transparent surface with ContentScale.Fit — the display side was
 * always ready for the original formats, the intake destroyed
 * them.
 *
 * So: PNG/GIF/WebP originals are kept byte-for-byte when they are
 * small enough to be a sticker and carry no GPS tags (the §54.1
 * metadata rule — a preserved byte stream keeps whatever metadata
 * it was born with, so preservation is conditional on there being
 * no location to leak). Everything else — JPEG photos, oversized
 * files, GPS-tagged files, unknown formats — falls back to the
 * photo pipeline ([ImageShrink.shrinkToJpeg]), which strips all
 * EXIF by construction.
 *
 * The sealed payload is just bytes and every decode surface uses
 * BitmapFactory, which reads all four formats, so old and new
 * stickers render through the same path; nothing about the stored
 * format or the bucket paths changes.
 */
object StickerIntake {

    enum class Format { JPEG, PNG, GIF, WEBP, UNKNOWN }

    /** A sticker is a small overlay, not an archive: caps for keeping raw bytes. */
    const val MAX_PRESERVED_BYTES = 2 * 1024 * 1024
    const val MAX_PRESERVED_EDGE = 1024

    /** Magic-byte format sniff; pure and unit-tested. */
    fun sniffFormat(raw: ByteArray): Format {
        fun at(offset: Int, vararg bytes: Byte): Boolean =
            raw.size >= offset + bytes.size &&
                bytes.indices.all { raw[offset + it] == bytes[it] }
        return when {
            at(0, 0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()) -> Format.JPEG
            at(
                0,
                0x89.toByte(), 0x50.toByte(), 0x4E.toByte(), 0x47.toByte(),
                0x0D.toByte(), 0x0A.toByte(), 0x1A.toByte(), 0x0A.toByte()
            ) -> Format.PNG
            at(0, 'G'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), '8'.code.toByte()) ->
                Format.GIF
            at(0, 'R'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 'F'.code.toByte()) &&
                at(8, 'W'.code.toByte(), 'E'.code.toByte(), 'B'.code.toByte(), 'P'.code.toByte()) ->
                Format.WEBP
            else -> Format.UNKNOWN
        }
    }

    /**
     * The preservation decision, pure and unit-tested: only the
     * formats whose value lives in the original bytes (transparency
     * and/or animation), only within the size caps, and never when
     * a GPS tag rides along.
     */
    fun shouldPreserve(format: Format, sizeBytes: Int, longestEdge: Int, hasGps: Boolean): Boolean =
        (format == Format.PNG || format == Format.GIF || format == Format.WEBP) &&
            sizeBytes <= MAX_PRESERVED_BYTES &&
            longestEdge in 1..MAX_PRESERVED_EDGE &&
            !hasGps

    /** Prepares picked [raw] bytes as a sticker; null when undecodable. */
    fun prepareStickerBytes(raw: ByteArray): ByteArray? {
        val format = sniffFormat(raw)
        if (format == Format.PNG || format == Format.GIF || format == Format.WEBP) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
            val longest = maxOf(bounds.outWidth, bounds.outHeight)
            if (shouldPreserve(format, raw.size, longest, hasGps = hasGpsTag(raw))) {
                return raw
            }
        }
        return ImageShrink.shrinkToJpeg(raw)
    }

    /** Uri variant for the photo picker; a read failure is a null, never a crash. */
    fun readAndPrepare(context: Context, uri: Uri): ByteArray? {
        val raw = try {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (e: Throwable) {
            null
        } ?: return null
        return prepareStickerBytes(raw)
    }

    /**
     * True when the byte stream carries GPS EXIF. Formats the
     * ExifInterface cannot parse (GIF) simply have no readable GPS
     * tags; a parse failure is treated as "no tag found", matching
     * what any other reader could extract.
     */
    private fun hasGpsTag(raw: ByteArray): Boolean = try {
        val exif = ExifInterface(ByteArrayInputStream(raw))
        exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE) != null ||
            exif.getAttribute(ExifInterface.TAG_GPS_LONGITUDE) != null
    } catch (e: Exception) {
        false
    }
}
