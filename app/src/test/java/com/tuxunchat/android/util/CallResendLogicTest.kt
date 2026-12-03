package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §119: the offer-resend rules for calls. A single broadcast
 * invite is lost whenever the callee's process is dead, so the
 * caller re-sends every 5s while the callee rings — never for a
 * share session, and the callee only adopts a re-sent offer while
 * it has none.
 */
class CallResendLogicTest {

    @Test
    fun resendInterval_isFiveSeconds() {
        assertEquals(5_000L, CallResendLogic.RESEND_INTERVAL_MS)
    }

    @Test
    fun offerPleaseDelay_isOneAndHalfSeconds() {
        assertEquals(1_500L, CallResendLogic.OFFER_PLEASE_DELAY_MS)
    }

    @Test
    fun shouldResend_callsOnly() {
        assertTrue(CallResendLogic.shouldResend(shareOnly = false))
        assertFalse(CallResendLogic.shouldResend(shareOnly = true))
    }

    @Test
    fun shouldAdoptOffer_onlyWhenMissing() {
        assertTrue(CallResendLogic.shouldAdoptOffer(null))
        assertFalse(CallResendLogic.shouldAdoptOffer("v=0\r\no=- 0 0 IN IP4 127.0.0.1"))
    }
}
