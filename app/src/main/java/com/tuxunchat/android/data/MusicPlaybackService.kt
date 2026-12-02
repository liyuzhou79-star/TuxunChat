package com.tuxunchat.android.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.tuxunchat.android.MainActivity
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.util.CrashGuard
import com.tuxunchat.android.util.MusicPlaybackState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * The foreground service behind homepage music (§87.5). A thin
 * shell: it owns nothing but the foreground state and the media
 * notification. Playback state lives on the Application-owned
 * [com.tuxunchat.android.util.MusicPlayer]; this service
 * subscribes to it and rebuilds the notification on every change.
 *
 * The service only exists while a song is loaded (playing or
 * paused); the player stops it when playback ends, errors out,
 * is closed, or sits paused for ten minutes. It never survives
 * the song — a killed process does not resurrect playback.
 */
class MusicPlaybackService : Service() {

    companion object {
        const val ACTION_SYNC = "com.tuxunchat.android.music.SYNC"
        const val ACTION_TOGGLE = "com.tuxunchat.android.music.TOGGLE"
        const val ACTION_CLOSE = "com.tuxunchat.android.music.CLOSE"
        const val CHANNEL_ID = "music_playback"
        const val NOTIFICATION_ID = 0x6d7573
    }

    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main + CrashGuard.backgroundHandler
    )
    private var collectJob: Job? = null
    private var largeIconCoverPath: String? = null
    private var largeIconBytes: ByteArray? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE -> {
                player()?.let { music ->
                    val state = music.state.value
                    val song = state.song
                    if (song != null && !state.loading) {
                        if (state.playing) music.pause() else music.resume()
                    }
                }
                return START_NOT_STICKY
            }
            ACTION_CLOSE -> {
                player()?.stop()
                stopSelf()
                return START_NOT_STICKY
            }
        }
        // Start foreground FIRST with a plain notification (§87.5:
        // the platform only gives a few seconds after
        // startForegroundService); the state subscription then
        // refines it, cover art included.
        ensureChannel()
        startForeground(NOTIFICATION_ID, buildNotification(player()?.state?.value))
        if (collectJob == null) {
            collectJob = scope.launch {
                player()?.state?.collect { state ->
                    refreshNotification(state)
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

    private fun player() =
        (application as? TuxunChatApp)?.musicPlayer

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            manager.getNotificationChannel(CHANNEL_ID) == null
        ) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.music_notif_channel),
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
    }

    private suspend fun refreshNotification(state: MusicPlaybackState) {
        val manager = getSystemService(NotificationManager::class.java)
        // Cover art, best-effort and cached per path: the state
        // ticks every 250 ms while playing, and re-downloading the
        // cover on every tick would be pure waste.
        val coverPath = state.song?.coverPath
        var largeIcon: android.graphics.Bitmap? = null
        if (coverPath != null) {
            if (largeIconCoverPath != coverPath) {
                largeIconCoverPath = coverPath
                largeIconBytes = runCatching {
                    val app = application as? TuxunChatApp
                    app?.music?.downloadCoverBytes(coverPath)
                }.getOrNull()
            }
            largeIcon = largeIconBytes?.let { bytes ->
                runCatching {
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                }.getOrNull()
            }
        } else {
            largeIconCoverPath = null
            largeIconBytes = null
        }
        manager.notify(NOTIFICATION_ID, buildNotification(state, largeIcon))
    }

    private fun buildNotification(
        state: MusicPlaybackState?,
        largeIcon: android.graphics.Bitmap? = null
    ): Notification {
        val song = state?.song
        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                song?.let { putExtra(MainActivity.EXTRA_OPEN_MUSIC_OWNER, it.ownerId) }
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val toggle = PendingIntent.getService(
            this, 1,
            Intent(this, MusicPlaybackService::class.java).setAction(ACTION_TOGGLE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val close = PendingIntent.getService(
            this, 2,
            Intent(this, MusicPlaybackService::class.java).setAction(ACTION_CLOSE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(applicationInfo.icon)
            .setContentTitle(song?.title ?: getString(R.string.music_player_title))
            .setContentText(song?.ownerName ?: "")
            .setContentIntent(openApp)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(
                if (state?.playing == true) {
                    NotificationCompat.Action(
                        0, getString(R.string.music_notif_pause), toggle
                    )
                } else {
                    NotificationCompat.Action(
                        0, getString(R.string.music_notif_play), toggle
                    )
                }
            )
            .addAction(
                NotificationCompat.Action(0, getString(R.string.music_notif_close), close)
            )
        if (largeIcon != null) {
            builder.setLargeIcon(largeIcon)
        }
        return builder.build()
    }
}
