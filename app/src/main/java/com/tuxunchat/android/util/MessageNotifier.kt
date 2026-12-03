package com.tuxunchat.android.util

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.tuxunchat.android.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Carries "open this conversation" from a notification tap (or any
 * external intent) into the Compose navigation once it is ready.
 */
object OpenPeerBus {
    val pending = MutableStateFlow<String?>(null)
}

/** Same as [OpenPeerBus], for group notifications (design card §11.5). */
object OpenGroupBus {
    val pending = MutableStateFlow<String?>(null)
}

/**
 * Carries "ring this caller" from a call push into the Compose
 * main gate (§119, FCM). The offer SDP itself still arrives over
 * Realtime — the push only wakes the process and starts the ring.
 * A pending call older than [MAX_AGE_MS] is stale (the caller
 * gave up after the 60s ring timeout) and is dropped, never rung.
 */
object OpenCallBus {
    /** A push-woken call is only ringable for 90s (60s ring + slack). */
    const val MAX_AGE_MS = 90_000L

    data class Call(
        val peerId: String,
        val video: Boolean,
        val receivedAtMs: Long = System.currentTimeMillis()
    ) {
        fun isFresh(nowMs: Long = System.currentTimeMillis()): Boolean =
            nowMs - receivedAtMs < MAX_AGE_MS
    }

    val pending = MutableStateFlow<Call?>(null)
}

/**
 * Local notifications for incoming messages. Privacy rule: the
 * notification only ever names the sender — message content is
 * end-to-end encrypted and never appears here (see NotifyRules).
 *
 * Delivery only works while the app process is alive (the Realtime
 * socket is what hears about new messages); the settings page says
 * so in plain words.
 */
class MessageNotifier(private val context: Context) {

    private val appContext = context.applicationContext

    fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = appContext.getSystemService(NotificationManager::class.java)
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        Str.get(com.tuxunchat.android.R.string.notif_channel_name),
                        NotificationManager.IMPORTANCE_HIGH
                    ).apply {
                        description =
                            Str.get(com.tuxunchat.android.R.string.notif_channel_desc)
                    }
                )
            }
        }
    }

    fun permissionGranted(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            appContext, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    /** Posts (or refreshes) the notification for one conversation. */
    fun notifyIncoming(peerId: String, senderShownName: String?) {
        if (!permissionGranted()) return
        ensureChannel()
        val intent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_PEER, peerId)
        }
        val pendingIntent = PendingIntent.getActivity(
            appContext,
            peerId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(appContext.applicationInfo.icon)
            .setContentTitle(NotifyRules.titleFor(senderShownName))
            .setContentText(NotifyRules.bodyText())
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        runCatching {
            NotificationManagerCompat.from(appContext)
                .notify(peerId.hashCode(), notification)
        }
    }

    private fun ensureStrongChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = appContext.getSystemService(NotificationManager::class.java)
            if (manager.getNotificationChannel(STRONG_CHANNEL_ID) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        STRONG_CHANNEL_ID,
                        Str.get(com.tuxunchat.android.R.string.notif_strong_channel_name),
                        NotificationManager.IMPORTANCE_HIGH
                    ).apply {
                        description =
                            Str.get(com.tuxunchat.android.R.string.notif_strong_channel_desc)
                        enableVibration(true)
                        vibrationPattern = STRONG_VIBRATION
                        setSound(
                            android.media.RingtoneManager.getDefaultUri(
                                android.media.RingtoneManager.TYPE_NOTIFICATION
                            ),
                            android.media.AudioAttributes.Builder()
                                .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                                .setContentType(
                                    android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION
                                )
                                .build()
                        )
                        // §76.1: the channel ASKS to bypass Do Not
                        // Disturb; Android only honours the ask when
                        // the user has granted this app notification
                        // policy access in system settings. Without
                        // the grant the channel is simply the loudest
                        // ordinary channel — the settings page says
                        // exactly this, in plain words.
                        setBypassDnd(true)
                    }
                )
            }
        }
    }

    /**
     * The strong-reminder twin of [notifyIncoming] (§76.1): same
     * privacy rule (sender name only, never content), same
     * notification id so the two replace rather than stack, but
     * posted on the loud channel with the long vibration pattern.
     */
    fun notifyStrongIncoming(peerId: String, senderShownName: String?) {
        if (!permissionGranted()) return
        ensureStrongChannel()
        val intent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_PEER, peerId)
        }
        val pendingIntent = PendingIntent.getActivity(
            appContext,
            peerId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(appContext, STRONG_CHANNEL_ID)
            .setSmallIcon(appContext.applicationInfo.icon)
            .setContentTitle(NotifyRules.titleFor(senderShownName))
            .setContentText(NotifyRules.bodyText())
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVibrate(STRONG_VIBRATION)
            .build()
        runCatching {
            NotificationManagerCompat.from(appContext)
                .notify(peerId.hashCode(), notification)
        }
    }

    /** Clears a conversation's notification once it is on screen. */
    fun cancelFor(peerId: String) {
        runCatching {
            NotificationManagerCompat.from(appContext).cancel(peerId.hashCode())
        }
    }

    /**
     * Posts (or refreshes) the notification for one group. Text rules
     * are §11.5: title is the group name, body names the sender —
     * never any message content.
     */
    fun notifyGroupIncoming(groupId: String, groupName: String?, senderShownName: String?) {
        if (!permissionGranted()) return
        ensureChannel()
        val intent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_GROUP, groupId)
        }
        val pendingIntent = PendingIntent.getActivity(
            appContext,
            groupNotificationId(groupId),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(appContext.applicationInfo.icon)
            .setContentTitle(NotifyRules.groupTitleFor(groupName))
            .setContentText(NotifyRules.groupBodyFor(senderShownName))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        runCatching {
            NotificationManagerCompat.from(appContext)
                .notify(groupNotificationId(groupId), notification)
        }
    }

    /** Clears a group's notification once the group page is on screen. */
    fun cancelForGroup(groupId: String) {
        runCatching {
            NotificationManagerCompat.from(appContext).cancel(groupNotificationId(groupId))
        }
    }

    /**
     * Drops every notification this app has posted (§53 F3).
     * The full clear is deliberate (§66 F4): message,
     * interaction and fired-reminder notifications all belong
     * to the outgoing account — none of them carries an account
     * identity, and after an account switch their taps would
     * land in the wrong account's pages. The screen-share
     * foreground notification is not caught by this: an account
     * switch ends the call (and its service) first. Despite the
     * historical name, this is "the outgoing account's
     * notifications", not "message notifications only" — do not
     * narrow it to the message id space.
     */
    fun cancelAllMessages() {
        runCatching {
            NotificationManagerCompat.from(appContext).cancelAll()
        }
    }

    /** Group ids live in their own notification-id space so they never collide with peer ids. */
    private fun groupNotificationId(groupId: String): Int = ("group:" + groupId).hashCode()

    companion object {
        const val CHANNEL_ID = "messages"
        const val STRONG_CHANNEL_ID = "strong_reminders"

        /** §76.1: the strong reminder's vibration — three long pulses. */
        val STRONG_VIBRATION = longArrayOf(0, 800, 200, 800, 200, 800)
    }
}
