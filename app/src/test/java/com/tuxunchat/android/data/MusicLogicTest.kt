package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Homepage music pure logic (§87): durations, titles, the MP3 gate, progress. */
class MusicLogicTest {

    @Test
    fun formatDuration_zeroAndMinutes() {
        assertEquals("0:00", MusicLogic.formatDuration(0))
        assertEquals("0:05", MusicLogic.formatDuration(5))
        assertEquals("3:47", MusicLogic.formatDuration(227))
        assertEquals("61:01", MusicLogic.formatDuration(3661))
        assertEquals("0:00", MusicLogic.formatDuration(-30))
    }

    @Test
    fun formatElapsed_playingLabel() {
        assertEquals("1:02 / 3:47", MusicLogic.formatElapsed(62_000L, 227_000L))
        assertEquals("0:00 / 0:00", MusicLogic.formatElapsed(0L, 0L))
    }

    @Test
    fun progressFraction_clamped() {
        assertEquals(0f, MusicLogic.progressFraction(0L, 227_000L))
        assertEquals(0.5f, MusicLogic.progressFraction(113_500L, 227_000L))
        assertEquals(1f, MusicLogic.progressFraction(999_000L, 227_000L))
        assertEquals(0f, MusicLogic.progressFraction(5_000L, 0L))
    }

    @Test
    fun titleFromFileName_stripsFoldersAndSuffix() {
        assertEquals("my song", MusicLogic.titleFromFileName("my song.mp3"))
        assertEquals("my song", MusicLogic.titleFromFileName("/sdcard/Music/my song.MP3"))
        assertEquals("noext", MusicLogic.titleFromFileName("noext"))
        assertEquals("a.b", MusicLogic.titleFromFileName("a.b.mp3"))
    }

    @Test
    fun cleanTitle_trimsAndCapsAtForty() {
        assertEquals("hello", MusicLogic.cleanTitle("  hello  ", "file.mp3"))
        assertEquals("file", MusicLogic.cleanTitle("", "file.mp3"))
        assertEquals("file", MusicLogic.cleanTitle("   ", "file.mp3"))
        val long = "x".repeat(50)
        assertEquals(40, MusicLogic.cleanTitle(long, "file.mp3").length)
        assertEquals("x".repeat(40), MusicLogic.cleanTitle(long, "file.mp3"))
    }

    @Test
    fun validatePickedFile_mimeAloneAccepts() {
        val bytes = "ID3".toByteArray()
        assertEquals(
            MusicLogic.PickCheck.Ok(warnLarge = false),
            MusicLogic.validatePickedFile("audio/mpeg", "song.bin", bytes)
        )
    }

    @Test
    fun validatePickedFile_nameAloneAccepts() {
        val bytes = byteArrayOf(0x01, 0x02, 0x03)
        assertEquals(
            MusicLogic.PickCheck.Ok(warnLarge = false),
            MusicLogic.validatePickedFile("application/octet-stream", "song.mp3", bytes)
        )
    }

