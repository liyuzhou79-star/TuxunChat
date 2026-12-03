package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §119: an FCM token is only worth uploading when it looks like a
 * real Firebase token. The check stays loose (Firebase rotates
 * the exact format) but rejects the empty / blank / truncated /
 * whitespace-cut values a failed registration hands back, so a bad
 * token never overwrites the good one in push_tokens.
 */
class FcmTokenLogicTest {

    private val goodToken = "eXaMpLeToKen".repeat(12) // 144 chars, no whitespace

    @Test
    fun usableToken_accepted() {
        assertTrue(FcmTokenLogic.isUsable(goodToken))
    }

    @Test
    fun nullBlankAndShortTokens_rejected() {
        assertFalse(FcmTokenLogic.isUsable(null))
        assertFalse(FcmTokenLogic.isUsable(""))
        assertFalse(FcmTokenLogic.isUsable("   "))
        assertFalse(FcmTokenLogic.isUsable("short"))
    }

    @Test
    fun tokenWithInnerWhitespace_rejected() {
        assertFalse(FcmTokenLogic.isUsable(goodToken + " " + goodToken))
    }

    @Test
    fun cleaned_trimsAndRejectsUnusable() {
        assertEquals(goodToken, FcmTokenLogic.cleaned("  $goodToken  "))
        assertNull(FcmTokenLogic.cleaned("short"))
        assertNull(FcmTokenLogic.cleaned(null))
    }
}
