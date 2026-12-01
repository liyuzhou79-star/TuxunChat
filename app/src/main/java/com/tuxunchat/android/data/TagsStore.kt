package com.tuxunchat.android.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/** Local friend tags (§18.10): tag names + which friends carry them. */
@Serializable
data class TagsData(
    val tags: List<String> = emptyList(),
    val assignments: Map<String, Set<String>> = emptyMap()
)

/**
 * Pure tag transforms (§18.10), unit-tested. Tag names are trimmed;
 * blank names and duplicates are rejected. Assignments only ever
 * reference existing tags, and a friend with no tags has no entry.
 */
object TagsLogic {

    fun normalizeName(name: String): String = name.trim()

    /** The data after creating [name], or null when blank/duplicate. */
    fun create(data: TagsData, name: String): TagsData? {
        val cleaned = normalizeName(name)
        if (cleaned.isEmpty() || cleaned in data.tags) return null
        return data.copy(tags = data.tags + cleaned)
    }

    /** The data after renaming [old] to [new], or null when invalid. */
    fun rename(data: TagsData, old: String, new: String): TagsData? {
        val cleaned = normalizeName(new)
        if (old !in data.tags) return null
        if (cleaned.isEmpty()) return null
        if (cleaned != old && cleaned in data.tags) return null
        if (cleaned == old) return data
        val nextTags = data.tags.map { if (it == old) cleaned else it }
        val nextAssignments = data.assignments.mapValues { (_, friendTags) ->
            if (old in friendTags) (friendTags - old) + cleaned else friendTags
        }
        return TagsData(nextTags, nextAssignments)
    }

    /** The data after deleting [name] and clearing it from everyone. */
    fun delete(data: TagsData, name: String): TagsData {
        if (name !in data.tags) return data
        val nextAssignments = data.assignments.mapValues { (_, friendTags) ->
            friendTags - name
        }.filterValues { it.isNotEmpty() }
        return TagsData(data.tags - name, nextAssignments)
    }

    /** Sets [friendId]'s tags, keeping only names that exist. */
    fun setFriendTags(data: TagsData, friendId: String, tags: Set<String>): TagsData {
        val kept = tags.map { normalizeName(it) }.filter { it in data.tags }.toSet()
        val nextAssignments = if (kept.isEmpty()) {
            data.assignments - friendId
        } else {
            data.assignments + (friendId to kept)
        }
        return data.copy(assignments = nextAssignments)
    }

    fun tagsFor(data: TagsData, friendId: String): Set<String> =
        data.assignments[friendId] ?: emptySet()

    fun friendsWithTag(data: TagsData, name: String): Set<String> =
        data.assignments.filterValues { name in it }.keys
}

/**
 * Friend tags kept only on this device (§18.10), one JSON file per
 * account (`tags_<uid>.json`), following the same binding pattern
 * as [RemarksStore]/[DraftsStore]. Tags never leave the device.
 * Mutations update the in-memory state synchronously (so callers
 * get their Boolean result and the UI re-renders at once) and
 * persist on the IO scope under the mutex.
 */
class TagsStore(context: Context) {

    private val filesDir = context.applicationContext.filesDir
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var boundUid: String? = null

    @Volatile
    private var activeFile: File? = null

    private val _state = MutableStateFlow(TagsData())
    val state: StateFlow<TagsData> = _state.asStateFlow()

    val loaded = MutableStateFlow(false)

    fun bindAccount(uid: String?) {
        if (uid == boundUid && (uid == null || loaded.value)) return
        boundUid = uid
        loaded.value = false
        ioScope.launch {
            mutex.withLock {
                activeFile = uid?.let {
                    AccountScope.scopedFile(filesDir, "tags.json", "tags_$it.json")
                }
                _state.value = activeFile?.let { readFromDisk(it) } ?: TagsData()
                loaded.value = true
            }
        }
    }

    fun createTag(name: String): Boolean {
        val next = TagsLogic.create(_state.value, name) ?: return false
        apply(next)
        return true
    }

    fun renameTag(old: String, new: String): Boolean {
        val next = TagsLogic.rename(_state.value, old, new) ?: return false
        apply(next)
        return true
    }

    fun deleteTag(name: String) {
        apply(TagsLogic.delete(_state.value, name))
    }

    fun setFriendTags(friendId: String, tags: Set<String>) {
        apply(TagsLogic.setFriendTags(_state.value, friendId, tags))
    }

    fun tagsFor(friendId: String): Set<String> = TagsLogic.tagsFor(_state.value, friendId)

    fun friendsWithTag(name: String): Set<String> = TagsLogic.friendsWithTag(_state.value, name)

    private fun apply(next: TagsData) {
        if (next == _state.value) return
        _state.value = next
        ioScope.launch {
            mutex.withLock { persist(next) }
        }
    }

    private fun readFromDisk(file: File): TagsData {
        if (!file.exists()) return TagsData()
        return try {
            json.decodeFromString<TagsData>(file.readText())
        } catch (e: Exception) {
            TagsData()
        }
    }

    private fun persist(data: TagsData) {
        val target = activeFile ?: return
        try {
            target.writeText(json.encodeToString(TagsData.serializer(), data))
        } catch (e: Exception) {
            // A lost tag write is a lost convenience, not data loss.
        }
    }
}
