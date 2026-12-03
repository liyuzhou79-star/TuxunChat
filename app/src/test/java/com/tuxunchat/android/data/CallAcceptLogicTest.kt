package com.tuxunchat.android.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** §124.1: the accept-queue decision — wait for the offer, never fail the call. */
class CallAcceptLogicTest {

    @Test
    fun nullOfferMeansWait() {
        assertTrue(CallAcceptLogic.waitForOffer(null))
    }

    @Test
    fun emptyOfferMeansWait() {
        assertTrue(CallAcceptLogic.waitForOffer(""))
    }

    @Test
    fun blankOfferMeansWait() {
        assertTrue(CallAcceptLogic.waitForOffer("   "))
    }

    @Test
    fun realOfferMeansNoWait() {
        val offer = "v=0\r\n" +
            "m=audio 9 UDP/TLS/RTP/SAVPF 111\r\n"
        assertFalse(CallAcceptLogic.waitForOffer(offer))
    }
}
