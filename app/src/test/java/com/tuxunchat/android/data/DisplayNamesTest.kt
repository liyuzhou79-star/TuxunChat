package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The remark-first name rule of design card §13.2: remark >
 * nickname > username, with remark cleaning (fold, trim, cap).
 */
class DisplayNamesTest {

    private fun profile(displayName: String = "小明", username: String = "xiaoming") =
        Profile(id = "u1", username = username, displayName = displayName)

    @Test
    fun remark_winsOverNickname() {
        assertEquals("明哥", DisplayNames.resolve(profile(), "明哥"))
    }

    @Test
    fun blankRemark_fallsBackToNickname() {
        assertEquals("小明", DisplayNames.resolve(profile(), null))
        assertEquals("小明", DisplayNames.resolve(profile(), ""))
        assertEquals("小明", DisplayNames.resolve(profile(), "   "))
    }

    @Test
    fun emptyNickname_fallsBackToUsername() {
        assertEquals("xiaoming", DisplayNames.resolve(profile(displayName = ""), null))
    }

    @Test
    fun remark_isTrimmedAndWhitespaceFolded() {
        assertEquals("明 哥", DisplayNames.sanitize("  明\n 哥\t "))
        assertEquals("明 哥", DisplayNames.resolve(profile(), "  明\n 哥\t "))
    }

    @Test
    fun remark_isCappedAtMaxLength() {
        val long = "备".repeat(DisplayNames.REMARK_MAX + 10)
        assertEquals(DisplayNames.REMARK_MAX, DisplayNames.sanitize(long)?.length)
    }

    @Test
    fun sanitize_blankIsNull() {
        assertNull(DisplayNames.sanitize(null))
        assertNull(DisplayNames.sanitize(""))
        assertNull(DisplayNames.sanitize(" \n "))
    }

    @Test
    fun withRemark_replacesDisplayNameOnlyWhenUsable() {
        val p = profile()
        assertEquals("明哥", DisplayNames.withRemark(p, "明哥").shownName)
        assertEquals("小明", DisplayNames.withRemark(p, "  ").shownName)
        // The username never changes.
        assertEquals("xiaoming", DisplayNames.withRemark(p, "明哥").username)
    }

    @Test
    fun resolveName_worksOnBakedNames() {
        assertEquals("明哥", DisplayNames.resolveName("小明", "明哥"))
        assertEquals("小明", DisplayNames.resolveName("小明", null))
    }
}
