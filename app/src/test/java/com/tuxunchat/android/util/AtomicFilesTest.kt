package com.tuxunchat.android.util

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Crash-safe store writes (§33.2, audit D11/D15). */
class AtomicFilesTest {

    private fun tempDir(): File =
        Files.createTempDirectory("atomic-files-test").toFile()

    @Test
    fun writeTextAtomic_roundTripsAndLeavesNoTemp() {
        val dir = tempDir()
        val target = File(dir, "store.json")
        AtomicFiles.writeTextAtomic(target, "{\"a\":1}")
        assertEquals("{\"a\":1}", target.readText())
        assertFalse("temp file must not linger", File(dir, "store.json.tmp").exists())
    }

    @Test
    fun writeTextAtomic_overwritesExistingContent() {
        val dir = tempDir()
        val target = File(dir, "store.json")
        target.writeText("old content that is longer")
        AtomicFiles.writeTextAtomic(target, "new")
        assertEquals("new", target.readText())
    }

    @Test
    fun writeBytesAtomic_roundTrips() {
        val dir = tempDir()
        val target = File(dir, "blob.bin")
        val bytes = byteArrayOf(0, 1, 2, 127, -128, -1)
        AtomicFiles.writeBytesAtomic(target, bytes)
        assertTrue(bytes.contentEquals(target.readBytes()))
        assertFalse(File(dir, "blob.bin.tmp").exists())
    }

    @Test
    fun preserveCorrupt_renamesAndReports() {
        val dir = tempDir()
        val target = File(dir, "store.json")
        target.writeText("{broken")
        assertTrue(AtomicFiles.preserveCorrupt(target))
        assertFalse(target.exists())
        assertEquals("{broken", File(dir, "store.json.corrupt").readText())
    }

    @Test
    fun preserveCorrupt_missingFileIsAQuietFalse() {
        val dir = tempDir()
        assertFalse(AtomicFiles.preserveCorrupt(File(dir, "nope.json")))
    }
}
