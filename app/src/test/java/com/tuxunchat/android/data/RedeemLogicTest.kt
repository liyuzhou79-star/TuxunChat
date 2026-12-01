package com.tuxunchat.android.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §34.1: the rate-limit marker is the single contract between the
 * schema-v14 redeem function and the app. Detection must fire on
 * the real PostgREST error shapes and never on lookalike text.
 */
class RedeemLogicTest {

    @Test
    fun bareMarkerIsDetected() {
        assertTrue(RedeemLogic.isRateLimited("redeem rate limited"))
    }

    @Test
    fun markerInsidePostgrestJsonIsDetected() {
        val raw = """{"code":"P0001","message":"redeem rate limited","details":null}"""
        assertTrue(RedeemLogic.isRateLimited(raw))
    }

    @Test
    fun markerDetectionIsCaseInsensitive() {
        assertTrue(RedeemLogic.isRateLimited("Redeem Rate Limited"))
        assertTrue(RedeemLogic.isRateLimited("REDEEM RATE LIMITED"))
    }

    @Test
    fun lookalikesDoNotMatch() {
        assertFalse(RedeemLogic.isRateLimited("rate limited"))
        assertFalse(RedeemLogic.isRateLimited("redeem limited"))
        assertFalse(RedeemLogic.isRateLimited("redeem rate limit"))
        assertFalse(RedeemLogic.isRateLimited("permission denied for function redeem_invite_code"))
    }

    @Test
    fun nullAndEmptyAreNotLimited() {
        assertFalse(RedeemLogic.isRateLimited(null))
        assertFalse(RedeemLogic.isRateLimited(""))
    }
}
