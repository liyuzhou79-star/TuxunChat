package com.tuxunchat.android.data

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Message reminders (§59.10): "remind me to look at this message
 * later". Pure local data — a reminder never leaves the device.
 * Stored per account like every other store (audit A1 pattern).
 */

@Serializable
data class MessageReminder(
    /** Stable id; also the AlarmManager request code seed. */
    val id: String,
    /** The conversation partner (one-to-one) — group reminders carry the group id in [groupId]. */
    val peerId: String,
    val groupId: String? = null,
    val messageId: String,
    /** Display snapshot for the notification: sender name only, never message content. */
    val senderName: String,
    val fireAtMs: Long,
    val createdMs: Long,
    /**
     * The account that set this reminder (§66 F2): its alarm is
     * cancelled when that account signs out or is switched away
     * from, and the receiver consumes the row from this
     * account's store. Null in rows written before v2.3.9.
     */
    val ownerId: String? = null
)

object ReminderLogic {

    /** Preset offsets offered by the picker (§59.10, WeChat-shaped). */
    const val ONE_HOUR_MS = 60 * 60 * 1000L

    /** "Tomorrow" = same wall-clock time next day. */
    fun tomorrowMs(nowMs: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): Long {
        val zoned = java.time.Instant.ofEpochMilli(nowMs).atZone(zone)
        return zoned.plusDays(1).toInstant().toEpochMilli()
    }

    /** The AlarmManager request code for a reminder id (stable per reminder). */
    fun requestCode(id: String): Int = (id.hashCode() and 0x3FFFFFFF) + 0x1B00

    /** Reminders due to fire at or before [nowMs]. */
    fun due(reminders: List<MessageReminder>, nowMs: Long): List<MessageReminder> =
        reminders.filter { it.fireAtMs <= nowMs }

    fun upsert(list: List<MessageReminder>, reminder: MessageReminder): List<MessageReminder> =
        (list.filterNot { it.id == reminder.id } + reminder).sortedBy { it.fireAtMs }

    fun remove(list: List<MessageReminder>, id: String): List<MessageReminder> =
        list.filterNot { it.id == id }
}

@Serializable
private data class ReminderData(
    val reminders: List<MessageReminder> = emptyList()
)

/** Per-account JSON store for message reminders. */
class RemindersStore(context: Context) {

    private val appContext = context.applicationContext
    private val filesDir = context.applicationContext.filesDir
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var boundUid: String? = null

    private var activeFile: File? = null
    private var data = ReminderData()

    @Synchronized
    fun bindAccount(uid: String?) {
        if (uid == boundUid) return
        boundUid = uid
        activeFile = uid?.let {
            AccountScope.scopedFile(filesDir, "reminders.json", "reminders_$it.json")
        }
        data = activeFile?.let { readFromDisk(it) } ?: ReminderData()
    }

    private fun readFromDisk(file: File): ReminderData {
        if (!file.exists()) return ReminderData()
        return try {
            json.decodeFromString<ReminderData>(file.readText())
        } catch (e: Exception) {
            // §63 F1: keep the undecodable file as evidence and
            // announce the recovery, like every other store (audit
            // D15) — reminders used to vanish silently here.
            if (com.tuxunchat.android.util.AtomicFiles.preserveCorrupt(file)) {
                com.tuxunchat.android.util.StoreRecovery.record(
                    appContext, com.tuxunchat.android.util.StoreRecovery.REMINDERS
                )
            }
            ReminderData()
        }
    }

    @Synchronized
    fun all(): List<MessageReminder> = data.reminders

    @Synchronized
    fun add(reminder: MessageReminder) {
        data = data.copy(reminders = ReminderLogic.upsert(data.reminders, reminder))
        persist()
    }

    @Synchronized
    fun remove(id: String) {
        data = data.copy(reminders = ReminderLogic.remove(data.reminders, id))
        persist()
    }

    private fun persist() {
        val file = activeFile ?: return
        // §63 F1: temp file + rename like every other store — a
        // plain writeText could leave a torn half-file behind for
        // the next launch to "decode" into an empty store.
        runCatching {
            com.tuxunchat.android.util.AtomicFiles.writeTextAtomic(
                file, json.encodeToString(data)
            )
        }
    }
}

/** AlarmManager glue for [MessageReminder]s (§59.10). */
object ReminderScheduler {

    private fun pendingIntent(
        context: Context,
        reminder: MessageReminder
    ): android.app.PendingIntent =
        android.app.PendingIntent.getBroadcast(
            context,
            ReminderLogic.requestCode(reminder.id),
            ReminderReceiver.intent(context, reminder),
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                android.app.PendingIntent.FLAG_IMMUTABLE
        )

    fun schedule(context: Context, reminder: MessageReminder) {
        val alarm = context.getSystemService(android.app.AlarmManager::class.java)
            ?: return
        // No exact-alarm permission is requested: "about then" is
        // the honest contract, and the picker copy says so.
        runCatching {
            alarm.setAndAllowWhileIdle(
                android.app.AlarmManager.RTC_WAKEUP, reminder.fireAtMs,
                pendingIntent(context, reminder)
            )
        }
    }

    /** Drops one reminder's alarm (§66 F2). */
    fun cancel(context: Context, reminder: MessageReminder) {
        val alarm = context.getSystemService(android.app.AlarmManager::class.java)
            ?: return
        runCatching { alarm.cancel(pendingIntent(context, reminder)) }
    }

    /** Drops every alarm in [reminders] (§66 F2). */
    fun cancelAll(context: Context, reminders: List<MessageReminder>) {
        reminders.forEach { cancel(context, it) }
    }

    /**
     * (Re)registers every alarm in [reminders] (§66 F2): the
     * system wipes all alarms on reboot and on force-stop, and
     * nothing else ever re-creates them — account binding arms
     * the incoming account's set, which is also what brings
     * reminders back after a reboot once the app is opened.
     * Overdue entries are armed too: a past-due alarm fires at
     * once, delivering the missed reminder late (and consuming
     * it) instead of never.
     */
    fun rescheduleAll(context: Context, reminders: List<MessageReminder>) {
        reminders.forEach { schedule(context, it) }
    }
}
