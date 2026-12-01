package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure friend-tag rules (§18.10). */
class TagsLogicTest {

    private val base = TagsData(
        tags = listOf("同学", "棋友"),
        assignments = mapOf(
            "u-1" to setOf("同学"),
            "u-2" to setOf("同学", "棋友")
        )
    )

    @Test
    fun create_appendsTrimmedName() {
        val next = TagsLogic.create(base, "  家人 ")
        assertEquals(listOf("同学", "棋友", "家人"), next?.tags)
        assertEquals(base.assignments, next?.assignments)
    }

    @Test
    fun create_acceptsExactlyTwentyChars() {
        val name = "标".repeat(TagsLogic.MAX_NAME_LENGTH)
        val next = TagsLogic.create(base, name)
        assertEquals(name, next?.tags?.last())
    }

    @Test
    fun create_rejectsTwentyOneChars() {
        val name = "标".repeat(TagsLogic.MAX_NAME_LENGTH + 1)
        assertNull(TagsLogic.create(base, name))
    }

    @Test
    fun rename_rejectsOverlongName() {
        val name = "标".repeat(TagsLogic.MAX_NAME_LENGTH + 1)
        assertNull(TagsLogic.rename(base, "同学", name))
    }

    @Test
    fun create_rejectsBlankAndDuplicate() {
        assertNull(TagsLogic.create(base, ""))
        assertNull(TagsLogic.create(base, "   "))
        assertNull(TagsLogic.create(base, "同学"))
        assertNull(TagsLogic.create(base, " 同学 "))
    }

    @Test
    fun rename_updatesTagsAndAssignments() {
        val next = TagsLogic.rename(base, "同学", "老同学")
        assertEquals(listOf("老同学", "棋友"), next?.tags)
        assertEquals(setOf("老同学"), next?.assignments?.get("u-1"))
        assertEquals(setOf("老同学", "棋友"), next?.assignments?.get("u-2"))
    }

    @Test
    fun rename_rejectsUnknownBlankAndDuplicate() {
        assertNull(TagsLogic.rename(base, "不存在", "新名"))
        assertNull(TagsLogic.rename(base, "同学", "  "))
        assertNull(TagsLogic.rename(base, "同学", "棋友"))
    }

    @Test
    fun rename_toSameNameIsNoOpData() {
        assertEquals(base, TagsLogic.rename(base, "同学", " 同学 "))
    }

    @Test
    fun delete_removesTagAndClearsAssignments() {
        val next = TagsLogic.delete(base, "同学")
        assertEquals(listOf("棋友"), next.tags)
        assertTrue("u-1" !in next.assignments)
        assertEquals(setOf("棋友"), next.assignments["u-2"])
    }

    @Test
    fun delete_unknownTagLeavesDataUntouched() {
        assertEquals(base, TagsLogic.delete(base, "不存在"))
    }

    @Test
    fun setFriendTags_keepsOnlyExistingTags() {
        val next = TagsLogic.setFriendTags(base, "u-3", setOf("棋友", "不存在"))
        assertEquals(setOf("棋友"), next.assignments["u-3"])
    }

    @Test
    fun setFriendTags_emptyClearsEntry() {
        val next = TagsLogic.setFriendTags(base, "u-1", emptySet())
        assertTrue("u-1" !in next.assignments)
        assertEquals(setOf("同学", "棋友"), next.assignments["u-2"])
    }

    @Test
    fun tagsFor_andFriendsWithTag() {
        assertEquals(setOf("同学", "棋友"), TagsLogic.tagsFor(base, "u-2"))
        assertEquals(emptySet<String>(), TagsLogic.tagsFor(base, "nobody"))
        assertEquals(setOf("u-1", "u-2"), TagsLogic.friendsWithTag(base, "同学"))
        assertEquals(setOf("u-2"), TagsLogic.friendsWithTag(base, "棋友"))
        assertEquals(emptySet<String>(), TagsLogic.friendsWithTag(base, "不存在"))
    }
}
