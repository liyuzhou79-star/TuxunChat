package com.tuxunchat.android.util

/**
 * Routes an FCM data payload (§119). Only data messages are ever
 * handled — a notification payload is never used, because message
 * content must not travel in a notification (privacy rule: the
 * notification only ever names the sender). Every field is
 * validated before it is acted on: an unknown type, a missing id
 * or a malformed unread count is dropped silently, never guessed
 * at. Pure JVM, unit-tested.
 */
object FcmPayloadLogic {

    /** What the service should do with a payload. */
    enum class Route { MESSAGE_PEER, MESSAGE_GROUP, CALL, DROP }

    /** A validated payload, ready for the service to act on. */
    data class Routed(
        val route: Route,
        val peerId: String? = null,
        val groupId: String? = null,
        val senderName: String? = null,
        val groupName: String? = null,
        val video: Boolean = false,
        val unreadTotal: Int? = null
    )

    /**
     * Classifies [data] (RemoteMessage.data). Ids must pass
     * [IntentIds.isPlausibleId]; unread_total must parse as a
     * non-negative int or it is ignored (never fatal).
     */
    fun route(data: Map<String, String>): Routed {
        return when (data["type"]) {
            "message" -> routeMessage(data)
            "call" -> routeCall(data)
            else -> Routed(Route.DROP)
        }
    }

    private fun routeMessage(data: Map<String, String>): Routed {
        val kind = data["conversation_kind"]
        val unread = data["unread_total"]?.toIntOrNull()?.takeIf { it >= 0 }
        val senderName = data["sender_name"]?.takeIf { it.isNotBlank() }
        return when (kind) {
            "group" -> {
                val groupId = data["group_id"]
                if (!IntentIds.isPlausibleId(groupId)) return Routed(Route.DROP)
                Routed(
                    Route.MESSAGE_GROUP,
                    groupId = groupId,
                    senderName = senderName,
                    groupName = data["group_name"]?.takeIf { it.isNotBlank() },
                    unreadTotal = unread
                )
            }
            else -> {
                // Peer messages are the default: a missing or
                // unknown kind still routes as 1:1 when the peer
                // id is valid, so a sender-side typo cannot drop
                // a message the user is waiting for.
                val peerId = data["peer_id"]
                if (!IntentIds.isPlausibleId(peerId)) return Routed(Route.DROP)
                Routed(
                    Route.MESSAGE_PEER,
                    peerId = peerId,
                    senderName = senderName,
                    unreadTotal = unread
                )
            }
        }
    }

    private fun routeCall(data: Map<String, String>): Routed {
        val peerId = data["caller_id"]
        if (!IntentIds.isPlausibleId(peerId)) return Routed(Route.DROP)
        return Routed(
            Route.CALL,
            peerId = peerId,
            senderName = data["caller_name"]?.takeIf { it.isNotBlank() },
            video = data["video"] == "true"
        )
    }
}
