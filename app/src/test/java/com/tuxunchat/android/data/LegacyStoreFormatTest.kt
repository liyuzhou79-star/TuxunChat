package com.tuxunchat.android.data

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Legacy local-format compatibility (§51, dimension 1): every
 * on-disk model must keep decoding files written by older app
 * versions — fields added later absent (defaults fill in) and
 * fields removed since still present in the file (ignored via
 * ignoreUnknownKeys, the same Json configuration every store
 * uses). The samples below are shaped like the earliest versions
 * of each model plus one long-removed unknown field each; if a
 * future change breaks upgrade compatibility, these fail.
 */
class LegacyStoreFormatTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun legacyLocalMessageDecodesWithDefaults() {
        val message = json.decodeFromString<LocalMessage>(
            """
            {
              "id": "m1",
              "senderId": "u1",
              "recipientId": "u2",
              "ciphertext": "cipher",
              "createdAt": "2026-11-30T10:00:00+00:00",
              "createdMs": 1796000000000,
              "removedLegacyField": "whatever it held"
            }
            """.trimIndent()
        )
        assertEquals("text", message.msgType)
        assertNull(message.deliveredAt)
        assertNull(message.readAt)
        assertNull(message.recalledAt)
        // §63: the v2.3.x additions must default in, not throw.
        assertNull(message.recallNote)
        assertNull(message.burnSeconds)
        assertNull(message.tempId)
        assertFalse(message.pending)
        assertFalse(message.failed)
    }

    @Test
    fun legacyConvStateDecodesWithDefaults() {
        val empty = json.decodeFromString<ConvState>("{}")
        assertFalse(empty.pinned)
        assertEquals(0L, empty.hiddenUntilMs)
        assertFalse(empty.muted)
        assertEquals(0L, empty.friendNoticeMs)
        assertFalse(empty.mentionAlert)
        // §63: the v2.3.0 wipe-barrier fields default in too.
        assertEquals(0L, empty.wipedBeforeMs)
        assertEquals(0L, empty.wipeNoticeMs)
        assertFalse(empty.wipeNoticeByMe)

        val pinnedOnly = json.decodeFromString<ConvState>(
            """{"pinned": true, "removedLegacyField": 1}"""
        )
        assertTrue(pinnedOnly.pinned)
        assertFalse(pinnedOnly.muted)
    }

    @Test
    fun legacyGroupMessageDecodesWithDefaults() {
        val message = json.decodeFromString<LocalGroupMessage>(
            """
            {
              "id": "g1",
              "groupId": "grp1",
              "senderId": "u1",
              "ciphertext": "cipher",
              "createdAt": "2026-11-30T10:00:00+00:00",
              "createdMs": 1796000000000,
              "removedLegacyField": true
            }
            """.trimIndent()
        )
        assertEquals("text", message.msgType)
        assertNull(message.recalledAt)
        // §63: the v2.3.x additions must default in, not throw.
        assertNull(message.recallNote)
        assertNull(message.burnSeconds)
        assertNull(message.burnSeenMs)
        assertFalse(message.pending)
        assertFalse(message.failed)
    }

    @Test
    fun legacySavedAccountDecodesWithDefaults() {
        val account = json.decodeFromString<SavedAccount>(
            """
            {
              "uid": "u1",
              "username": "hhh",
              "displayName": "hhh",
              "removedLegacyField": "x"
            }
            """.trimIndent()
        )
        assertNull(account.avatarPath)
        assertFalse(account.expired)
        assertEquals("", account.sessionJson)
    }

    @Test
    fun minimalExportPayloadDecodesWithDefaults() {
        val payload = json.decodeFromString<ChatExportPayload>(
            """{"version": 1, "removedLegacyField": []}"""
        )
        assertEquals(1, payload.version)
        assertEquals("", payload.owner)
        assertTrue(payload.chatMessages.isEmpty())
        assertTrue(payload.groupMessages.isEmpty())
        assertTrue(payload.favorites.isEmpty())
    }

    @Test
    fun exportPayloadWithLegacyMessagesDecodes() {
        val payload = json.decodeFromString<ChatExportPayload>(
            """
            {
              "version": 1,
              "chatMessages": [
                {
                  "id": "m1",
                  "senderId": "u1",
                  "recipientId": "u2",
                  "ciphertext": "cipher",
                  "createdAt": "2026-11-30T10:00:00+00:00",
                  "createdMs": 1796000000000
                }
              ]
            }
            """.trimIndent()
        )
        assertEquals(1, payload.chatMessages.size)
        assertEquals("m1", payload.chatMessages[0].id)
        assertEquals("text", payload.chatMessages[0].msgType)
    }

    @Test
    fun legacyMessageReminderDecodesWithDefaults() {
        // §66 F2: rows written before the owner stamp existed
        // must keep decoding — the account that set them is
        // simply unknown, and the receiver falls back gracefully.
        val reminder = json.decodeFromString<MessageReminder>(
            """
            {
              "id": "r1",
              "peerId": "u2",
              "messageId": "m1",
              "senderName": "Alice",
              "fireAtMs": 1796003600000,
              "createdMs": 1796000000000,
              "removedLegacyField": "whatever it held"
            }
            """.trimIndent()
        )
        assertEquals("r1", reminder.id)
        assertEquals("u2", reminder.peerId)
        assertNull(reminder.groupId)
        assertNull(reminder.ownerId)
    }

    @Test
    fun legacyFavoriteEntryDecodesWithDefaults() {
        // §67 F3: favorites saved before the spoiler field
        // existed decode with no ranges — they render as plain
        // text, exactly as they did when they were saved.
        val entry = json.decodeFromString<FavoriteEntry>(
            """
            {
              "id": "f1",
              "kind": "text",
              "body": "hello",
              "sourceKind": "peer",
              "sourceId": "u2",
              "sourceName": "Alice",
              "senderName": "Alice",
              "originalMessageId": "m1",
              "originalCreatedMs": 1796000000000,
              "savedMs": 1796000001000,
              "removedLegacyField": "whatever it held"
            }
            """.trimIndent()
        )
        assertEquals("f1", entry.id)
        assertEquals("hello", entry.body)
        assertEquals("", entry.spoiler)
    }
}
