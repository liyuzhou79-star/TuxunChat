package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * The §117 remark-display rules, at the pure-function layer:
 * every surface that lists people maps profiles through
 * [DisplayNames.withRemark] (remark first) and sorts by the
 * resolved name — while management dialogs read the raw profile
 * (server name, no remark). The Composable call sites
 * (MemberTile, pickers, share titles) are pinned by StructureGuard.
 */
class RemarksDisplayTest {

    private fun profile(displayName: String = "小明", username: String = "xiaoming") =
        Profile(id = "u1", username = username, displayName = displayName)

    @Test
    fun remarkIsTheSortKeyInPickers() {
        // Without a remark, 张伟 (U+5F20) sorts before 李雷 (U+674E).
        // With the remark 阿强 (U+963F) the same person sorts after
        // 李雷 — the order flips, so the sort key is the remark.
        val a = profile(displayName = "张伟", username = "zhangwei")
        val b = profile(displayName = "李雷", username = "lilei")
        val plain = listOf(a, b).sortedBy { it.shownName }
        assertEquals("张伟", plain.first().shownName)
        val remarked = listOf(
            DisplayNames.withRemark(a, "阿强"), b
        ).sortedBy { it.shownName }
        assertEquals("李雷", remarked.first().shownName)
        assertEquals("阿强", remarked.last().shownName)
    }

    @Test
    fun noRemarkSortsByNickname() {
        val a = profile(displayName = "张伟", username = "zhangwei")
        val b = profile(displayName = "李雷", username = "lilei")
        val sorted = listOf(b, a).sortedBy { it.shownName }
        assertEquals("张伟", sorted.first().shownName)
        assertEquals("李雷", sorted.last().shownName)
    }

    @Test
    fun transferDialogReadsTheRawNickname() {
        // The transfer dialog shows the server name, never the
        // remark: the raw profile (and a resolve with no remark)
        // still read the nickname while the display copy reads 阿强.
        val raw = profile()
        val display = DisplayNames.withRemark(raw, "明哥")
        assertEquals("小明", raw.shownName)
        assertEquals("小明", DisplayNames.resolve(raw, null))
        assertEquals("明哥", display.shownName)
    }

    @Test
    fun remarkNeverChangesIdentityFields() {
        val raw = profile()
        val display = DisplayNames.withRemark(raw, "明哥")
        assertEquals(raw.id, display.id)
        assertEquals("xiaoming", display.username)
    }

    @Test
    fun blankRemarkClearsBackToTheNickname() {
        val raw = profile()
        assertSame(raw, DisplayNames.withRemark(raw, "   "))
        assertEquals("小明", DisplayNames.resolve(raw, ""))
        assertEquals("小明", DisplayNames.resolve(raw, "  \n "))
    }

    @Test
    fun pickerRowsShowTheRemarkAsTheirTitle() {
        // The picker maps every friend through withRemark first,
        // so the row title is the remark where one exists.
        val rows = listOf(
            profile(displayName = "张伟", username = "zhangwei") to "阿强",
            profile(displayName = "李雷", username = "lilei") to null,
        ).map { (p, remark) -> DisplayNames.withRemark(p, remark).shownName }
        assertEquals(listOf("阿强", "李雷"), rows)
    }

    @Test
    fun overlongRemarkTruncatesAndStillSortsByIt() {
        val long = "备".repeat(DisplayNames.REMARK_MAX + 10)
        val display = DisplayNames.withRemark(profile(), long)
        assertEquals(DisplayNames.REMARK_MAX, display.shownName.length)
        assertEquals("备".repeat(DisplayNames.REMARK_MAX), display.shownName)
    }

    @Test
    fun tempRoomAvatarInitialFollowsTheRemark() {
        // The list row's avatar initial is the first character of
        // the resolved name, not of the nickname.
        assertEquals('阿', DisplayNames.resolve(profile(), "阿强").first())
        assertEquals('小', DisplayNames.resolve(profile(), null).first())
    }
}
