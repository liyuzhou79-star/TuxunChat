package com.tuxunchat.android.util

import com.tuxunchat.android.data.Profile
import org.junit.Assert.assertEquals
import org.junit.Test

class ContactGroupsTest {

    private fun profile(username: String, displayName: String = username) =
        Profile(id = "id-$username", username = username, displayName = displayName)

    @Test
    fun `ascii names use their first letter uppercased`() {
        assertEquals("A", ContactGroups.initialOf("alice"))
        assertEquals("B", ContactGroups.initialOf("Bob"))
        assertEquals("Z", ContactGroups.initialOf("zoe"))
    }

    @Test
    fun `digits symbols and blanks fall back to hash`() {
        assertEquals("#", ContactGroups.initialOf("1号客服"))
        assertEquals("#", ContactGroups.initialOf("@bot"))
        assertEquals("#", ContactGroups.initialOf(""))
        assertEquals("#", ContactGroups.initialOf("   "))
    }

    @Test
    fun `han names use their pinyin initial`() {
        assertEquals("Z", ContactGroups.initialOf("张三"))
        assertEquals("L", ContactGroups.initialOf("李四"))
        assertEquals("W", ContactGroups.initialOf("王五"))
        assertEquals("L", ContactGroups.initialOf("刘六"))
        assertEquals("C", ContactGroups.initialOf("陈七"))
        assertEquals("Y", ContactGroups.initialOf("杨八"))
        assertEquals("H", ContactGroups.initialOf("黄九"))
        assertEquals("G", ContactGroups.initialOf("郭十"))
        assertEquals("Z", ContactGroups.initialOf("曾小贤"))
    }

    @Test
    fun `leading spaces are ignored`() {
        assertEquals("L", ContactGroups.initialOf("  李四"))
    }

    @Test
    fun `groups come out A to Z with hash last`() {
        val friends = listOf(
            profile("wangwu", "王五"),
            profile("zhangsan", "张三"),
            profile("alice"),
            profile("lisi", "李四"),
            profile("bot1", "1号机器人"),
            profile("bob")
        )
        val groups = ContactGroups.group(friends)
        assertEquals(listOf("A", "B", "L", "W", "Z", "#"), ContactGroups.lettersOf(groups))
        assertEquals("李四", groups[2].friends.single().shownName)
        assertEquals("王五", groups[3].friends.single().shownName)
    }

    @Test
    fun `friends inside a group sort by name`() {
        val friends = listOf(
            profile("liubei", "刘备"),
            profile("lisi", "李四"),
            profile("linchong", "林冲")
        )
        val groups = ContactGroups.group(friends)
        assertEquals(1, groups.size)
        assertEquals(
            listOf("李四", "林冲", "刘备"),
            groups.single().friends.map { it.shownName }
        )
    }

    @Test
    fun `empty input groups to nothing`() {
        assertEquals(emptyList<ContactGroup>(), ContactGroups.group(emptyList()))
    }
}
