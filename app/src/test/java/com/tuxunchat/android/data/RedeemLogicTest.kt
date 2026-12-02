package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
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

    // ---- §75.13: the activation verdict (the yz case) ----

    @Test
    fun verdict_serverActivatedAlwaysPasses() {
        // Whatever the local call said — including a REFUSED
        // re-tap of the code the user's own first tap consumed,
        // and an UNKNOWN lost response — an activated re-read
        // walks straight through, never a bad-code error.
        for (call in RedeemLogic.CallResult.values()) {
            assertEquals(
                RedeemLogic.Verdict.PASS,
                RedeemLogic.verdict(call, serverActivated = true)
            )
        }
    }

    @Test
    fun verdict_callActivatedPassesEvenIfReReadLags() {
        assertEquals(
            RedeemLogic.Verdict.PASS,
            RedeemLogic.verdict(
                RedeemLogic.CallResult.ACTIVATED, serverActivated = false
            )
        )
    }

    @Test
    fun verdict_genuineRefusalIsTheOnlyBadCode() {
        assertEquals(
            RedeemLogic.Verdict.BAD_CODE,
            RedeemLogic.verdict(
                RedeemLogic.CallResult.REFUSED, serverActivated = false
            )
        )
    }

    @Test
    fun verdict_unknownAsksForOneMoreTap() {
        assertEquals(
            RedeemLogic.Verdict.RETRY,
            RedeemLogic.verdict(
                RedeemLogic.CallResult.UNKNOWN, serverActivated = false
            )
        )
    }

    @Test
    fun verdict_limitedSaysWaitNotWrong() {
        assertEquals(
            RedeemLogic.Verdict.LIMITED,
            RedeemLogic.verdict(
                RedeemLogic.CallResult.LIMITED, serverActivated = false
            )
        )
    }
}