    @Test
    fun validatePickedFile_headerAloneAccepts() {
        val id3 = byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 0x04)
        assertEquals(
            MusicLogic.PickCheck.Ok(warnLarge = false),
            MusicLogic.validatePickedFile(null, "song", id3)
        )
        val frame = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte())
        assertEquals(
            MusicLogic.PickCheck.Ok(warnLarge = false),
            MusicLogic.validatePickedFile(null, "song", frame)
        )
    }

    @Test
    fun validatePickedFile_noSignalRejects() {
        val bytes = byteArrayOf(0x01, 0x02, 0x03)
        assertEquals(
            MusicLogic.PickCheck.NotMp3,
            MusicLogic.validatePickedFile("audio/x-wav", "song.wav", bytes)
        )
        assertEquals(
            MusicLogic.PickCheck.NotMp3,
            MusicLogic.validatePickedFile(null, "song", bytes)
        )
    }

    @Test
    fun validatePickedFile_sizeGates() {
        // Over 15 MB is refused even for a real MP3.
        val big = ByteArray(16 * 1024 * 1024)
        big[0] = 'I'.code.toByte()
        big[1] = 'D'.code.toByte()
        big[2] = '3'.code.toByte()
        assertEquals(
            MusicLogic.PickCheck.TooLarge,
            MusicLogic.validatePickedFile("audio/mpeg", "song.mp3", big)
        )
        // 12 MB passes with the warning flag on.
        val warn = ByteArray(12 * 1024 * 1024)
        warn[0] = 'I'.code.toByte()
        warn[1] = 'D'.code.toByte()
        warn[2] = '3'.code.toByte()
        assertEquals(
            MusicLogic.PickCheck.Ok(warnLarge = true),
            MusicLogic.validatePickedFile("audio/mpeg", "song.mp3", warn)
        )
        // 9 MB passes without the warning.
        val small = ByteArray(9 * 1024 * 1024)
        small[0] = 'I'.code.toByte()
        small[1] = 'D'.code.toByte()
        small[2] = '3'.code.toByte()
        assertEquals(
            MusicLogic.PickCheck.Ok(warnLarge = false),
            MusicLogic.validatePickedFile("audio/mpeg", "song.mp3", small)
        )
    }

    @Test
    fun isMp3Header_id3AndFrameSync() {
        assertTrue(MusicLogic.isMp3Header(byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte())))
        assertTrue(MusicLogic.isMp3Header(byteArrayOf(0xFF.toByte(), 0xF3.toByte())))
        assertFalse(MusicLogic.isMp3Header(byteArrayOf(0xFF.toByte(), 0x00.toByte())))
        assertFalse(MusicLogic.isMp3Header(byteArrayOf()))
    }

    @Test
    fun songKey_distinguishesOwnerAndPath() {
        assertEquals("u1|u1/music-1.mp3", MusicLogic.songKey("u1", "u1/music-1.mp3"))
        assertTrue(MusicLogic.songKey("u1", "a.mp3") != MusicLogic.songKey("u2", "a.mp3"))
        assertTrue(MusicLogic.songKey("u1", "a.mp3") != MusicLogic.songKey("u1", "b.mp3"))
        assertEquals("local|draft", MusicLogic.localSongKey("draft"))
        assertTrue(MusicLogic.localSongKey("a") != MusicLogic.songKey("u1", "a.mp3"))
    }

    @Test
    fun sizeMb_roundsUp() {
        assertEquals(1L, MusicLogic.sizeMb(1L))
        assertEquals(10L, MusicLogic.sizeMb(10L * 1024L * 1024L))
        assertEquals(11L, MusicLogic.sizeMb(10L * 1024L * 1024L + 1L))
    }

    @Test
    fun profile_shownMusicTitle_prefersNameThenFile() {
        val named = Profile(id = "u", username = "u", musicTitle = "  My Song ", musicPath = "u/music-1.mp3")
        assertEquals("My Song", named.shownMusicTitle)
        assertTrue(named.hasMusic)
        val unnamed = Profile(id = "u", username = "u", musicPath = "u/my track.mp3")
        assertEquals("my track", unnamed.shownMusicTitle)
        val none = Profile(id = "u", username = "u")
        assertFalse(none.hasMusic)
        assertEquals(null, none.shownMusicTitle)
        assertEquals(0, none.musicDurationSeconds)
        val withDuration = Profile(id = "u", username = "u", musicPath = "u/x.mp3", musicDurationS = 227)
        assertEquals(227, withDuration.musicDurationSeconds)
    }

    @Test
    fun tentativeConstants_areAsDocumented() {
        assertEquals(15L * 1024L * 1024L, MusicLogic.MAX_BYTES)
        assertEquals(10L * 1024L * 1024L, MusicLogic.WARN_BYTES)
        assertEquals(40, MusicLogic.TITLE_MAX_CHARS)
        assertEquals(10L * 60L * 1000L, MusicLogic.PAUSED_AUTO_STOP_MS)
        assertEquals(15_000L, MusicLogic.LOAD_TIMEOUT_MS)
    }

    // §89.2: system back in the music editor is "put it away",
    // never "throw it away" — preview stops, the draft stays.
    @Test
    fun editorBack_withDraftAndPlaying_stopsPreviewKeepsDraftClosesEditor() {
        val decision = MusicLogic.onEditorBack(hasDraft = true, previewPlaying = true)
        assertTrue(decision.stopPreview)
        assertTrue(decision.keepDraft)
        assertTrue(decision.closeEditor)
    }

    @Test
    fun editorBack_withDraftAndSilentPreview_keepsDraftWithoutStopping() {
        val decision = MusicLogic.onEditorBack(hasDraft = true, previewPlaying = false)
        assertFalse(decision.stopPreview)
        assertTrue(decision.keepDraft)
        assertTrue(decision.closeEditor)
    }

    @Test
    fun editorBack_withoutDraft_justClosesEditor() {
        val decision = MusicLogic.onEditorBack(hasDraft = false, previewPlaying = false)
        assertFalse(decision.stopPreview)
        assertFalse(decision.keepDraft)
        assertTrue(decision.closeEditor)
    }
}
