package com.tuxunchat.android.util

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.tuxunchat.android.MainActivity
import com.tuxunchat.android.R
import kotlinx.coroutines.flow.MutableStateFlow

/** "Open the moments page" from an interaction notification tap (§59.5). */
object OpenMomentsBus {
    val pending = MutableStateFlow(false)
}

/**
 * A friend-code deep link landed (§59.11 addendum): another app
 * (TuxunQR) fired VIEW on `tuxunchat://user/<identifier>`; the
 * identifier (username on old codes, TChatID on new ones) waits
 * here until the main UI can resolve it to a person.
 */
object OpenFriendCodeBus {
    val pending = MutableStateFlow<String?>(null)
}

/**
 * A TCPay receive-code deep link landed (§85.4): another app
 * fired VIEW on `tuxunchat://tcpay/<identifier>`; the identifier
 * waits here until the main UI can resolve it to a person and
 * land on the transfer-to-them page.
 */
object OpenTcpayCodeBus {
    val pending = MutableStateFlow<String?>(null)
}

/**
 * A fixed-amount TCPay receive-code deep link landed (§121.8):
 * `tuxunchat://tcpay/<identifier>:<amount>` — the identifier and
 * its locked amount wait here until the main UI resolves the
 * person and lands on the transfer page with the amount fixed.
 */
object OpenTcpayFixedCodeBus {
    val pending = MutableStateFlow<Pair<String, Long>?>(null)
}

/**
 * An appreciation-code deep link landed (§121.18):
 * `tuxunchat://appreciate/<userId>` — the user id waits here
 * until the main UI lands on the appreciation pay page.
 */
object OpenAppreciateCodeBus {
    val pending = MutableStateFlow<String?>(null)
}

/**
 * A group-invite deep link landed (§92.5): another app (TuxunQR
 * above all) fired VIEW on `tuxunchat://group/<token>`; the
 * token waits here until the main UI can land on the
 * application page for that group's link.
 */
object OpenGroupInviteBus {
    val pending = MutableStateFlow<String?>(null)
}

/**
 * An order-code deep link landed (§167.5): another app (TuxunDL
 * above all) fired VIEW on `tuxunchat://pay?code=<32-char code>`;
 * the code waits here until the main UI can land on the
 * order-confirm page. Same-phone reality: a merchant QR cannot
 * be scanned by the same phone's camera, so the merchant's
 * "pay in TuxunChat" button fires this link instead.
 */
object OpenOrderPayBus {
    val pending = MutableStateFlow<String?>(null)
}

/**
 * A TXBot pairing payload landed (§170.3): scanned in-app or
 * fired as a VIEW link on `tuxunchat://txbot/pair?…`. The
 * one-time code waits here, in memory only — never a route
 * argument, never logged, never persisted — until the main UI
 * lands on the pairing confirmation page.
 */
object OpenTxBotPairBus {
    val pending = MutableStateFlow<TxBotQrContent.Pair?>(null)
}

/** "Open the friend-requests page" from a notification tap (§59.5). */
object OpenRequestsBus {
    val pending = MutableStateFlow(false)
}

/** "Open my status" from a status-interaction notification tap (§59.5). */
object OpenStatusBus {
    val pending = MutableStateFlow(false)
}

/**
 * Video links shared INTO the app (§59.24): another app (YouTube
 * above all) fired ACTION_SEND with text; MainActivity parsed it
 * with VideoLinkLogic.extractBatch and the recognised links wait
 * here. MainScreen navigates to the video page when this is
 * non-empty; the page files them and reports back out loud.
 * §138.3 F1/F2: intake MERGES into this batch
 * (ShareIntakeLogic.mergeBatches — append + dedupe by (platform,
 * videoId)) instead of overwriting it, and there is no longer a
 * process-lifetime hash set of handled texts — that set silently
 * swallowed a genuine repeat share of the same link. Re-delivery
 * of one intent on recreation merges into an identical list
 * (StateFlow does not re-emit an equal value); the repository
 * itself is idempotent per (author, video) (§69 F11).
 */
