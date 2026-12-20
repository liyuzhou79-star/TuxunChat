package com.tuxunchat.android.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import androidx.core.app.NotificationCompat
import com.tuxunchat.android.MainActivity
import com.tuxunchat.android.R
import com.tuxunchat.android.util.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The foreground service behind screen sharing (§59.12). Its
 * jobs, in order:
 *
 *  1. Exist: Android requires a media-projection foreground
 *     service before the system hands out a capture session;
 *     [onReady] fires once the service is foregrounded so the
 *     call controller can create its capturer without racing
 *     the platform check.
 *  2. Carry the persistent notification with a stop action —
 *     the always-available way to end a share.
 *  3. Show a floating stop pill while sharing, when the user
 *     has granted the overlay permission (the notification is
 *     the fallback and the copy says so).
 *  4. Auto-pause when a payment app comes to the foreground —
 *     polled through UsageStats, which only answers when the
 *     user granted usage access; without it this layer simply
 *     stays off (the platform still blacks out FLAG_SECURE
 *     windows in the capture by itself).
 *
 * Ported from TuxunAssist's safety RULES, not its code: view-only
 * (no input channel exists anywhere in the call stack), stoppable
 * at any time, and the share never survives the call.
 *
 * Module boundary (§82.4): this service is the home of two of
 * the in-house share stack's four parts — the persistent
 * notification (job 2/3 above) and the payment-app watch
 * (job 4). Capture and encoding parameters live on the other
 * side of the onReady door, in CallController's share section
 * and data/share/ShareCaptureSpec.
 */
class ScreenShareService : Service() {

    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            com.tuxunchat.android.util.CrashGuard.backgroundHandler
    )
    private var pauseJob: Job? = null
    private var overlayView: Button? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            onStopRequested?.invoke()
            stopSelf()
            return START_NOT_STICKY
        }
        // §175.7: if foregrounding is refused, capture must not
        // start and the share must end honestly, not crash.
        val foregrounded = runCatching { startForegroundWithNotification() }
            .onFailure { AppLog.record("share-fgs", it) }.isSuccess
        if (!foregrounded) {
            onStopRequested?.invoke()
            stopSelf()
            return START_NOT_STICKY
        }
        showOverlayStop()
        startPaymentWatch()
        // The capturer may only be created once the service is
        // foregrounded; hand control back to the controller.
        onReady?.invoke()
        // §71 F6: NOT_STICKY — this service's life is bound to one
        // share. If the system kills it, the projection session is
        // dead anyway; a STICKY resurrection would only revive the
        // notification, the overlay pill and the payment watch as
        // zombies over a share that no longer exists.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        pauseJob?.cancel()
        pauseJob = null
        hideOverlayStop()
        super.onDestroy()
    }

    private fun startForegroundWithNotification() {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            manager.getNotificationChannel(CHANNEL_ID) == null
        ) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.share_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, ScreenShareService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(applicationInfo.icon)
            .setContentTitle(getString(R.string.share_notif_title))
            .setContentText(getString(R.string.share_notif_body))
            .setContentIntent(openApp)
            .addAction(0, getString(R.string.share_stop), stop)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    // ---- floating stop pill (overlay permission permitting) ----

    private fun showOverlayStop() {
        if (!Settings.canDrawOverlays(this)) return
        mainHandler.post {
            hideOverlayStop()
            val button = Button(this).apply {
                text = getString(R.string.share_stop)
                setOnClickListener {
                    onStopRequested?.invoke()
                    stopSelf()
                }
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                } else {
                    @Suppress("DEPRECATION")
                    WindowManager.LayoutParams.TYPE_PHONE
                },
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = 96
            }
            runCatching {
                (getSystemService(WINDOW_SERVICE) as WindowManager)
                    .addView(button, params)
                overlayView = button
            }
        }
    }

    private fun hideOverlayStop() {
        val view = overlayView ?: return
        overlayView = null
        mainHandler.post {
            runCatching {
                (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(view)
            }
        }
    }

    // ---- payment-app auto-pause (usage access permitting) ----

    private fun startPaymentWatch() {
        pauseJob?.cancel()
        pauseJob = scope.launch {
            var paused = false
            while (true) {
                delay(1000)
                val foreground = foregroundPackage()
                val isPayment =
                    com.tuxunchat.android.util.PaymentForegroundLogic
                        .isPaymentApp(foreground)
                if (isPayment && !paused) {
                    paused = true
                    onPaymentForeground?.invoke(true)
                } else if (!isPayment && paused) {
                    paused = false
                    onPaymentForeground?.invoke(false)
                }
            }
        }
    }

    /** Most recent foreground package, or null without usage access. */
    private fun foregroundPackage(): String? {
        val manager = getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return null
        val now = System.currentTimeMillis()
        val stats = runCatching {
            manager.queryUsageStats(UsageStatsManager.INTERVAL_BEST, now - 15_000, now)
        }.getOrNull() ?: return null
        if (stats.isEmpty()) return null // no usage access: layer stays off
        return stats.maxByOrNull { it.lastTimeUsed }?.packageName
    }

    companion object {
        const val CHANNEL_ID = "screen_share"
        const val NOTIFICATION_ID = 0x5EED
        const val ACTION_STOP = "com.tuxunchat.android.STOP_SCREEN_SHARE"

        /** Set by the call controller before starting the service. */
        @Volatile
        var onReady: (() -> Unit)? = null

        /** The notification / overlay stop path leads here. */
        @Volatile
        var onStopRequested: (() -> Unit)? = null

        /** (true = a payment app is in front, pause; false = resume). */
        @Volatile
        var onPaymentForeground: ((Boolean) -> Unit)? = null

        // The payment/banking foreground table lives in
        // util/PaymentForegroundLogic (§65 F3): exact names plus
        // the banks' namespaces, unit-tested. It used to be a
        // four-entry set here, which silently missed every
        // banking app the design card promised to cover.

        fun start(context: Context) {
            val intent = Intent(context, ScreenShareService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, ScreenShareService::class.java)) }
        }
    }
}
