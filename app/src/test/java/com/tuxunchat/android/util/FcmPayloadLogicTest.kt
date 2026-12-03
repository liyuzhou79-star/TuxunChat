package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §119: FCM data-payload routing. Only data messages are handled
 * (a notification payload is never used — content must not travel
 * in a notification); every id is validated, an unknown type or a
 * malformed field drops the payload instead of being guessed at.
 */
class FcmPayloadLogicTest {

    @Test
    fun messagePeer_routesWithSenderAndUnread() {
        val routed = FcmPayloadLogic.route(
            mapOf(
                "type" to "message",
                "conversation_kind" to "peer",
                "peer_id" to "707e5770-64b8-4137-b674-8ffcb6d116d6",
                "sender_name" to "Tuxun",
                "unread_total" to "3"
            )
        )
        assertEquals(FcmPayloadLogic.Route.MESSAGE_PEER, routed.route)
        assertEquals("707e5770-64b8-4137-b674-8ffcb6d116d6", routed.peerId)
        assertEquals("Tuxun", routed.senderName)
        assertEquals(3, routed.unreadTotal)
    }

    @Test
    fun messageGroup_routesWithGroupName() {
        val routed = FcmPayloadLogic.route(
            mapOf(
                "type" to "message",
                "conversation_kind" to "group",
                "group_id" to "67fcaa3e-42c7-4ae0-9320-0f8c0d72c30f",
                "group_name" to "测试群",
                "sender_name" to "hhh",
                "unread_total" to "1"
            )
        )
        assertEquals(FcmPayloadLogic.Route.MESSAGE_GROUP, routed.route)
        assertEquals("67fcaa3e-42c7-4ae0-9320-0f8c0d72c30f", routed.groupId)
        assertEquals("测试群", routed.groupName)
        assertEquals("hhh", routed.senderName)
    }

    @Test
    fun call_routesWithVideoFlag() {
        val routed = FcmPayloadLogic.route(
            mapOf(
                "type" to "call",
                "caller_id" to "d794e368-5e86-4f31-978c-12a45a9aafb5",
                "caller_name" to "hhh",
                "video" to "true"
            )
        )
        assertEquals(FcmPayloadLogic.Route.CALL, routed.route)
        assertEquals("d794e368-5e86-4f31-978c-12a45a9aafb5", routed.peerId)
        assertTrue(routed.video)
    }

    @Test
    fun call_withoutVideoFlag_defaultsToVoice() {
        val routed = FcmPayloadLogic.route(
            mapOf("type" to "call", "caller_id" to "d794e368-5e86-4f31-978c-12a45a9aafb5")
        )
        assertEquals(FcmPayloadLogic.Route.CALL, routed.route)
        assertFalse(routed.video)
    }

    @Test
    fun missingType_drops() {
        val routed = FcmPayloadLogic.route(
            mapOf("peer_id" to "707e5770-64b8-4137-b674-8ffcb6d116d6")
        )
        assertEquals(FcmPayloadLogic.Route.DROP, routed.route)
    }

    @Test
    fun unknownType_drops() {
        val routed = FcmPayloadLogic.route(mapOf("type" to "announcement"))
        assertEquals(FcmPayloadLogic.Route.DROP, routed.route)
    }

    @Test
    fun implausibleId_drops() {
        val routed = FcmPayloadLogic.route(
            mapOf("type" to "message", "peer_id" to "not an id!")
        )
        assertEquals(FcmPayloadLogic.Route.DROP, routed.route)
    }

    @Test
    fun malformedUnreadTotal_isIgnoredNotFatal() {
        val routed = FcmPayloadLogic.route(
            mapOf(
                "type" to "message",
                "peer_id" to "707e5770-64b8-4137-b674-8ffcb6d116d6",
                "unread_total" to "many"
            )
        )
        assertEquals(FcmPayloadLogic.Route.MESSAGE_PEER, routed.route)
        assertNull(routed.unreadTotal)
    }
}
