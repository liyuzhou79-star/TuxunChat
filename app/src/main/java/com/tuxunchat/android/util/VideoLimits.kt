package com.tuxunchat.android.util

import com.tuxunchat.android.R

/**
 * The hard video-message limits of design card §13.1, checked the
 * moment a video is picked or recorded — before any upload starts.
 * Pure logic, unit-tested.
 *
 * The violation copy comes from string resources (§17.4) via [Str];
 * the Chinese literal after each lookup is only a fallback for when
 * [Str] has not been initialised (JVM unit tests).
 */
object VideoLimits {

    const val MAX_DURATION_SEC = 60
    const val MAX_BYTES = 25L * 1024 * 1024

    /**
     * Why this video cannot be sent, in plain words for the user,
     * or null when it fits. [durationMs] may be null when the
     * metadata probe failed; the size check still applies.
     */
    fun violation(durationMs: Long?, sizeBytes: Long): String? = when {
        durationMs != null && durationMs > MAX_DURATION_SEC * 1000L ->
            Str.get(R.string.validation_video_too_long, MAX_DURATION_SEC)
                .ifEmpty { "视频太长了，最长 $MAX_DURATION_SEC 秒" }
        sizeBytes > MAX_BYTES ->
            Str.get(R.string.validation_video_too_big)
                .ifEmpty { "视频太大了，最大 25 MB" }
        else -> null
    }

    /** Whole seconds for the pointer/bubble, never below 1. */
    fun durationSec(durationMs: Long): Int =
        (durationMs / 1000).toInt().coerceAtLeast(1)

    /** `m:ss` badge text for a duration in whole seconds. */
    fun durationLabel(totalSec: Int): String {
        val safe = totalSec.coerceAtLeast(0)
        return "${safe / 60}:${(safe % 60).toString().padStart(2, '0')}"
    }
}
