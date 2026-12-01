package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** Send-failure classification (design card §19.2). */
class SendFailureLogicTest {

    @Test
    fun rlsDenial_isServerRejected() {
        assertEquals(
            SendFailureKind.SERVER_REJECTED,
            SendFailureLogic.classify("42501", "permission denied for table messages", false)
        )
    }

    @Test
    fun checkViolation_isServerRejected() {
        // The pre-v6 self-chat shape: sender_id <> recipient_id check.
        assertEquals(
            SendFailureKind.SERVER_REJECTED,
            SendFailureLogic.classify(
                "23514",
                "new row for relation \"messages\" violates check constraint",
                false
            )
        )
    }

    @Test
    fun policyText_isServerRejected() {
        assertEquals(
            SendFailureKind.SERVER_REJECTED,
            SendFailureLogic.classify(
                null,
                "new row violates row-level security policy for table \"messages\"",
                false
            )
        )
    }

    @Test
    fun ioError_isNetwork() {
        assertEquals(
            SendFailureKind.NETWORK,
            SendFailureLogic.classify(null, null, isIoError = true)
        )
    }

    @Test
    fun hostResolutionText_isNetwork() {
        assertEquals(
            SendFailureKind.NETWORK,
            SendFailureLogic.classify(null, "Unable to resolve host \"example.co\"", false)
        )
    }

    @Test
    fun timeoutText_isNetwork() {
        assertEquals(
            SendFailureKind.NETWORK,
            SendFailureLogic.classify(null, "Read timeout", false)
        )
    }

    @Test
    fun unrecognised_isUnknown() {
        assertEquals(
            SendFailureKind.UNKNOWN,
            SendFailureLogic.classify("400", "something odd", false)
        )
        assertEquals(
            SendFailureKind.UNKNOWN,
            SendFailureLogic.classify(null, null, false)
        )
    }
}
