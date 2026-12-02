package com.tuxunchat.android.data

/**
 * Homepage music card (§87): the pure, unit-tested half. Every
 * number that is a product decision lives here as a named
 * constant so the three still-open calls (§87.0) are one-line
 * changes, not hunts through UI code:
 *  - MAX_BYTES 15 MB and WARN_BYTES 10 MB are TENTATIVE (the
 *    owner never answered the size question; 15 MB is the
 *    suggested value, the 10 MB line is the pre-existing media
 *    warning line).
 *  - WHO_CAN_LISTEN = ALL is TENTATIVE (suggested: every logged-in
 *    user, the avatar rule; the friends-only alternative would
 *    need a bucket-policy change, not just this constant).
 *  - SUBTITLE_MODE = UPLOADER_NICKNAME is TENTATIVE (suggested:
 *    the fullscreen sub-line shows the uploader's nickname).
 */
object MusicLogic {

    /** Hard cap: a file bigger than this cannot be saved (§87.0, tentative). */
    const val MAX_BYTES: Long = 15L * 1024L * 1024L

    /** Warning line: above this the editor shows a size note but still saves (§87.0). */
    const val WARN_BYTES: Long = 10L * 1024L * 1024L

    /** Song-title cap, in characters (§87.3). */
    const val TITLE_MAX_CHARS = 40

    /** How long a paused song sits before the player stops itself (§87.5). */
    const val PAUSED_AUTO_STOP_MS: Long = 10L * 60L * 1000L

    /** Pointing at a song that yields no data for this long becomes the error state (§87.4). */
    const val LOAD_TIMEOUT_MS: Long = 15_000L

    /** Who may listen (§87.0, tentative): every logged-in user, the avatar rule. */
    const val WHO_CAN_LISTEN_ALL = "all"

    /** Fullscreen sub-line (§87.0, tentative): the uploader's nickname. */
    const val SUBTITLE_UPLOADER_NICKNAME = "uploader_nickname"

    /** The public-facing song identifier: owner + bucket path, or a local-preview marker. */
    fun songKey(ownerId: String, musicPath: String?): String =
        "$ownerId|${musicPath ?: ""}"

    /** The preview song's key: it has no bucket path yet (§87.5). */
    fun localSongKey(title: String): String = "local|$title"

    /** `m:ss` — 0 → "0:00", 227 → "3:47", 3661 → "61:01". */
    fun formatDuration(totalSeconds: Int): String {
        val s = totalSeconds.coerceAtLeast(0)
        return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
    }

    /** "played / total" while playing (§87.4), e.g. "1:02 / 3:47". */
    fun formatElapsed(positionMs: Long, durationMs: Long): String =
        "${formatDuration((positionMs / 1000).toInt())} / ${formatDuration((durationMs / 1000).toInt())}"

    /** 0..1 progress for the capsule bar and the fullscreen slider (§87.4). */
    fun progressFraction(positionMs: Long, durationMs: Long): Float {
        if (durationMs <= 0) return 0f
        return (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
    }

    /** File name → display title: strip folders and the suffix ("my song.mp3" → "my song"). */
    fun titleFromFileName(fileName: String): String {
        val base = fileName.substringAfterLast('/').substringAfterLast('\\')
        val dot = base.lastIndexOf('.')
        val stem = if (dot > 0) base.substring(0, dot) else base
        return stem.trim().ifEmpty { base.trim() }
    }

    /** Title rules (§87.3): trim, empty falls back to the file name, over 40 chars truncates. */
    fun cleanTitle(raw: String, fallbackFileName: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return titleFromFileName(fallbackFileName).take(TITLE_MAX_CHARS)
        return trimmed.take(TITLE_MAX_CHARS)
    }

    /** Outcome of the picked-file gate (§87.3). */
    sealed interface PickCheck {
        /** The file is an MP3 and fits; [warnLarge] is true above the 10 MB line. */
        data class Ok(val warnLarge: Boolean) : PickCheck

        /** Not an MP3 by MIME, name or header. */
        data object NotMp3 : PickCheck

        /** An MP3, but over the 15 MB hard cap. */
        data object TooLarge : PickCheck
    }

    /**
     * The MP3 gate (§87.3): accept when ANY of the three signals
     * says MP3 — the MIME type (audio/mpeg), the file name
     * (.mp3), or the file header (an ID3 tag or an MPEG frame
     * sync). Pickers on some devices report a generic MIME, so
     * one signal alone must never reject a real MP3; a file with
     * none of the three is not an MP3.
     */
    fun validatePickedFile(mimeType: String?, fileName: String?, bytes: ByteArray): PickCheck {
        if (bytes.size.toLong() > MAX_BYTES) return PickCheck.TooLarge
        val mimeOk = mimeType?.lowercase()?.trim() == "audio/mpeg"
        val nameOk = fileName?.lowercase()?.trim()?.endsWith(".mp3") == true
        val headerOk = isMp3Header(bytes)
        if (!mimeOk && !nameOk && !headerOk) return PickCheck.NotMp3
        return PickCheck.Ok(warnLarge = bytes.size.toLong() > WARN_BYTES)
    }

    /** ID3 tag ("ID3") or an MPEG audio frame sync (0xFF 0xFB/0xF3/0xF2). */
    fun isMp3Header(bytes: ByteArray): Boolean {
        if (bytes.size >= 3 &&
            bytes[0] == 'I'.code.toByte() &&
            bytes[1] == 'D'.code.toByte() &&
            bytes[2] == '3'.code.toByte()
        ) return true
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() &&
            (bytes[1].toInt() and 0xE0) == 0xE0
        ) return true
        return false
    }

    /** Human size for the ">10MB" note (§87.3): whole megabytes, e.g. 12 MB → "12". */
    fun sizeMb(bytes: Long): Long = (bytes + 1024L * 1024L - 1) / (1024L * 1024L)

    /**
     * What the system-back key does while the music editor is open
     * (§89.2): back is "put it away for now", never "throw it
     * away". The preview stops at once; the unsaved pick stays as
     * a draft the user can resume; the editor closes. A second
     * back press (editor already closed) leaves the page normally.
     * Cancel is different on purpose — an explicit tap on Cancel
     * discards the draft (§89.2: back ≠ cancel).
     */
    data class EditorBackDecision(
        val stopPreview: Boolean,
        val keepDraft: Boolean,
        val closeEditor: Boolean
    )

    fun onEditorBack(hasDraft: Boolean, previewPlaying: Boolean): EditorBackDecision =
        EditorBackDecision(
            stopPreview = previewPlaying,
            keepDraft = hasDraft,
            closeEditor = true
        )
}
