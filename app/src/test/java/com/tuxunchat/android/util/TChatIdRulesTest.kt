package com.tuxunchat.android.util

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** TChatID rules (§21 + §24.4): 1–16 chars, letters/digits only, monthly changes. */
class TChatIdRulesTest {

    @Test
    fun validShapesPass() {
        assertTrue(TChatIdRules.isValid("tuxun2026"))
        assertTrue(TChatIdRules.isValid("hhh"))
        assertTrue(TChatIdRules.isValid("a"))
        assertTrue(TChatIdRules.isValid("1abcde"))
        assertTrue(TChatIdRules.isValid("Z" + "x".repeat(15)))
        assertNull(TChatIdRules.error("  spacedok  "))
    }

    @Test
    fun emptyAndLengthErrors() {
        assertEquals("先填一个 TChatID 吧", TChatIdRules.error("   "))
        assertEquals("最多 16 位", TChatIdRules.error("a" + "b".repeat(16)))
        assertEquals("最多 16 位", TChatIdRules.error("Z" + "x".repeat(19)))
    }

    @Test
    fun charsetErrors() {
        assertEquals(
            "只能用字母和数字",
            TChatIdRules.error("abc def")
        )
        assertEquals(
            "只能用字母和数字",
            TChatIdRules.error("abc.1234")
        )
        assertFalse(TChatIdRules.isValid("中文abcdef"))
    }

    @Test
    fun underscoreAndHyphenNoLongerAllowedForNewValues() {
        // §24.4: the charset narrowed — values that were fine under
        // §21 are rejected now. (Legacy rows already holding such an
        // ID are never run through error(); only new values are.)
        assertFalse(TChatIdRules.isValid("tuxun_2026"))
        assertFalse(TChatIdRules.isValid("_abcde"))
        assertFalse(TChatIdRules.isValid("-abcde"))
        assertEquals(
            "只能用字母和数字",
            TChatIdRules.error("_0001")
        )
    }

    @Test
    fun normalizeTrims() {
        assertEquals("abc123", TChatIdRules.normalize("  abc123 "))
    }

    // ---- registration starting value (§21.2) ----

    @Test
    fun initialIdPrefersTheTypedOne() {
        assertEquals(
            "myid1",
            TChatIdRules.initialTChatId(" myid1 ", "someuser")
        )
    }

    @Test
    fun initialIdFallsBackToUsername() {
        assertEquals("hhh", TChatIdRules.initialTChatId("", "hhh"))
        assertEquals("hhh", TChatIdRules.initialTChatId(null, "hhh"))
        assertEquals("ab", TChatIdRules.initialTChatId("  ", "ab"))
    }

    @Test
    fun initialIdStaysNullWhenNothingFits() {
        // An invalid typed value must never be written (the server
        // constraint hard-rejects it), and neither may a username
        // outside the shape.
        assertNull(TChatIdRules.initialTChatId("has space", "goodname"))
        assertNull(TChatIdRules.initialTChatId("", "thisnameiswaytoolong17"))
        assertNull(TChatIdRules.initialTChatId(null, "中文用户名"))
    }

    // ---- monthly change rule (§21.3) ----

    @Test
    fun monthlyWindowBlocksAndOpens() {
        val changed = "2026-11-01T12:00:00Z"
        assertFalse(
            TChatIdRules.canChangeAt(
                changed, Instant.parse("2026-11-15T12:00:00Z")
            )
        )
        assertTrue(
            TChatIdRules.canChangeAt(
                changed, Instant.parse("2026-12-02T12:00:00Z")
            )
        )
    }

    @Test
    fun monthlyWindowOpenWhenNeverChanged() {
        val now = Instant.parse("2026-12-01T12:00:00Z")
        assertTrue(TChatIdRules.canChangeAt(null, now))
        assertTrue(TChatIdRules.canChangeAt("", now))
        assertTrue(TChatIdRules.canChangeAt("not-a-date", now))
        assertNull(TChatIdRules.nextChangeDate(null, now))
    }

    @Test
    fun nextChangeDateNamesTheDay() {
        assertEquals(
            "2026-12-01",
            TChatIdRules.nextChangeDate(
                "2026-11-01T12:00:00Z",
                Instant.parse("2026-11-15T12:00:00Z")
            )
        )
        // PostgREST serialises timestamptz with an offset, not Z.
        assertEquals(
            "2026-12-01",
            TChatIdRules.nextChangeDate(
                "2026-11-01T12:00:00.123456+00:00",
                Instant.parse("2026-11-15T12:00:00Z")
            )
        )
    }
}
