package com.tuxunchat.android.util

import java.util.Locale

/**
 * The one byte-size label for the whole app (design card §48.3).
 * Three screens used to format sizes on their own and disagreed on
 * rounding — the same file could read as a different size on the
 * storage page, the admin page and the server-cleanup page. The
 * ruler: bytes as a plain integer, KB/MB/GB with one decimal,
 * GB as the ceiling, always a US-locale decimal point so the label
 * never localises into a comma.
 */
object ByteSize {

    fun label(bytes: Long): String {
        if (bytes < 0) return "0 B"
        if (bytes < 1024) return "$bytes B"
        val units = listOf("KB", "MB", "GB")
        var value = bytes / 1024.0
        var unit = 0
        while (value >= 1024 && unit < units.lastIndex) {
            value /= 1024
            unit++
        }
        return String.format(Locale.US, "%.1f %s", value, units[unit])
    }
}
