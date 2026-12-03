package com.tuxunchat.android.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Pure moments-draft rules (design card §96.2), unit-tested: what
 * counts as a draft, and the normalize step that keeps the stored
 * form canonical (blank text is no text, an illegal visibility
 * falls back to public, remind ids are capped at the picker's
 * limit, a video without its thumbnail is no video at all).
 */
object MomentsDraftLogic {

    const val MAX_REMIND_IDS = 10

    @Serializable
    data class Draft(
        val text: String = "",
        val imageNames: List<String> = emptyList(),
        val videoName: String? = null,
        val videoThumbName: String? = null,
        val videoDurationSec: Int = 0,
        val visibility: String = Moment.VISIBILITY_PUBLIC,
        val spoiler: Boolean = false,
        val remindIds: List<String> = emptyList()
    )

    /** The editor content a save carries, media still as bytes. */
    data class Input(
        val text: String = "",
        val images: List<ByteArray> = emptyList(),
        val videoBytes: ByteArray? = null,
        val videoThumb: ByteArray? = null,
        val videoDurationSec: Int = 0,
        val visibility: String = Moment.VISIBILITY_PUBLIC,
        val spoiler: Boolean = false,
        val remindIds: List<String> = emptyList()
    )

    /** Media read back from disk for a stored draft. */
    data class RestoredMedia(
        val images: List<ByteArray>,
        val video: com.tuxunchat.android.util.VideoIntake.Loaded?
    )

    fun isEmpty(draft: Draft): Boolean =
        com.tuxunchat.android.util.TextLimits.isEffectivelyBlank(draft.text) &&
            draft.imageNames.isEmpty() && draft.videoName == null

    /** Trims the edges only — the body is never silently cut. */
    fun normalizeText(text: String): String = text.trim()

    fun normalizeVisibility(visibility: String): String =
        if (visibility == Moment.VISIBILITY_PRIVATE) {
            Moment.VISIBILITY_PRIVATE
        } else {
            Moment.VISIBILITY_PUBLIC
        }

    fun normalizeRemindIds(ids: List<String>): List<String> =
        ids.distinct().take(MAX_REMIND_IDS)

    /** A video counts only with its thumbnail; half a video is no video. */
    fun hasVideo(draft: Draft): Boolean =
        draft.videoName != null && draft.videoThumbName != null

    /** The canonical draft for an editor [Input], or null when it holds nothing. */
    fun toDraft(input: Input, imageNames: List<String>, videoName: String?): Draft {
        val videoComplete = input.videoBytes != null && input.videoThumb != null
        return Draft(
            text = normalizeText(input.text),
            imageNames = imageNames,
            videoName = if (videoComplete) videoName else null,
            videoThumbName = if (videoComplete) VIDEO_THUMB_NAME else null,
            videoDurationSec = if (videoComplete) input.videoDurationSec else 0,
            visibility = normalizeVisibility(input.visibility),
            spoiler = input.spoiler,
            remindIds = normalizeRemindIds(input.remindIds)
        )
    }

    const val VIDEO_NAME = "video.bin"
    const val VIDEO_THUMB_NAME = "video_thumb.jpg"

    fun imageName(index: Int): String = "img_$index.jpg"
}

/**
 * An unfinished moments post, kept on this device only (design
 * card §96.2): one JSON file for the text and choices, plus the
 * already-compressed photos / video bytes in a per-account
 * directory next to it. Like [DraftsStore] it is per-account
 * (`moments_draft_<uid>.json` + `moments_draft_<uid>/`), never
 * leaves the device, and never enters the chat-history export.
 * Writes are fire-and-forget from the UI (debounced by the
 * caller, saved again on page exit); reads come from the flow.
 */
class MomentsDraftStore(context: Context) {

    private val appContext = context.applicationContext
    private val filesDir = context.applicationContext.filesDir
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var boundUid: String? = null
    /** Same generation guard as DraftsStore: a stale load checks it before publishing. */
    private val bindGeneration = java.util.concurrent.atomic.AtomicInteger(0)

    @Volatile
    private var activeFile: File? = null

    @Volatile
    private var activeDir: File? = null

