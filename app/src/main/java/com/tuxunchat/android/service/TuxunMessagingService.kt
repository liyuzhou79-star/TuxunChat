package com.tuxunchat.android.service

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.util.FcmNotifyLogic
import com.tuxunchat.android.util.FcmPayloadLogic
import com.tuxunchat.android.util.IncomingCallNotifier
import com.tuxunchat.android.util.LauncherBadge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Receives FCM data messages (§119): the process may be dead when
 * these arrive — the service runs without any activity, and the
 * Application's onCreate has already wired the repositories by
 * the time this runs. Only data messages are handled; a
 * notification payload is ignored by design (message content must
 * not travel in a notification — the notification only ever names
 * the sender). Unknown or malformed payloads are dropped silently
 * by [FcmPayloadLogic]; the service never guesses.
 *
 * What this does NOT do: the server side that SENDS pushes
 * (service-account key + sending logic) does not exist yet — the
 * token upload below silently fails until the stationmaster runs
 * schema-v26 and the sender is built. See design card §119.7.
 */
class TuxunMessagingService : FirebaseMessagingService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNewToken(token: String) {
        val app = application as? TuxunChatApp ?: return
        serviceScope.launch {
            runCatching { app.push.uploadToken(token) }
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val app = application as? TuxunChatApp ?: return
        val routed = FcmPayloadLogic.route(message.data)
        when (routed.route) {
            FcmPayloadLogic.Route.MESSAGE_PEER -> {
                routed.peerId?.let { peerId ->
                    serviceScope.launch {
                        val (muted, strong) = app.chat.notifyGatesFor(peerId)
                        if (messageGatePassed(app, muted, strong)) {
                            app.notifier.notifyIncoming(peerId, routed.senderName)
                        }
                    }
                }
                refreshBadge(routed.unreadTotal)
            }
            FcmPayloadLogic.Route.MESSAGE_GROUP -> {
                routed.groupId?.let { groupId ->
                    serviceScope.launch {
                        val (muted, strong) = app.groups.notifyGatesFor(groupId)
                        if (messageGatePassed(app, muted, strong)) {
                            app.notifier.notifyGroupIncoming(
                                groupId, routed.groupName, routed.senderName
                            )
                        }
                    }
                }
                refreshBadge(routed.unreadTotal)
            }
            FcmPayloadLogic.Route.CALL -> {
                routed.peerId?.let { peerId ->
                    // §153 F1: never ring a call push while a
                    // call is already live — the Realtime path
                    // replies busy when busy, but this branch used
                    // to post the full-screen incoming-call
                    // notification unconditionally, yanking the
                    // user off the live call page.
                    if (FcmNotifyLogic.shouldRingCall(app.callController.state.value)) {
                        IncomingCallNotifier(this).notifyIncomingCall(
                            peerId, routed.senderName, routed.video
                        )
                    }
                }
            }
            FcmPayloadLogic.Route.DROP -> Unit
        }
    }

    /**
     * §139.2 F2: the message-notification gate the FCM path
     * used to skip entirely. While the app is alive Realtime
     * owns live delivery, so the FCM copy is dropped when the
     * app is in the foreground; the rest mirrors NotifyRules —
     * the master switch kills everything, quiet hours and a
     * muted conversation kill everything except a strong
     * reminder. A settings read that fails (a store that is not
     * there yet in a just-woken process) fails open: enabled
     * and not quiet, exactly as the ungated path behaved
     * before. The CALL branch is deliberately ungated — a call
     * rings regardless of quiet hours and mute, same as the
     * Realtime call path — and the badge refresh above is not
     * a notification pop, so it stays ungated too.
     */
    private suspend fun messageGatePassed(
        app: TuxunChatApp,
        conversationMuted: Boolean,
        strongReminder: Boolean
    ): Boolean {
        val enabled = runCatching {
            app.settings.notificationsEnabled.first()
        }.getOrDefault(true)
        val quiet = runCatching {
            app.settings.quietHoursActiveNow(
                java.util.Calendar.getInstance()
                    .get(java.util.Calendar.HOUR_OF_DAY)
            )
        }.getOrDefault(false)
        return FcmNotifyLogic.shouldPostMessage(
            inForeground = app.inForeground,
            notificationsEnabled = enabled,
            quietHoursActive = quiet,
            conversationMuted = conversationMuted,
            strongReminder = strongReminder
        )
    }

    private fun refreshBadge(unreadTotal: Int?) {
        val total = unreadTotal ?: return
        runCatching { LauncherBadge.apply(applicationContext, total) }
    }
}
