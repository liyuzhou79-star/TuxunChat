package com.tuxunchat.android.data

import io.github.jan.supabase.storage.SortOrder
import io.github.jan.supabase.storage.storage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Manual server-file cleanup (design card §42): the server keeps
 * everything by default (the owner's call — no delete-on-fetch),
 * and this is the broom closet: a server-driven listing of the
 * files *I* uploaded, so the user can tick off the ones to drop
 * and free storage quota.
 *
 * The listing comes from the storage list API alone, never from
 * local records — a file whose message/moment is long gone from
 * this phone (an orphan) still shows up and can still be deleted.
 * Local data only *labels* rows (chat photo / moment video /
 * avatar …) through the refs map; a missing label never hides a
 * file, it just marks it as an orphan.
 *
 * Boundaries, all enforced client-side as well as by the bucket
 * policies: listing only ever touches the `<my uid>` prefix of the
 * two buckets, and deletion re-checks every path's first segment
 * against my uid before any request goes out.
 */

/** What a listed file is, for its icon. */
enum class ServerFileKind { IMAGE, VIDEO, VOICE, STICKER, FILE }

/** Where a listed file came from, when local data can still tell. */
enum class ServerFileTag {
    CHAT_IMAGE, CHAT_VOICE, CHAT_VIDEO, CHAT_VIDEO_THUMB, CHAT_STICKER,
    MOMENT_IMAGE, MOMENT_VIDEO, AVATAR, COVER
}

data class ServerFileEntry(
    val bucket: String,
    /** Full bucket path, always starting with `<my uid>/`. */
    val path: String,
    /** Subfolder under my root ("" for files directly under it). */
    val folder: String,
    /** -1 when the storage metadata carries no size. */
    val sizeBytes: Long,
    /** 0 when the storage metadata carries no creation time. */
    val createdMs: Long,
    val tag: ServerFileTag?
) {
    val name: String get() = path.substringAfterLast('/')
    /** Selection identity across both buckets. */
    val key: String get() = "$bucket|$path"
    val orphan: Boolean get() = tag == null
}

data class ServerFileGroup(
    val key: String,
    val entries: List<ServerFileEntry>
) {
    val totalBytes: Long get() = ServerFilesLogic.knownSizeTotal(entries)
}

/** Pure decisions of the cleanup page: grouping, kinds, totals. Unit-tested. */
object ServerFilesLogic {

    const val MAX_FOLDERS = 100
    const val PAGE_SIZE = 100
    const val MAX_PER_FOLDER = 1000
    const val MAX_TOTAL = 2000
    const val DELETE_CHUNK = 50

    const val GROUP_MOMENTS = "moments"
    const val GROUP_OTHER = "other"
    const val GROUP_SELF = "self"

    /** Display kind: the refs tag wins; the file name is the fallback. */
    fun kindOf(tag: ServerFileTag?, name: String): ServerFileKind = when (tag) {
        ServerFileTag.CHAT_IMAGE, ServerFileTag.MOMENT_IMAGE,
        ServerFileTag.AVATAR, ServerFileTag.COVER -> ServerFileKind.IMAGE
        ServerFileTag.CHAT_VIDEO, ServerFileTag.CHAT_VIDEO_THUMB,
        ServerFileTag.MOMENT_VIDEO -> ServerFileKind.VIDEO
        ServerFileTag.CHAT_VOICE -> ServerFileKind.VOICE
        ServerFileTag.CHAT_STICKER -> ServerFileKind.STICKER
        null -> when {
            name.endsWith(".thumb.bin") -> ServerFileKind.VIDEO
            name.endsWith(".mp4.bin") || name.endsWith(".mp4") -> ServerFileKind.VIDEO
            name.endsWith(".jpg") || name.endsWith(".jpeg") ||
                name.endsWith(".png") || name.endsWith(".webp") -> ServerFileKind.IMAGE
            name.endsWith(".m4a") || name.endsWith(".aac") ||
                name.endsWith(".mp3") || name.endsWith(".ogg") -> ServerFileKind.VOICE
            else -> ServerFileKind.FILE
        }
    }

    /**
     * Group key for one entry: chat files group by their subfolder
     * (a peer uid, `group-<gid>`, my own uid for the self-chat, or
     * anything else under "other"); every moments-bucket file lands
     * in the single moments group.
     */
    fun groupKeyOf(entry: ServerFileEntry, myId: String): String {
        if (entry.bucket == MomentsRepository.BUCKET) return GROUP_MOMENTS
        val folder = entry.folder
        return when {
            folder.isEmpty() -> GROUP_OTHER
            folder == myId -> GROUP_SELF
            folder.startsWith("group-") -> "group:" + folder.removePrefix("group-")
            else -> "peer:$folder"
        }
    }

    /**
     * Groups in display order: chat groups first (busiest — the one
     * holding the newest file — first), the moments group last.
     * Inside a group: newest first, path as the stable tiebreak.
     */
    fun buildGroups(
        entries: List<ServerFileEntry>,
        myId: String
    ): List<ServerFileGroup> {
        val byKey = entries.groupBy { groupKeyOf(it, myId) }
        val sorted = byKey.map { (key, rows) ->
            ServerFileGroup(
                key,
                rows.sortedWith(
                    compareByDescending<ServerFileEntry> { it.createdMs }
                        .thenBy { it.path }
                )
            )
        }
        return sorted.sortedWith(
            compareBy<ServerFileGroup> { it.key == GROUP_MOMENTS }
                .thenByDescending { group -> group.entries.maxOfOrNull { it.createdMs } ?: 0L }
                .thenBy { it.key }
        )
    }

    /** Sum of the sizes that are known; unknown sizes never fake a number. */
    fun knownSizeTotal(entries: Collection<ServerFileEntry>): Long =
        entries.sumOf { if (it.sizeBytes > 0) it.sizeBytes else 0L }

    fun unknownSizeCount(entries: Collection<ServerFileEntry>): Int =
        entries.count { it.sizeBytes < 0 }

    /** Defense in depth: only paths under my own folder may be deleted. */
    fun ownPathsOnly(entries: List<ServerFileEntry>, myId: String): List<ServerFileEntry> =
        entries.filter { it.path.substringBefore('/') == myId }

    fun toggleSelection(selected: Set<String>, key: String): Set<String> =
        if (key in selected) selected - key else selected + key

    /** Group header checkbox: whole group in → drop it, else add it all. */
    fun toggleGroup(selected: Set<String>, group: ServerFileGroup): Set<String> {
        val keys = group.entries.map { it.key }
        return if (keys.all { it in selected }) {
            selected - keys.toSet()
        } else {
            selected + keys
        }
    }
}

class ServerFilesRepository {

    sealed interface ListOutcome {
        data class Ok(
            val entries: List<ServerFileEntry>,
            val truncated: Boolean
        ) : ListOutcome

        data class Failed(val message: String) : ListOutcome
        data object NotConfigured : ListOutcome
    }

    data class DeleteOutcome(
        val deleted: List<ServerFileEntry>,
        val failed: List<ServerFileEntry>
    )

    /**
     * Enumerates my files in both buckets. [refs] only labels rows;
     * it never filters. Folder walking is capped per
     * [ServerFilesLogic]; hitting a cap sets the truncated flag
     * instead of silently pretending the list is complete.
     */
    suspend fun listMyFiles(
        me: String,
        refs: Map<String, ServerFileTag>
    ): ListOutcome = withContext(Dispatchers.IO) {
        val client = Backend.client ?: return@withContext ListOutcome.NotConfigured
        try {
            val entries = mutableListOf<ServerFileEntry>()
            var truncated = false

            // chat-images: <me>/<peer or group-…>/<file>
            val chatBucket = client.storage.from(ChatRepository.BUCKET)
            val root = chatBucket.list(me) {
                limit = ServerFilesLogic.MAX_FOLDERS + 1
                sortBy("created_at", SortOrder.DESC)
            }
            val folders = root.filter { it.id == null }.map { it.name }
            if (folders.size > ServerFilesLogic.MAX_FOLDERS) truncated = true
            // Files sitting directly under my root (shouldn't happen,
            // but if one is there it is mine and it gets listed).
            for (obj in root) {
                if (obj.id == null) continue
                if (entries.size >= ServerFilesLogic.MAX_TOTAL) {
                    truncated = true
                    break
                }
                entries += entryOf(
                    ChatRepository.BUCKET, "$me/${obj.name}", "",
                    obj, refs
                )
            }
            for (folder in folders.take(ServerFilesLogic.MAX_FOLDERS)) {
                var offset = 0
                var folderCount = 0
                while (folderCount < ServerFilesLogic.MAX_PER_FOLDER) {
                    val page = chatBucket.list("$me/$folder") {
                        limit = ServerFilesLogic.PAGE_SIZE
                        this.offset = offset
                        sortBy("created_at", SortOrder.DESC)
                    }
                    val files = page.filter { it.id != null }
                    if (files.isEmpty()) break
                    for (obj in files) {
                        if (folderCount >= ServerFilesLogic.MAX_PER_FOLDER ||
                            entries.size >= ServerFilesLogic.MAX_TOTAL
                        ) {
                            truncated = true
                            break
                        }
                        entries += entryOf(
                            ChatRepository.BUCKET, "$me/$folder/${obj.name}",
                            folder, obj, refs
                        )
                        folderCount++
                    }
                    if (page.size < ServerFilesLogic.PAGE_SIZE) break
                    offset += ServerFilesLogic.PAGE_SIZE
                }
                if (entries.size >= ServerFilesLogic.MAX_TOTAL) {
                    truncated = true
                    break
                }
            }

            // moments: <me>/<file> — one level only.
            val momentsBucket = client.storage.from(MomentsRepository.BUCKET)
            var offset = 0
            var momentsCount = 0
            while (momentsCount < ServerFilesLogic.MAX_PER_FOLDER) {
                val page = momentsBucket.list(me) {
                    limit = ServerFilesLogic.PAGE_SIZE
                    this.offset = offset
                    sortBy("created_at", SortOrder.DESC)
                }
                val files = page.filter { it.id != null }
                if (files.isEmpty()) break
                for (obj in files) {
                    if (momentsCount >= ServerFilesLogic.MAX_PER_FOLDER ||
                        entries.size >= ServerFilesLogic.MAX_TOTAL
                    ) {
                        truncated = true
                        break
                    }
                    entries += entryOf(
                        MomentsRepository.BUCKET, "$me/${obj.name}", "",
                        obj, refs
                    )
                    momentsCount++
                }
                if (page.size < ServerFilesLogic.PAGE_SIZE) break
                offset += ServerFilesLogic.PAGE_SIZE
            }

            ListOutcome.Ok(entries, truncated)
        } catch (e: Exception) {
            ListOutcome.Failed(
                com.tuxunchat.android.util.Str.get(
                    com.tuxunchat.android.R.string.cleanup_load_failed
                )
            )
        }
    }

    @OptIn(kotlin.time.ExperimentalTime::class)
    private fun entryOf(
        bucket: String,
        path: String,
        folder: String,
        obj: io.github.jan.supabase.storage.FileObject,
        refs: Map<String, ServerFileTag>
    ): ServerFileEntry {
        val size = (obj.metadata?.get("size") as? JsonPrimitive)?.let { prim ->
            prim.longOrNull ?: prim.content.toLongOrNull()
        } ?: -1L
        val created = runCatching { obj.createdAt?.toEpochMilliseconds() }.getOrNull() ?: 0L
        return ServerFileEntry(
            bucket = bucket,
            path = path,
            folder = folder,
            sizeBytes = size,
            createdMs = created,
            tag = refs[path]
        )
    }

    /**
     * Deletes the given files, bucket by bucket, in chunks. A chunk
     * that fails is retried file by file so the receipt can name
     * exactly what is gone and what is still there; nothing is
     * rolled back and nothing pretends to have succeeded.
     */
    suspend fun deleteFiles(
        entries: List<ServerFileEntry>,
        myId: String,
        onProgress: (deletedSoFar: Int) -> Unit = {}
    ): DeleteOutcome = withContext(Dispatchers.IO) {
        val client = Backend.client
            ?: return@withContext DeleteOutcome(emptyList(), entries)
        val mine = ServerFilesLogic.ownPathsOnly(entries, myId)
        val refused = entries - mine.toSet()
        val deleted = mutableListOf<ServerFileEntry>()
        val failed = mutableListOf<ServerFileEntry>()
        failed += refused
        for ((bucket, rows) in mine.groupBy { it.bucket }) {
            val api = client.storage.from(bucket)
            for (chunk in rows.chunked(ServerFilesLogic.DELETE_CHUNK)) {
                val chunkOk = runCatching {
                    api.delete(chunk.map { it.path })
                    true
                }.getOrDefault(false)
                if (chunkOk) {
                    deleted += chunk
                    onProgress(deleted.size)
                    continue
                }
                for (entry in chunk) {
                    val ok = runCatching {
                        api.delete(listOf(entry.path))
                        true
                    }.getOrDefault(false)
                    if (ok) {
                        deleted += entry
                        onProgress(deleted.size)
                    } else {
                        failed += entry
                    }
                }
            }
        }
        DeleteOutcome(deleted, failed)
    }
}