    /** The stored draft, or null when there is none. */
    val draft = MutableStateFlow<MomentsDraftLogic.Draft?>(null)
    val loaded = MutableStateFlow(false)

    /** The last input that was actually persisted, so a text-only edit rewrites JSON only. */
    @Volatile
    private var lastSaved: MomentsDraftLogic.Input? = null

    /**
     * Points the store at [uid]'s files (adopting the legacy global
     * files for the first account bound after the upgrade) and loads
     * them. A null [uid] unbinds and clears in-memory state.
     */
    fun bindAccount(uid: String?) {
        if (uid == boundUid && (uid == null || loaded.value)) return
        boundUid = uid
        val generation = bindGeneration.incrementAndGet()
        loaded.value = false
        ioScope.launch {
            mutex.withLock {
                if (generation != bindGeneration.get()) return@withLock
                activeFile = uid?.let {
                    AccountScope.scopedFile(
                        filesDir, "moments_draft.json", "moments_draft_$it.json"
                    )
                }
                activeDir = uid?.let {
                    AccountScope.scopedDir(
                        filesDir, "moments_draft", "moments_draft_$it"
                    )
                }
                lastSaved = null
                draft.value = activeFile?.let { readFromDisk(it) } ?: null
                loaded.value = true
            }
        }
    }

    /** Reloads the currently bound account's draft from disk. */
    fun loadAsync() {
        ioScope.launch {
            mutex.withLock {
                draft.value = activeFile?.let { readFromDisk(it) } ?: null
                loaded.value = true
            }
        }
    }

    /**
     * Stores the editor [input] as the draft; an editor holding
     * nothing clears it. Media is rewritten only when the media
     * itself changed (same list / video instance = same bytes);
     * a text-only edit rewrites the JSON alone.
     */
    fun saveDraft(input: MomentsDraftLogic.Input) {
        ioScope.launch {
            mutex.withLock {
                val previous = lastSaved
                val mediaChanged = previous == null ||
                    previous.images.size != input.images.size ||
                    previous.images.indices.any { i -> previous.images[i] !== input.images[i] } ||
                    previous.videoBytes !== input.videoBytes ||
                    previous.videoThumb !== input.videoThumb
                val metaChanged = previous == null ||
                    previous.text != input.text ||
                    previous.visibility != input.visibility ||
                    previous.spoiler != input.spoiler ||
                    previous.remindIds != input.remindIds ||
                    previous.videoDurationSec != input.videoDurationSec
                if (!mediaChanged && !metaChanged) return@withLock
                val dir = activeDir
                val target = activeFile ?: return@withLock
                if (dir == null) return@withLock
                val imageNames = input.images.indices.map { MomentsDraftLogic.imageName(it) }
                val videoName = if (input.videoBytes != null && input.videoThumb != null) {
                    MomentsDraftLogic.VIDEO_NAME
                } else {
                    null
                }
                val canonical = MomentsDraftLogic.toDraft(input, imageNames, videoName)
                if (MomentsDraftLogic.isEmpty(canonical)) {
                    clearLocked(target, dir)
                    lastSaved = null
                    draft.value = null
                    return@withLock
                }
                if (mediaChanged) {
                    input.images.forEachIndexed { index, bytes ->
                        runCatching {
                            com.tuxunchat.android.util.AtomicFiles.writeBytesAtomic(
                                File(dir, imageNames[index]), bytes
                            )
                        }
                    }
                    if (videoName != null) {
                        runCatching {
                            com.tuxunchat.android.util.AtomicFiles.writeBytesAtomic(
                                File(dir, MomentsDraftLogic.VIDEO_NAME), input.videoBytes!!
                            )
                        }
                        runCatching {
                            com.tuxunchat.android.util.AtomicFiles.writeBytesAtomic(
                                File(dir, MomentsDraftLogic.VIDEO_THUMB_NAME), input.videoThumb!!
                            )
                        }
                    }
                    pruneMediaLocked(dir, imageNames.toSet() +
                        setOfNotNull(videoName, MomentsDraftLogic.VIDEO_THUMB_NAME.takeIf { videoName != null }))
                }
                runCatching {
                    com.tuxunchat.android.util.AtomicFiles.writeTextAtomic(
                        target,
                        json.encodeToString(
                            MomentsDraftLogic.Draft.serializer(), canonical
                        )
                    )
                }
                lastSaved = input
                draft.value = canonical
            }
        }
    }

