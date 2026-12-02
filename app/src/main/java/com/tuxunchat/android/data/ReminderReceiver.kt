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
 * removed from the store as it fires.
 */
class ReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val reminderId = intent.getStringExtra(EXTRA_ID) ?: return
        val peerId = intent.getStringExtra(EXTRA_PEER) ?: return
        val groupId = intent.getStringExtra(EXTRA_GROUP)
        val messageId = intent.getStringExtra(EXTRA_MESSAGE) ?: return
        val senderName = intent.getStringExtra(EXTRA_SENDER) ?: return

        runCatching {
            val store = RemindersStore(context)
            store.bindAccount(AccountScope.currentUid)
            store.remove(reminderId)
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

        fun intent(context: Context, reminder: MessageReminder): Intent =
            Intent(context, ReminderReceiver::class.java).apply {
                putExtra(EXTRA_ID, reminder.id)
                putExtra(EXTRA_PEER, reminder.peerId)
                reminder.groupId?.let { putExtra(EXTRA_GROUP, it) }
                putExtra(EXTRA_MESSAGE, reminder.messageId)
                putExtra(EXTRA_SENDER, reminder.senderName)
            }
    }
}
