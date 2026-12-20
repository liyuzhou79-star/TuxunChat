package com.tuxunchat.android.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.tuxunchat.android.MainActivity
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.util.AppLog
import com.tuxunchat.android.util.CallForegroundLogic
import com.tuxunchat.android.util.CrashGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * The foreground service behind live calls (§139.3 F1). A thin
 * shell, like [MusicPlaybackService]: it owns nothing but the
 * foreground state and the ongoing-call notification. Call state
 * lives on the Application-owned [CallController]; this service
 * subscribes to it and rebuilds the notification on every
 * change.
 *
 * Before this version a call lived only inside the app process:
 * Android 12+ takes the microphone (and the camera) away the
 * moment a call goes to the background, and the process itself
 * can be killed outright, dropping the call. The service keeps
 * the call alive while the app is not in the foreground, and
 * gives the notification shade a way back into the call and a
 * hang-up button.
 *
 * The service only exists while a real call is live. It never
 * runs for a screen-share-only session (§79) — that carries no
 * audio or camera track and its own mediaProjection service
 * already holds the process. [TuxunChatApp] starts it when the
 * call state leaves Idle and stops it when the call ends; a
 * killed process does not resurrect a call.
 */
class CallForegroundService : Service() {

    companion object {
        const val ACTION_END = "com.tuxunchat.android.call.END"
        const val CHANNEL_ID = "call_ongoing"
        const val NOTIFICATION_ID = 0x63616c6c
    }

    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main + CrashGuard.backgroundHandler
    )
    private var collectJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_END) {
            // hangup() covers all three live states: Outgoing
            // sends cancel, InCall sends hangup, Incoming rejects.
            callController()?.hangup()
            stopSelf()
            return START_NOT_STICKY
        }
        // Start foreground FIRST with a plain notification (§87.5:
        // the platform only gives a few seconds after
        // startForegroundService); the state subscription then
        // refines it.
        ensureChannel()
        val state = callController()?.state?.value ?: CallState.Idle
        // §175.7: a foreground-type/permission refusal must not
        // crash the process mid-call; log and stop the shell —
        // the call itself continues without the service.
        val foregrounded = runCatching {
            startForeground(NOTIFICATION_ID, buildNotification(state))
        }.onFailure { AppLog.record("call-fgs", it) }.isSuccess
        if (!foregrounded) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (collectJob == null) {
            collectJob = scope.launch {
                callController()?.state?.collect { current ->
                    refreshNotification(current)
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        collectJob?.cancel()
        collectJob = null
        scope.cancel()
        super.onDestroy()
    }

    private fun callController() =
        (application as? TuxunChatApp)?.callController

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            manager.getNotificationChannel(CHANNEL_ID) == null
        ) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.call_ongoing_channel),
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
    }

    private fun refreshNotification(state: CallState) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(state))
    }

    private fun buildNotification(state: CallState): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val end = PendingIntent.getService(
            this, 1,
            Intent(this, CallForegroundService::class.java).setAction(ACTION_END),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(applicationInfo.icon)
            // §140.1 F2: the title follows the call state — a
            // ringing call no longer reads as already in progress.
            .setContentTitle(getString(CallForegroundLogic.notificationTitleRes(state)))
            .setContentText(getString(R.string.call_ongoing_body))
            .setContentIntent(openApp)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(
                NotificationCompat.Action(0, getString(R.string.call_hangup), end)
            )
            .build()
    }
}
