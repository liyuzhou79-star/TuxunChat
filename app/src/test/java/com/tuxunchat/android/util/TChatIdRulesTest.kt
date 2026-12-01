package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** TChatID format rules (§17.8): WeChat-ID shape, one error at a time. */
class TChatIdRulesTest {

    @Test
    fun validShapesPass() {
        assertTrue(TChatIdRules.isValid("tuxun_2026"))
        assertTrue(TChatIdRules.isValid("Abc-123"))
        assertTrue(TChatIdRules.isValid("a23456"))
        assertTrue(TChatIdRules.isValid("Z" + "x".repeat(19)))
        assertNull(TChatIdRules.error("  spaced_ok  "))
    }

    @Test
    fun emptyAndLengthErrors() {
        assertEquals("先填一个 TChatID 吧", TChatIdRules.error("   "))
        assertEquals("至少 6 位", TChatIdRules.error("abc12"))
        assertEquals("最多 20 位", TChatIdRules.error("a" + "b".repeat(20)))
    }

    @Test
    fun mustStartWithLetter() {
        assertEquals("要以字母开头", TChatIdRules.error("1abcde"))
        assertEquals("要以字母开头", TChatIdRules.error("_abcde"))
        assertEquals("要以字母开头", TChatIdRules.error("-abcde"))
    }

    @Test
    fun charsetErrors() {
        assertEquals(
            "只能用字母、数字、下划线和短横线",
            TChatIdRules.error("abc def")
        )
        assertEquals(
            "只能用字母、数字、下划线和短横线",
            TChatIdRules.error("abc.1234")
        )
        assertFalse(TChatIdRules.isValid("中文abcdef"))
    }

    @Test
    fun normalizeTrims() {
        assertEquals("abc_123", TChatIdRules.normalize("  abc_123 "))
    }
}
