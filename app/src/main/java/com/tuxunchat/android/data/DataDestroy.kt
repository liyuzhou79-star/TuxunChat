package com.tuxunchat.android.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Export-and-destroy (design card §31.4): the user exports a scope
 * of one-to-one chats as a readable zip (CSV index + original media
 * files); the moment the export lands, a 7-day countdown starts,
 * and when it runs out — after one last confirmation and password
 * check — the exported snapshot is destroyed locally and, for the
 * rows and files that are mine, on the server too.
 *
 * Scope is one-to-one conversations only. Groups are not part of
 * this feature, and neither are temp rooms (§63 F2) — the page
 * copy says so for both.
 */

/** What an export covers: every one-to-one conversation, or one peer's. */
sealed interface DestroyScope {
    object All : DestroyScope
    data class Peer(val peerId: String) : DestroyScope
}

/**
 * One pending (or executed) destruction, persisted per account.
 * [messageIds] is the snapshot taken at export time: destruction
 * only ever touches these ids, never messages that arrived during
 * the countdown week.
 */
@Serializable
data class DestroyRecord(
    val scopeKey: String,
    val peerId: String? = null,
    val scopeLabel: String,
    val exportedAtMs: Long,
    val deadlineMs: Long,
    val messageIds: List<String>,
    val state: String = STATE_PENDING,
    val executedAtMs: Long = 0L,
    val localDeleted: Int = 0,
    val serverDeleted: Int = 0,
    val serverFailed: Int = 0,
    val filesDeleted: Int = 0
) {
    companion object {
        const val STATE_PENDING = "pending"
        const val STATE_EXECUTED = "executed"
    }

    val isPending: Boolean get() = state == STATE_PENDING
}

/** Pure decisions of the feature: scope, snapshot, due, CSV. Unit-tested. */
object DataDestroyLogic {

    const val SEVEN_DAYS_MS = 7L * 24 * 3600 * 1000

    fun scopeKey(scope: DestroyScope): String = when (scope) {
        DestroyScope.All -> "all"
        is DestroyScope.Peer -> "peer:" + scope.peerId
    }

    fun deadlineFor(exportedAtMs: Long): Long = exportedAtMs + SEVEN_DAYS_MS

    /**
     * The rows an export covers, oldest first. Every one-to-one row
     * belongs to exactly one peer (the self-chat's peer is myself);
     * group rows live in a different store and can never appear here.
     * Temp-room rows never appear either (§63 F2): this export is a
     * READABLE zip — decrypted text and original media files — and
     * room content is promised non-exportable (§59.17: the sender's
     * images are not even savable by default). The same filter keeps
     * room rows out of the destruction snapshot and the page counts,
     * which share this one selection.
     */
    fun selectMessages(
        messages: List<LocalMessage>,
        myId: String,
        scope: DestroyScope
    ): List<LocalMessage> = messages
        .filter { message ->
            message.tempId == null && when (scope) {
                DestroyScope.All -> true
                is DestroyScope.Peer -> message.peerId(myId) == scope.peerId
            }
        }
        .sortedWith(compareBy<LocalMessage> { it.createdMs }.thenBy { it.id })

    fun isDue(record: DestroyRecord, nowMs: Long): Boolean =
        record.isPending && nowMs >= record.deadlineMs

    /** Whole days left, rounding up; 0 once the deadline has passed. */
    fun remainingDays(record: DestroyRecord, nowMs: Long): Int {
        val left = record.deadlineMs - nowMs
        if (left <= 0) return 0
        val day = 24L * 3600 * 1000
        return ((left + day - 1) / day).toInt()
    }

    /**
     * Re-exporting the same scope replaces its record wholesale —
     * new snapshot, new deadline (the countdown restarts, as the
     * page copy promises). Records of other scopes are untouched,
     * and so is an executed record of a DIFFERENT scope.
     */
    fun upsert(
        records: List<DestroyRecord>,
        fresh: DestroyRecord
    ): List<DestroyRecord> =
        records.filterNot { it.scopeKey == fresh.scopeKey } + fresh

    /** One CSV field: quoted when it carries a separator, quote or newline. */
    fun csvEscape(field: String): String {
        val needsQuotes = field.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        if (!needsQuotes) return field
        return "\"" + field.replace("\"", "\"\"") + "\""
    }

