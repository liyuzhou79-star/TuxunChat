package com.tuxunchat.android.util

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/**
 * Loads a picked or freshly recorded video for sending (design card
 * §13.1): reads the bytes (capped just past the size limit so an
 * oversized file is rejected without loading it whole), probes the
 * duration, extracts the first-frame thumbnail, and applies the
 * hard [VideoLimits] before anything is encrypted or uploaded.
 */
object VideoIntake {

    data class Loaded(
        val bytes: ByteArray,
        val thumbJpeg: ByteArray,
        val durationSec: Int
    ) {
        override fun equals(other: Any?): Boolean =
            other is Loaded && bytes.contentEquals(other.bytes) &&
                thumbJpeg.contentEquals(other.thumbJpeg) &&
                durationSec == other.durationSec

        override fun hashCode(): Int =
            31 * (31 * bytes.contentHashCode() + thumbJpeg.contentHashCode()) + durationSec
    }

    sealed interface Result {
        data class Ok(val loaded: Loaded) : Result

        /** Over a hard limit; [reason] is the user-facing explanation. */
        data class Rejected(val reason: String) : Result

        /** The file could not be read or probed at all. */
        data object Failed : Result
    }

    suspend fun load(context: Context, uri: Uri): Result = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        val durationMs: Long? = try {
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
        } catch (e: Exception) {
            null
        }
        // Read with a cap: one byte past the limit is enough to reject.
        val cap = VideoLimits.MAX_BYTES + 1
        var total = 0L
        val buffer = ByteArrayOutputStream()
        val readOk = try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val chunk = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(chunk)
                    if (n <= 0) break
                    total += n
                    if (total <= cap) buffer.write(chunk, 0, n)
                    if (total > cap) break
                }
            } ?: return@withContext Result.Failed
            true
        } catch (e: Exception) {
            false
        }
        if (!readOk) {
            runCatching { retriever.release() }
            return@withContext Result.Failed
        }
        val violation = VideoLimits.violation(durationMs, total)
        if (violation != null) {
            runCatching { retriever.release() }
            return@withContext Result.Rejected(violation)
        }
        if (durationMs == null) {
            runCatching { retriever.release() }
            return@withContext Result.Failed
        }
        val thumb = try {
            val frame = retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            frame?.let { scaleToJpeg(it) }
        } catch (e: Exception) {
            null
        }
        runCatching { retriever.release() }
        if (thumb == null) return@withContext Result.Failed
        Result.Ok(
            Loaded(
                bytes = buffer.toByteArray(),
                thumbJpeg = thumb,
                durationSec = VideoLimits.durationSec(durationMs)
            )
        )
    }

    /** Scales the frame so its long edge is at most 480px, encodes JPEG q80. */
    private fun scaleToJpeg(frame: Bitmap): ByteArray {
        val longEdge = maxOf(frame.width, frame.height)
        val scaled = if (longEdge > 480) {
            val ratio = 480f / longEdge
            Bitmap.createScaledBitmap(
                frame,
                (frame.width * ratio).toInt().coerceAtLeast(1),
                (frame.height * ratio).toInt().coerceAtLeast(1),
                true
            )
        } else {
            frame
        }
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 80, out)
        return out.toByteArray()
    }
}
