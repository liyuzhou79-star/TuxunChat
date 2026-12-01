package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatExportLogicTest {

    private fun chatMsg(id: String, ms: Long = 1_000L) = LocalMessage(
        id = id,
        senderId = "alice",
        recipientId = "me",
        ciphertext = "v1:x:y-$id",
        createdAt = "",
        createdMs = ms
    )

    private fun groupMsg(id: String, ms: Long = 1_000L) = LocalGroupMessage(
        id = id,
        groupId = "group-1",
        senderId = "alice",
        ciphertext = "gv1:1:x:y-$id",
        createdAt = "",
        createdMs = ms
    )

    private fun favorite(
        id: String,
        originalId: String,
        sourceId: String = "peer-1",
        savedMs: Long = 1_000L
    ) = FavoriteEntry(
        id = id,
        kind = FavoriteEntry.KIND_TEXT,
        body = "内容$id",
        sourceKind = FavoriteEntry.SOURCE_PEER,
        sourceId = sourceId,
        sourceName = "小明",
        senderName = "小明",
        originalMessageId = originalId,
        originalCreatedMs = 900L,
        savedMs = savedMs
    )

    // ---- password form ----

    @Test
    fun password_tooShort_isRejected() {
        assertTrue(
            ChatExportLogic.validateExportPassword("12345", "12345")!!.contains("至少")
        )
    }

    @Test
    fun password_mismatch_isRejected() {
        assertEquals(
            "两次输入的口令不一样",
            ChatExportLogic.validateExportPassword("123456", "123457")
        )
    }

    @Test
    fun password_ok_passes() {
        assertNull(ChatExportLogic.validateExportPassword("123456", "123456"))
        assertNull(ChatExportLogic.validateExportPassword("口令带中文呀", "口令带中文呀"))
    }

    // ---- chat messages ----

    @Test
    fun mergeChat_addsOnlyNewIds() {
        val existing = listOf(chatMsg("m1"), chatMsg("m2"))
        val imported = listOf(chatMsg("m2"), chatMsg("m3"))
        val (merged, added) = ChatExportLogic.mergeChatMessages(
            existing, imported, emptySet()
        )
        assertEquals(1, added)
        assertEquals(listOf("m1", "m2", "m3"), merged.map { it.id })
    }

    @Test
    fun mergeChat_skipsLocallyDeleted() {
        val existing = listOf(chatMsg("m1"))
        val imported = listOf(chatMsg("m2"), chatMsg("m3"))
        val (merged, added) = ChatExportLogic.mergeChatMessages(
            existing, imported, setOf("m2")
        )
        assertEquals(1, added)
        assertEquals(listOf("m1", "m3"), merged.map { it.id })
    }

    @Test
    fun mergeChat_existingRowWins() {
        val local = chatMsg("m1").copy(ciphertext = "v1:local")
        val imported = listOf(chatMsg("m1").copy(ciphertext = "v1:imported"))
        val (merged, added) = ChatExportLogic.mergeChatMessages(
            listOf(local), imported, emptySet()
        )
        assertEquals(0, added)
        assertEquals("v1:local", merged.single().ciphertext)
    }

    // ---- group messages ----

    @Test
    fun mergeGroup_addsOnlyNewIds_andSkipsDeleted() {
        val existing = listOf(groupMsg("g1"))
        val imported = listOf(groupMsg("g1"), groupMsg("g2"), groupMsg("g3"))
        val (merged, added) = ChatExportLogic.mergeGroupMessages(
            existing, imported, setOf("g2")
        )
        assertEquals(1, added)
        assertEquals(listOf("g1", "g3"), merged.map { it.id })
    }

    // ---- favorites ----

    @Test
    fun mergeFavorites_dedupesByOriginalMessage() {
        val existing = listOf(favorite("fav-1", originalId = "msg-1"))
        // Different entry id, same original message → already favorited.
        val imported = listOf(
            favorite("fav-9", originalId = "msg-1"),
            favorite("fav-2", originalId = "msg-2", savedMs = 2_000L)
        )
        val (merged, added) = ChatExportLogic.mergeFavorites(existing, imported)
        assertEquals(1, added)
        assertEquals(2, merged.size)
        // Newest first.
        assertEquals("fav-2", merged.first().id)
    }

    @Test
    fun mergeFavorites_sameIdDifferentSource_isKept() {
        val existing = listOf(favorite("fav-1", originalId = "msg-1"))
        val imported = listOf(
            favorite("fav-1", originalId = "msg-1", sourceId = "peer-2")
        )
        // Same entry id → local copy wins even though the source differs.
        val (merged, added) = ChatExportLogic.mergeFavorites(existing, imported)
        assertEquals(0, added)
        assertEquals("peer-1", merged.single().sourceId)
    }

    // ---- maps & sets ----

    @Test
    fun mergeExistingWins_keepsLocalValues() {
        val existing = mapOf("peer:a" to "本地草稿", "peer:b" to "本地")
        val imported = mapOf("peer:a" to "导入草稿", "peer:c" to "导入")
        val (merged, added) = ChatExportLogic.mergeExistingWins(existing, imported)
        assertEquals(1, added)
        assertEquals("本地草稿", merged["peer:a"])
        assertEquals("导入", merged["peer:c"])
    }

    @Test
    fun mergeWatermarks_onlyMovesForward() {
        val existing = mapOf("g1" to 5_000L, "g2" to 100L)
        val imported = mapOf("g1" to 3_000L, "g2" to 900L, "g3" to 50L)
        val (merged, advanced) = ChatExportLogic.mergeWatermarks(existing, imported)
        assertEquals(2, advanced)
        assertEquals(5_000L, merged["g1"])
        assertEquals(900L, merged["g2"])
        assertEquals(50L, merged["g3"])
    }

    @Test
    fun mergeIdSet_unionsAndCountsNew() {
        val (merged, added) = ChatExportLogic.mergeIdSet(
            setOf("a", "b"), setOf("b", "c", "d")
        )
        assertEquals(2, added)
        assertEquals(setOf("a", "b", "c", "d"), merged)
    }

    // ---- export owner check (audit C8) ----

    @Test
    fun ownerAccepted_matchingOwner() {
        assertTrue(ChatExportLogic.ownerAccepted("uid-1", "uid-1"))
    }

    @Test
    fun ownerAccepted_differentOwnerRejected() {
        assertFalse(ChatExportLogic.ownerAccepted("uid-1", "uid-2"))
    }

    @Test
    fun ownerAccepted_blankOwnerIsLegacyAccepted() {
        assertTrue(ChatExportLogic.ownerAccepted("", "uid-2"))
    }

    @Test
    fun ownerAccepted_noCurrentAccountAccepted() {
        assertTrue(ChatExportLogic.ownerAccepted("uid-1", null))
        assertTrue(ChatExportLogic.ownerAccepted("uid-1", ""))
    }
}
