package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ValidationTest {

    @Test
    fun username_emptyAndShortAndLong() {
        assertNotNull(Validation.usernameError(""))
        assertNotNull(Validation.usernameError("ab"))
        assertNotNull(Validation.usernameError("a".repeat(21)))
    }

    @Test
    fun username_badCharacters() {
        assertNotNull(Validation.usernameError("has space"))
        assertNotNull(Validation.usernameError("中文名"))
        assertNotNull(Validation.usernameError("dash-name"))
    }

    @Test
    fun username_validOnes() {
        assertNull(Validation.usernameError("abc"))
        assertNull(Validation.usernameError("Tuxun_2026"))
        assertNull(Validation.usernameError("a".repeat(20)))
        assertTrue(Validation.isUsernameValid("user_01"))
        assertFalse(Validation.isUsernameValid("no!"))
    }

    @Test
    fun password_rules() {
        assertNotNull(Validation.passwordError(""))
        assertNotNull(Validation.passwordError("short7!"))
        assertNull(Validation.passwordError("long-enough"))
        assertTrue(Validation.isPasswordValid("12345678"))
    }

    @Test
    fun authEmail_mapping() {
        assertEquals("tuxun@tuxunboke.cc.cd", Validation.authEmail("Tuxun"))
        assertEquals("user_01@tuxunboke.cc.cd", Validation.authEmail("  User_01 "))
    }

    @Test
    fun inviteCode_normalization() {
        assertEquals("ABC-123", Validation.normalizeInviteCode("  abc-123 "))
        assertNotNull(Validation.inviteCodeError("   "))
        assertNull(Validation.inviteCodeError("XYZ"))
    }
}
