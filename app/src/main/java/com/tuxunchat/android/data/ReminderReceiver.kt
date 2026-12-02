package com.tuxunchat.android.data

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.tuxunchat.android.MainActivity
import com.tuxunchat.android.R
import com.tuxunchat.android.util.InteractionNotifier

/**
 * Fires a message reminder (§59.10): posts on the interactions
 * channel with the sender's NAME only (never message content —
 * the standing notification rule), and tapping it opens the app
 * with a jump request for the original message. The reminder is
 * removed from its owner's store as it fires (§66 F2).
 */
class ReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val reminderId = intent.getStringExtra(EXTRA_ID) ?: return
        val peerId = intent.getStringExtra(EXTRA_PEER) ?: return
        val groupId = intent.getStringExtra(EXTRA_GROUP)
        val messageId = intent.getStringExtra(EXTRA_MESSAGE) ?: return
        val senderName = intent.getStringExtra(EXTRA_SENDER) ?: return
        val ownerId = intent.getStringExtra(EXTRA_OWNER)

        // §66 F2: consume the row from its OWNER's store —
        // binding to whoever happens to be signed in removed
        // nothing and left the fired row behind in the owner's
        // file. When a different account is verifiably the
        // active one, the notification must not fire under it
        // either (account binding already cancelled this
        // alarm; this is the last line of defence for one
        // caught mid-flight) — the row is still consumed, a
        // reminder is one-shot and its moment has passed. A
        // cold process started by the alarm itself has no
        // current account yet; alarms only ever exist for the
        // account that was active, so it posts as before.
        val currentUid = AccountScope.currentUid
        runCatching {
            val store = RemindersStore(context)
            store.bindAccount(ownerId ?: currentUid)
            store.remove(reminderId)
        }
        if (ownerId != null && currentUid != null && ownerId != currentUid) {
            return
        }

        val open = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (groupId != null) {
                putExtra(MainActivity.EXTRA_OPEN_GROUP, groupId)
            } else {
                putExtra(MainActivity.EXTRA_OPEN_PEER, peerId)
            }
            putExtra(MainActivity.EXTRA_JUMP_MESSAGE, messageId)
        }
        val pending = PendingIntent.getActivity(
            context,
            ReminderLogic.requestCode(reminderId),
            open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, InteractionNotifier.CHANNEL_ID)
            .setSmallIcon(context.applicationInfo.icon)
            .setContentTitle(context.getString(R.string.reminder_notif_title))
            .setContentText(
                context.getString(R.string.reminder_notif_body, senderName)
            )
            .setAutoCancel(true)
            .setContentIntent(pending)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        runCatching {
            NotificationManagerCompat.from(context)
                .notify(ReminderLogic.requestCode(reminderId), notification)
        }
    }

    companion object {
        const val EXTRA_ID = "reminder_id"
        const val EXTRA_PEER = "reminder_peer"
        const val EXTRA_GROUP = "reminder_group"
        const val EXTRA_MESSAGE = "reminder_message"
        const val EXTRA_SENDER = "reminder_sender"
        const val EXTRA_OWNER = "reminder_owner"

        fun intent(context: Context, reminder: MessageReminder): Intent =
            Intent(context, ReminderReceiver::class.java).apply {
                putExtra(EXTRA_ID, reminder.id)
                putExtra(EXTRA_PEER, reminder.peerId)
                reminder.groupId?.let { putExtra(EXTRA_GROUP, it) }
                putExtra(EXTRA_MESSAGE, reminder.messageId)
                putExtra(EXTRA_SENDER, reminder.senderName)
                reminder.ownerId?.let { putExtra(EXTRA_OWNER, it) }
            }
    }
}