object SharedVideoBus {
    val pending =
        MutableStateFlow<List<VideoLinkLogic.Parsed.Supported>>(emptyList())
}

/**
 * System notifications for social interactions (§59.5): friend
 * requests, moment likes/comments and status likes/comments.
 * They live on their OWN channel (IMPORTANCE_DEFAULT — social
 * news must not out-shout messages) and in their own id segment,
 * so they never replace or cancel a message notification. The
 * standing privacy rule holds: a notification names the actor
 * and the kind, NEVER any content (no comment text, no moment
 * text). Gating (master switch / permission / quiet hours /
 * freshness) is the caller's job, mirroring how ChatRepository
 * gates MessageNotifier through NotifyRules.
 */
class InteractionNotifier(private val context: Context) {

    private val appContext = context.applicationContext

    fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = appContext.getSystemService(NotificationManager::class.java)
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        Str.get(R.string.notif_interact_channel_name),
                        NotificationManager.IMPORTANCE_DEFAULT
                    ).apply {
                        description = Str.get(R.string.notif_interact_channel_desc)
                    }
                )
            }
        }
    }

    enum class Kind { FRIEND_REQUEST, MOMENT_LIKE, MOMENT_COMMENT, STATUS_LIKE, STATUS_COMMENT, SHARE_REQUEST }

    /** Stable notification id per (kind, actor): repeats refresh instead of stacking. */
    fun notificationId(kind: Kind, actorId: String): Int =
        ID_SEGMENT + ((kind.ordinal * 131 + actorId.hashCode()) and 0xFFFF)

    fun notify(kind: Kind, actorId: String, actorName: String?) {
        ensureChannel()
        val name = actorName?.takeIf { it.isNotBlank() }
            ?: Str.get(R.string.notif_friend_fallback)
        val text = when (kind) {
            Kind.FRIEND_REQUEST -> Str.get(R.string.notif_interact_friend_request, name)
            Kind.MOMENT_LIKE -> Str.get(R.string.notif_interact_moment_like, name)
            Kind.MOMENT_COMMENT -> Str.get(R.string.notif_interact_moment_comment, name)
            Kind.STATUS_LIKE -> Str.get(R.string.notif_interact_status_like, name)
            Kind.STATUS_COMMENT -> Str.get(R.string.notif_interact_status_comment, name)
            Kind.SHARE_REQUEST -> Str.get(R.string.notif_interact_share_request, name)
        }
        val intent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            when (kind) {
                Kind.FRIEND_REQUEST -> putExtra(EXTRA_OPEN_REQUESTS, true)
                Kind.MOMENT_LIKE, Kind.MOMENT_COMMENT ->
                    putExtra(MainActivity.EXTRA_OPEN_MOMENTS, true)
                Kind.STATUS_LIKE, Kind.STATUS_COMMENT ->
                    putExtra(EXTRA_OPEN_STATUS, true)
                // §79: a share request lives in its conversation.
                Kind.SHARE_REQUEST -> putExtra(MainActivity.EXTRA_OPEN_PEER, actorId)
            }
        }
        val pendingIntent = PendingIntent.getActivity(
            appContext,
            notificationId(kind, actorId),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(appContext.applicationInfo.icon)
            .setContentTitle(Str.get(R.string.app_name))
            .setContentText(text)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        runCatching {
            NotificationManagerCompat.from(appContext)
                .notify(notificationId(kind, actorId), notification)
        }
    }

    /**
     * Drops one posted interaction notification (§66 F3): once
     * the thing it announced has been seen where it lives — the
     * request handled, the interaction inbox opened, my own
     * status viewed — the shade copy is stale, exactly like a
     * message notification once its chat is opened (§53).
     */
    fun cancel(kind: Kind, actorId: String) {
        runCatching {
            NotificationManagerCompat.from(appContext)
                .cancel(notificationId(kind, actorId))
        }
    }

    companion object {
        const val CHANNEL_ID = "interactions"
        const val ID_SEGMENT = 0x1A00000
        const val EXTRA_OPEN_REQUESTS = "open_requests"
        const val EXTRA_OPEN_STATUS = "open_my_status"
    }
}
