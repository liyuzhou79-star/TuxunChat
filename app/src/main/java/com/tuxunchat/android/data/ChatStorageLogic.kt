package com.tuxunchat.android.data

import com.tuxunchat.android.crypto.MessageCrypto
import java.io.File

/**
 * Per-conversation storage accounting (design card §105): which
 * conversation's sealed media is actually sitting in
 * filesDir/imgcache, and how much disk a per-conversation cache
 * clear frees.
 *
 * Attribution never decrypts: the bucket path rides in the clear
 * prefix of every media ciphertext envelope (MessageCrypto's
 * parse*Payload family), and the cache filename is the path's last
 * segment — the same rule the download path uses
 * (ChatRepository.imagePlainBytes / GroupRepository.loadSealedFile).
 * Only files that are actually on disk count; a message whose
 * attachment was never downloaded occupies nothing here.
 *
 * A file is attributed to exactly one conversation: the one whose
 * earliest message references it (forwards share one bucket path,
 * img2:/gimg2:). Rows therefore add up to the referenced part of
 * imgcache, never more. Files no message references (a deleted
 * conversation, another account's cache) belong to no row and are
 * never touched by a per-conversation clear — the global "clear
 * cache" still handles them.
 */
object ChatStorageLogic {

    enum class MediaKind { IMAGE, VIDEO, VOICE, STICKER }

    data class ConvUsage(
        val key: String,
        val isGroup: Boolean,
        val peerId: String? = null,
        val groupId: String? = null,
        val imageBytes: Long = 0,
        val videoBytes: Long = 0,
        val voiceBytes: Long = 0,
        val stickerBytes: Long = 0,
        /** Cache filenames owned by this conversation (for clearing). */
        val files: Set<String> = emptySet()
    ) {
        val totalBytes: Long get() = imageBytes + videoBytes + voiceBytes + stickerBytes
    }

    private data class Ref(
        val key: String,
        val isGroup: Boolean,
        val peerId: String?,
        val groupId: String?,
        val kind: MediaKind,
        val createdMs: Long
    )

    /**
     * Attributes [cacheFiles] (imgcache filename → bytes on disk) to
     * conversations. [myId] may be null when no account is bound —
     * then only group rows are produced, because a DM peer cannot be
     * derived without it. Rows are sorted by total bytes, largest
     * first; conversations with nothing on disk do not appear.
     * Recalled, pending and failed rows count like any other: their
     * sealed files still occupy disk, and clearing them breaks
     * nothing (the bubble shows the recall notice, and a live
     * message re-downloads on demand).
     */
    fun attribute(
        dmMessages: List<LocalMessage>,
        groupMessages: List<LocalGroupMessage>,
        myId: String?,
        cacheFiles: Map<String, Long>,
        crypto: MessageCrypto
    ): List<ConvUsage> {
        val best = mutableMapOf<String, Ref>()
        fun note(
            path: String,
            kind: MediaKind,
            key: String,
            isGroup: Boolean,
            peerId: String?,
            groupId: String?,
            createdMs: Long
        ) {
            val fileName = path.substringAfterLast('/')
            if (fileName.isBlank() || fileName.contains('/') || !cacheFiles.containsKey(fileName)) return
            val prev = best[fileName]
            if (prev == null || createdMs < prev.createdMs ||
                (createdMs == prev.createdMs && key < prev.key)
            ) {
                best[fileName] = Ref(key, isGroup, peerId, groupId, kind, createdMs)
            }
        }
        if (myId != null) {
            for (m in dmMessages) {
                if (m.msgType != MessageRow.TYPE_IMAGE) continue
                val peer = m.peerId(myId)
                val key = "dm:$peer"
                when {
                    m.isVideo() -> crypto.parseVideoPayload(m.ciphertext)?.let {
                        note(it.videoPath, MediaKind.VIDEO, key, false, peer, null, m.createdMs)
                        note(it.thumbPath, MediaKind.VIDEO, key, false, peer, null, m.createdMs)
                    }
                    m.isVoice() -> crypto.parseVoicePayload(m.ciphertext)?.let {
                        note(it.path, MediaKind.VOICE, key, false, peer, null, m.createdMs)
                    }
                    m.isSticker() -> crypto.parseStickerPayload(m.ciphertext)?.let {
                        note(it.path, MediaKind.STICKER, key, false, peer, null, m.createdMs)
                    }
                    m.isImage() -> crypto.parseImagePayload(m.ciphertext)?.let {
                        note(it.path, MediaKind.IMAGE, key, false, peer, null, m.createdMs)
                    }
                }
            }
        }
        for (m in groupMessages) {
            if (m.msgType != MessageRow.TYPE_IMAGE) continue
            val key = "group:${m.groupId}"
            when {
                m.isVideo() -> crypto.parseGroupVideoPayload(m.ciphertext)?.let {
                    note(it.videoPath, MediaKind.VIDEO, key, true, null, m.groupId, m.createdMs)
                    note(it.thumbPath, MediaKind.VIDEO, key, true, null, m.groupId, m.createdMs)
                }
                m.isVoice() -> crypto.parseGroupVoicePayload(m.ciphertext)?.let {
                    note(it.path, MediaKind.VOICE, key, true, null, m.groupId, m.createdMs)
                }
                m.isSticker() -> crypto.parseGroupStickerPayload(m.ciphertext)?.let {
                    note(it.path, MediaKind.STICKER, key, true, null, m.groupId, m.createdMs)
                }
                m.isImage() -> crypto.parseGroupImagePayload(m.ciphertext)?.let {
                    note(it.path, MediaKind.IMAGE, key, true, null, m.groupId, m.createdMs)
                }
            }
        }
        val byKey = mutableMapOf<String, ConvUsage>()
        for ((fileName, ref) in best) {
            val size = cacheFiles[fileName] ?: continue
            val cur = byKey[ref.key] ?: ConvUsage(
                key = ref.key,
                isGroup = ref.isGroup,
                peerId = ref.peerId,
                groupId = ref.groupId
            )
            byKey[ref.key] = when (ref.kind) {
                MediaKind.IMAGE -> cur.copy(imageBytes = cur.imageBytes + size, files = cur.files + fileName)
                MediaKind.VIDEO -> cur.copy(videoBytes = cur.videoBytes + size, files = cur.files + fileName)
                MediaKind.VOICE -> cur.copy(voiceBytes = cur.voiceBytes + size, files = cur.files + fileName)
                MediaKind.STICKER -> cur.copy(stickerBytes = cur.stickerBytes + size, files = cur.files + fileName)
            }
        }
        return byKey.values.filter { it.totalBytes > 0 }
            .sortedWith(compareByDescending<ConvUsage> { it.totalBytes }.thenBy { it.key })
    }

    /**
     * Deletes only the named files inside [cacheDir] — plain files,
     * never directories, never anything outside the directory (names
     * carrying a separator or a dot-dot are skipped outright).
     * Returns the bytes actually freed. Message rows, favorites,
     * sticker packs, export snapshots and server files are different
     * directories and are never passed in here.
     */
    fun clearFiles(cacheDir: File, files: Set<String>): Long {
        var freed = 0L
        for (name in files) {
            if (name.isBlank() || name.contains('/') || name.contains('\\') ||
                name == "." || name == ".."
            ) continue
            val file = File(cacheDir, name)
            if (!file.isFile) continue
            val size = file.length()
            if (runCatching { file.delete() }.getOrDefault(false)) freed += size
        }
        return freed
    }
}
