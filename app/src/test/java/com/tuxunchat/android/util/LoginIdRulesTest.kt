package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Login identifier normalisation (§24.2): the value sent to the
 * resolve_login_id RPC must be trimmed and case-folded, matching
 * the server's lower() comparison on username and tchat_id.
 */
class LoginIdRulesTest {

    @Test
    fun trimsSurroundingWhitespace() {
        assertEquals("tuxun", LoginIdRules.normalize("  tuxun  "))
        assertEquals("tuxun", LoginIdRules.normalize("\ttuxun\n"))
    }

    @Test
    fun foldsCase() {
        assertEquals("tuxun", LoginIdRules.normalize("Tuxun"))
        assertEquals("tuxun", LoginIdRules.normalize("TUXUN"))
        assertEquals("abc123", LoginIdRules.normalize("AbC123"))
    }

    @Test
    fun foldsCaseAndTrimsTogether() {
        assertEquals("hhh", LoginIdRules.normalize("  HHH "))
    }

    @Test
    fun keepsInnerCharactersUntouched() {
        // Legacy IDs with characters outside the NEW TChatID charset
        // must still resolve at login — normalisation never rewrites
        // the middle of the value.
        assertEquals("_0001", LoginIdRules.normalize(" _0001 "))
        assertEquals("a b", LoginIdRules.normalize("A B"))
    }

    @Test
    fun emptyStaysEmpty() {
        assertEquals("", LoginIdRules.normalize(""))
        assertEquals("", LoginIdRules.normalize("   "))
    }
}
