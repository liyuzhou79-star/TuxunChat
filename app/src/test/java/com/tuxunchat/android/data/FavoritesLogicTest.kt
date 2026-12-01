package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FavoritesLogicTest {

    private fun entry(
        id: String,
        sourceKind: String = FavoriteEntry.SOURCE_PEER,
        sourceId: String = "peer-1",
        originalId: String = "msg-1",
        savedMs: Long = 1_000L
    ) = FavoriteEntry(
        id = id,
        kind = FavoriteEntry.KIND_TEXT,
        body = "内容$id",
        sourceKind = sourceKind,
        sourceId = sourceId,
        sourceName = "小明",
        senderName = "小明",
        originalMessageId = originalId,
        originalCreatedMs = 900L,
        savedMs = savedMs
    )

    @Test
    fun add_firstTime_reportsAdded() {
        val (list, added) = FavoritesLogic.add(emptyList(), entry("fav-1"))
        assertTrue(added)
        assertEquals(1, list.size)
    }

    @Test
    fun add_sameOriginalTwice_isDuplicate() {
        val first = FavoritesLogic.add(emptyList(), entry("fav-1")).first
        // Same source conversation + same original message, new entry id.
        val (list, added) = FavoritesLogic.add(first, entry("fav-2"))
        assertFalse(added)
        assertEquals(1, list.size)
        assertEquals("fav-1", list.single().id)
    }

    @Test
    fun add_sameMessageFromDifferentConversation_isNotDuplicate() {
        val first = FavoritesLogic.add(emptyList(), entry("fav-1")).first
        val (_, added) = FavoritesLogic.add(
            first,
            entry("fav-2", sourceKind = FavoriteEntry.SOURCE_GROUP, sourceId = "g-1")
        )
        assertTrue(added)
    }

    @Test
    fun isFavorited_matchesOnTriple() {
        val list = listOf(entry("fav-1"))
        assertTrue(
            FavoritesLogic.isFavorited(
                list, FavoriteEntry.SOURCE_PEER, "peer-1", "msg-1"
            )
        )
        assertFalse(
            FavoritesLogic.isFavorited(
                list, FavoriteEntry.SOURCE_PEER, "peer-1", "msg-2"
            )
        )
        assertFalse(
            FavoritesLogic.isFavorited(
                list, FavoriteEntry.SOURCE_GROUP, "peer-1", "msg-1"
            )
        )
    }

    @Test
    fun remove_dropsOnlyThatEntry() {
        val list = listOf(entry("fav-1"), entry("fav-2", originalId = "msg-2"))
        val after = FavoritesLogic.remove(list, "fav-1")
        assertEquals(listOf("fav-2"), after.map { it.id })
    }

    @Test
    fun sorted_newestFirst() {
        val list = listOf(
            entry("a", originalId = "m1", savedMs = 100L),
            entry("b", originalId = "m2", savedMs = 300L),
            entry("c", originalId = "m3", savedMs = 200L)
        )
        assertEquals(listOf("b", "c", "a"), FavoritesLogic.sorted(list).map { it.id })
    }

    @Test
    fun sourceLabel_peerAndGroup() {
        assertEquals("来自与 小明 的聊天", FavoritesLogic.sourceLabel(entry("x")))
        assertEquals(
            "来自群「小明」 · 小明",
            FavoritesLogic.sourceLabel(
                entry("y", sourceKind = FavoriteEntry.SOURCE_GROUP)
            )
        )
    }
}
