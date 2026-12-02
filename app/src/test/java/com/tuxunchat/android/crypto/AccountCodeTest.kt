package com.tuxunchat.android.crypto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** §75.1: the 32-digit account code's shape, normalization and tag. */
class AccountCodeTest {

    @Test
    fun generatedCodesAre32Digits() {
        repeat(50) {
            val code = AccountCodeLogic.generate()
            assertEquals(32, code.length)
            assertTrue(code.all { it in '0'..'9' })
        }
    }

    @Test
    fun generatedCodesDiffer() {
        assertNotEquals(AccountCodeLogic.generate(), AccountCodeLogic.generate())
    }

    @Test
    fun normalizeAcceptsGroupedAndDashedInput() {
        val code = AccountCodeLogic.generate()
        assertEquals(code, AccountCodeLogic.normalize(AccountCodeLogic.grouped(code)))
        assertEquals(code, AccountCodeLogic.normalize(code.chunked(4).joinToString("-")))
        assertEquals(code, AccountCodeLogic.normalize("  $code  ".replace("  ", " ")))
    }

    @Test
    fun normalizeRejectsWrongShapes() {
        assertNull(AccountCodeLogic.normalize(null))
        assertNull(AccountCodeLogic.normalize(""))
        assertNull(AccountCodeLogic.normalize("1234"))
        assertNull(AccountCodeLogic.normalize("1".repeat(31)))
        assertNull(AccountCodeLogic.normalize("1".repeat(33)))
        assertNull(AccountCodeLogic.normalize("1234567890123456789012345678901a"))
        assertNull(AccountCodeLogic.normalize("１２３４５６７８９０１２３４５６７８９０１２３４５６７８９０１２"))
    }

    @Test
    fun groupedIsEightGroupsOfFour() {
        val grouped = AccountCodeLogic.grouped("12345678901234567890123456789012")
        assertEquals("1234 5678 9012 3456 7890 1234 5678 9012", grouped)
    }

    @Test
    fun tagIsStablePerCodeAndDiffersAcrossCodes() {
        val a = "1".repeat(32)
        val b = "2".repeat(32)
        assertEquals(AccountCodeLogic.tag(a), AccountCodeLogic.tag(a))
        assertNotEquals(AccountCodeLogic.tag(a), AccountCodeLogic.tag(b))
        assertTrue(AccountCodeLogic.isCode(a))
        assertFalse(AccountCodeLogic.isCode("abc"))
    }
}