    fun csvRow(fields: List<String>): String =
        fields.joinToString(",") { csvEscape(it) }

    /** Media file name inside the zip: sortable, collision-free via [seq]. */
    fun mediaFileName(createdMs: Long, seq: Int, extension: String): String {
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US)
            .format(java.util.Date(createdMs))
        return "$stamp-$seq.$extension"
    }

    /** Zip entry path segment for a peer: file-system safe, still recognisable. */
    fun peerSegment(label: String, peerId: String): String {
        val cleaned = label.map { ch ->
            if (ch.isLetterOrDigit() || ch == '-' || ch == '_') ch else '_'
        }.joinToString("").trim('_')
        return cleaned.ifEmpty { peerId.take(8) }
    }
}

@Serializable
private data class ScheduleData(
    val records: List<DestroyRecord> = emptyList()
)

/**
 * The countdown book: one JSON file per account (same scoping as
 * the chat store), so a pending destruction survives process death,
 * restarts and upgrades — and never leaks into another account's
 * view on the same phone.
 */
class DestroyScheduleStore(context: Context) {

    private val appContext = context.applicationContext
    private val filesDir = context.applicationContext.filesDir
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var boundUid: String? = null

    @Volatile
    private var activeFile: File? = null

    private var data = ScheduleData()

    val records = MutableStateFlow<List<DestroyRecord>>(emptyList())

    fun bindAccount(uid: String?) {
        if (uid == boundUid) return
        boundUid = uid
        ioScope.launch {
            mutex.withLock {
                activeFile = uid?.let {
                    AccountScope.scopedFile(
                        filesDir, "destroy_schedule.json", "destroy_schedule_$it.json"
                    )
                }
                data = activeFile?.let { readFromDisk(it) } ?: ScheduleData()
                records.value = data.records
            }
        }
    }

    suspend fun upsert(record: DestroyRecord) {
        mutex.withLock {
            data = data.copy(records = DataDestroyLogic.upsert(data.records, record))
            persist()
        }
    }

    suspend fun remove(scopeKey: String) {
        mutex.withLock {
            data = data.copy(records = data.records.filterNot { it.scopeKey == scopeKey })
            persist()
        }
    }

    /** Stamps the execution receipt onto the record (it stays readable afterwards). */
    suspend fun markExecuted(
        scopeKey: String,
        executedAtMs: Long,
        localDeleted: Int,
        serverDeleted: Int,
        serverFailed: Int,
        filesDeleted: Int
    ) {
        mutex.withLock {
            data = data.copy(
                records = data.records.map { record ->
                    if (record.scopeKey != scopeKey) {
                        record
                    } else {
                        record.copy(
                            state = DestroyRecord.STATE_EXECUTED,
                            executedAtMs = executedAtMs,
                            localDeleted = localDeleted,
                            serverDeleted = serverDeleted,
                            serverFailed = serverFailed,
                            filesDeleted = filesDeleted
                        )
                    }
                }
            )
            persist()
        }
    }

    private fun persist() {
        records.value = data.records
        val target = activeFile ?: return
        try {
            // §51 F1: temp file + rename like every other store —
            // a plain writeText used to be able to leave a torn
            // half-file behind for the next launch.
            com.tuxunchat.android.util.AtomicFiles.writeTextAtomic(
                target, json.encodeToString(data)
            )
        } catch (e: Exception) {
            // A failed write must never break the flow that caused
            // it; the in-memory state still drives this session.
        }
    }

    private fun readFromDisk(file: File): ScheduleData {
        if (!file.exists()) return ScheduleData()
        return try {
            json.decodeFromString<ScheduleData>(file.readText())
        } catch (e: Exception) {
            // §51 F1: keep the undecodable file as evidence and
            // announce the recovery, like every other store (audit
            // D15) — a pending destruction silently vanishing is
            // the worst recovery outcome in the app.
            if (com.tuxunchat.android.util.AtomicFiles.preserveCorrupt(file)) {
                com.tuxunchat.android.util.StoreRecovery.record(
                    appContext, com.tuxunchat.android.util.StoreRecovery.DESTROY
                )
            }
            ScheduleData()
        }
    }
}