    /** Deletes the draft JSON and every media file. */
    fun clearDraft() {
        ioScope.launch {
            mutex.withLock {
                val target = activeFile
                val dir = activeDir
                if (target != null && dir != null) clearLocked(target, dir)
                lastSaved = null
                draft.value = null
            }
        }
    }

    /** Reads one stored media file back; anything off-pattern is refused. */
    suspend fun readMedia(name: String): ByteArray? = withContext(Dispatchers.IO) {
        if (name.contains("/") || name.contains("..")) return@withContext null
        val dir = activeDir ?: return@withContext null
        val file = File(dir, name)
        if (!file.exists()) return@withContext null
        runCatching { file.readBytes() }.getOrNull()
    }

    /** Reads all media for a stored [draft]; a missing file drops that item, never the draft. */
    suspend fun loadDraftMedia(
        draft: MomentsDraftLogic.Draft
    ): MomentsDraftLogic.RestoredMedia = withContext(Dispatchers.IO) {
        val images = draft.imageNames.mapNotNull { readMedia(it) }
        val video = if (MomentsDraftLogic.hasVideo(draft)) {
            val bytes = readMedia(draft.videoName!!)
            val thumb = readMedia(draft.videoThumbName!!)
            if (bytes != null && thumb != null) {
                com.tuxunchat.android.util.VideoIntake.Loaded(
                    bytes = bytes, thumbJpeg = thumb, durationSec = draft.videoDurationSec
                )
            } else {
                null
            }
        } else {
            null
        }
        MomentsDraftLogic.RestoredMedia(images = images, video = video)
    }

    private fun clearLocked(target: File, dir: File) {
        runCatching { target.delete() }
        runCatching { target.let { File(it.path + ".corrupt") }.delete() }
        runCatching { target.let { File(it.path + ".tmp") }.delete() }
        dir.listFiles()?.forEach { runCatching { it.delete() } }
    }

    /** Deletes media files the current draft no longer references. */
    private fun pruneMediaLocked(dir: File, keep: Set<String>) {
        dir.listFiles()?.forEach { file ->
            if (file.name !in keep) runCatching { file.delete() }
        }
    }

    private fun readFromDisk(file: File): MomentsDraftLogic.Draft? {
        if (!file.exists()) return null
        return try {
            val parsed = json.decodeFromString<MomentsDraftLogic.Draft>(file.readText())
            pruneMissingMedia(parsed)
        } catch (e: Exception) {
            // Same D15 rule as DraftsStore: keep the undecodable file
            // as evidence instead of silently starting empty.
            if (com.tuxunchat.android.util.AtomicFiles.preserveCorrupt(file)) {
                com.tuxunchat.android.util.StoreRecovery.record(
                    appContext, com.tuxunchat.android.util.StoreRecovery.MOMENTS_DRAFT
                )
            }
            null
        }
    }

    /** A stored draft whose media files are gone loses those items, not the whole draft. */
    private fun pruneMissingMedia(
        parsed: MomentsDraftLogic.Draft
    ): MomentsDraftLogic.Draft? {
        val dir = activeDir
        if (dir == null) return parsed
        val images = parsed.imageNames.filter { File(dir, it).exists() }
        val videoOk = if (MomentsDraftLogic.hasVideo(parsed)) {
            File(dir, parsed.videoName!!).exists() &&
                File(dir, parsed.videoThumbName!!).exists()
        } else {
            false
        }
        val pruned = parsed.copy(
            imageNames = images,
            videoName = if (videoOk) parsed.videoName else null,
            videoThumbName = if (videoOk) parsed.videoThumbName else null,
            videoDurationSec = if (videoOk) parsed.videoDurationSec else 0
        )
        return if (MomentsDraftLogic.isEmpty(pruned)) null else pruned
    }
}
