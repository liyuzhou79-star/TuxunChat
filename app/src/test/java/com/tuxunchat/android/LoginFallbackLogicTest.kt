package com.tuxunchat.android

import com.tuxunchat.android.data.RegistrationIdentity
import com.tuxunchat.android.util.LoginFallbackLogic
import com.tuxunchat.android.util.Validation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** §59.23: the legacy-mailbox retry decision + §59.22 derivation. */
class LoginFallbackLogicTest {

    @Test
    fun credentialsRefusalEarnsTheLegacyRetry() {
        assertTrue(
            LoginFallbackLogic.shouldRetryWithLegacyDomain(
                isNetwork = false, rawSignal = "invalid login credentials"
            )
        )
        assertTrue(
            LoginFallbackLogic.shouldRetryWithLegacyDomain(
                isNetwork = false, rawSignal = "invalid credentials invalid_credentials"
            )
        )
    }

    @Test
    fun networkFailureNeverRetries() {
        // Even a credentials-looking payload loses: a request that
        // never reached the server proves nothing about domains.
        assertFalse(
            LoginFallbackLogic.shouldRetryWithLegacyDomain(
                isNetwork = true, rawSignal = "invalid login credentials"
            )
        )
        assertFalse(
            LoginFallbackLogic.shouldRetryWithLegacyDomain(
                isNetwork = true, rawSignal = "unable to resolve host"
            )
        )
    }

    @Test
    fun otherFailuresNeverRetry() {
        assertFalse(
            LoginFallbackLogic.shouldRetryWithLegacyDomain(
                isNetwork = false, rawSignal = "email not confirmed"
            )
        )
        assertFalse(
            LoginFallbackLogic.shouldRetryWithLegacyDomain(
                isNetwork = false, rawSignal = "42501 permission denied"
            )
        )
        assertFalse(
            LoginFallbackLogic.shouldRetryWithLegacyDomain(
                isNetwork = false, rawSignal = "over_email_send_rate_limit"
            )
        )
        assertFalse(
            LoginFallbackLogic.shouldRetryWithLegacyDomain(
                isNetwork = false, rawSignal = null
            )
        )
        assertFalse(
            LoginFallbackLogic.shouldRetryWithLegacyDomain(
                isNetwork = false, rawSignal = ""
            )
        )
    }

    @Test
    fun domainsAreWhatHistorySaysTheyAre() {
        assertEquals("tuxunboke.cc.cd", Validation.AUTH_EMAIL_DOMAIN)
        assertEquals("tuxunchat.app", Validation.LEGACY_AUTH_EMAIL_DOMAIN)
        assertEquals(
            "zjz@tuxunchat.app",
            Validation.authEmail("ZJZ", Validation.LEGACY_AUTH_EMAIL_DOMAIN)
        )
        assertEquals("zjz@tuxunboke.cc.cd", Validation.authEmail("ZJZ"))
    }

    // ---- §59.22: registration derivation ----

    @Test
    fun derivedUsernameIsTheTChatIdItself() {
        assertEquals("ZJZ", RegistrationIdentity.deriveUsername("ZJZ"))
        assertEquals("Ab12", RegistrationIdentity.deriveUsername("Ab12"))
        assertEquals("Ab12", RegistrationIdentity.deriveUsername("  Ab12  "))
    }
}
