package com.tuxunchat.android.data

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.tuxunchat.android.MainActivity
import com.tuxunchat.android.R
import com.tuxunchat.android.util.InteractionNotifier
import java.time.Instant
import java.time.ZoneId

/**
 * The daily check-in reminder (§121.14): one AlarmManager alarm
 * at 20:00 local time, re-armed by its own receiver every time it
 * fires. No exact-alarm permission is requested — "about 20:00"
 * is the honest contract, same as the message reminders (§59.10).
 *
 * The alarm is one-shot and account-bound: the check-in card arms
 * it while its toggle is on, the toggle-off path cancels it, and
 * [com.tuxunchat.android.TuxunChatApp.bindAccount] cancels it on
 * an account switch or sign-out. A reboot wipes it; the next
 * wallet open re-arms it when the toggle is on.
 */
object TcpayCheckinReminder {

    /** Stable AlarmManager request code for the single daily alarm. */
    const val REQUEST_CODE = 0xC11

    /** The next 20:00 local time after [nowMs] (tomorrow when past it). Pure, unit-tested. */
    fun nextFireMs(nowMs: Long = System.currentTimeMillis()): Long {
        val zone = ZoneId.systemDefault()
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
            .atTime(20, 0).atZone(zone).toInstant().toEpochMilli()
        return if (today > nowMs) today else today + 24L * 60 * 60 * 1000
    }

    private fun pendingIntent(context: Context): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            Intent(context, TcpayCheckinReminderReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    fun schedule(context: Context) {
        val alarm = context.getSystemService(AlarmManager::class.java) ?: return
        runCatching {
            alarm.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                nextFireMs(),
                pendingIntent(context)
            )
        }.onFailure {
            // §173.3: the reminder is a promise; a refused alarm
            // must leave a trace.
            com.tuxunchat.android.util.AppLog.record("tcpay-checkin", it)
        }
    }

    fun cancel(context: Context) {
        val alarm = context.getSystemService(AlarmManager::class.java) ?: return
        runCatching { alarm.cancel(pendingIntent(context)) }
    }
}

/**
 * Fires the check-in reminder (§121.14): re-arms tomorrow's
 * alarm first (so the daily cadence survives a failed post),
 * then posts on the interactions channel with no message content
 * — the standing notification rule. Tapping opens the app; the
 * notification never says whether today is already claimed (the
 * alarm does not check the server — the card does).
 */
class TcpayCheckinReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        TcpayCheckinReminder.schedule(context)
        val open = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            TcpayCheckinReminder.REQUEST_CODE,
            open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, InteractionNotifier.CHANNEL_ID)
            .setSmallIcon(context.applicationInfo.icon)
            .setContentTitle(context.getString(R.string.tcpay_checkin_reminder_title))
            .setContentText(context.getString(R.string.tcpay_checkin_reminder_body))
            .setAutoCancel(true)
            .setContentIntent(pending)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        runCatching {
            NotificationManagerCompat.from(context)
                .notify(TcpayCheckinReminder.REQUEST_CODE, notification)
        }
    }
}
