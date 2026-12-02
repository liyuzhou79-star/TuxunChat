package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Test

/** §48.3: the single byte-size ruler, locked at its boundaries. */
class ByteSizeTest {

    @Test
    fun bytesStayPlainIntegers() {
        assertEquals("0 B", ByteSize.label(0))
        assertEquals("1 B", ByteSize.label(1))
        assertEquals("1023 B", ByteSize.label(1023))
    }

    @Test
    fun negativeReadsAsZero() {
        assertEquals("0 B", ByteSize.label(-5))
    }

    @Test
    fun kiloMegaGigaUseOneDecimal() {
        assertEquals("1.0 KB", ByteSize.label(1024))
        assertEquals("1.5 KB", ByteSize.label(1536))
        assertEquals("1.0 MB", ByteSize.label(1024L * 1024))
        assertEquals("1.5 MB", ByteSize.label(1024L * 1024 * 3 / 2))
        assertEquals("1.0 GB", ByteSize.label(1024L * 1024 * 1024))
    }

    @Test
    fun gigaIsTheCeiling() {
        assertEquals("2048.0 GB", ByteSize.label(2L * 1024 * 1024 * 1024 * 1024))
    }
}
