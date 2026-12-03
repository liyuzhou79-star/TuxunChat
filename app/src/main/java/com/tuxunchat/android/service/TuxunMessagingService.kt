package com.tuxunchat.android.service

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.util.FcmPayloadLogic
import com.tuxunchat.android.util.IncomingCallNotifier
import com.tuxunchat.android.util.LauncherBadge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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
                    app.notifier.notifyIncoming(peerId, routed.senderName)
                }
                refreshBadge(routed.unreadTotal)
            }
            FcmPayloadLogic.Route.MESSAGE_GROUP -> {
                routed.groupId?.let { groupId ->
                    app.notifier.notifyGroupIncoming(
                        groupId, routed.groupName, routed.senderName
                    )
                }
                refreshBadge(routed.unreadTotal)
            }
            FcmPayloadLogic.Route.CALL -> {
                routed.peerId?.let { peerId ->
                    IncomingCallNotifier(this).notifyIncomingCall(
                        peerId, routed.senderName, routed.video
                    )
                }
            }
            FcmPayloadLogic.Route.DROP -> Unit
        }
    }

    private fun refreshBadge(unreadTotal: Int?) {
        val total = unreadTotal ?: return
        runCatching { LauncherBadge.apply(applicationContext, total) }
    }
}
