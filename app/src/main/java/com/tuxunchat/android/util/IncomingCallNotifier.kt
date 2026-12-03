package com.tuxunchat.android.util

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.tuxunchat.android.MainActivity

/**
 * The full-screen incoming-call notification (§119, FCM): when a
 * call push wakes a dead process, this is what rings — a high
 * priority call-category notification with a full-screen intent
 * into MainActivity, which rings the call through
 * CallController.ringFromPush. The notification names the caller
 * only, never any message content.
 *
 * Android 14+ asks the user to allow full-screen notifications
 * for the app (system settings); without the grant the call still
 * arrives as an ordinary high-priority banner. That is a system
 * rule, not an app failure — see design card §119.7.
 */
class IncomingCallNotifier(private val context: Context) {

    private val appContext = context.applicationContext

    fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = appContext.getSystemService(NotificationManager::class.java)
            if (manager.getNotificationChannel(CALL_CHANNEL_ID) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        CALL_CHANNEL_ID,
                        Str.get(com.tuxunchat.android.R.string.notif_call_channel_name),
                        NotificationManager.IMPORTANCE_HIGH
                    ).apply {
                        description =
                            Str.get(com.tuxunchat.android.R.string.notif_call_channel_desc)
                        setSound(
                            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build()
                        )
                        enableVibration(true)
                        vibrationPattern = longArrayOf(0, 1000, 1000, 1000)
                    }
                )
            }
        }
    }

    /** Rings the incoming call from [peerId] ([video] picks the label). */
    fun notifyIncomingCall(peerId: String, callerName: String?, video: Boolean) {
        if (!MessageNotifier(appContext).permissionGranted()) return
        ensureChannel()
        val intent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_CALL, peerId)
            putExtra(MainActivity.EXTRA_OPEN_CALL_VIDEO, video)
        }
        val pendingIntent = PendingIntent.getActivity(
            appContext,
            CALL_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(appContext, CALL_CHANNEL_ID)
            .setSmallIcon(appContext.applicationInfo.icon)
            .setContentTitle(
                callerName?.takeIf { it.isNotBlank() }
                    ?: Str.get(com.tuxunchat.android.R.string.notif_call_channel_name)
            )
            .setContentText(
                Str.get(
                    if (video) com.tuxunchat.android.R.string.call_push_video
                    else com.tuxunchat.android.R.string.call_push_voice
                )
            )
            .setContentIntent(pendingIntent)
            .setFullScreenIntent(pendingIntent, true)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setAutoCancel(true)
            .build()
        runCatching {
            NotificationManagerCompat.from(appContext)
                .notify(CALL_NOTIFICATION_ID, notification)
        }
    }

    /** Dismisses the call notification, if any (no-op otherwise). */
    fun cancel() {
        runCatching {
            NotificationManagerCompat.from(appContext).cancel(CALL_NOTIFICATION_ID)
        }
    }

    companion object {
        const val CALL_CHANNEL_ID = "calls"
        private const val CALL_NOTIFICATION_ID = 9001
        private const val CALL_REQUEST_CODE = 9001
    }
}
