package com.tuxunchat.android.util

import com.tuxunchat.android.util.LoginErrorLogic.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * §59.23 addendum: the login failure-form table. Every transport
 * form, every rate limit and every 5xx must classify AWAY from
 * CREDENTIALS — "wrong password" is reserved for the server's
 * explicit refusal, because a classmate with a blocked route to
 * the server was told his (correct) password was wrong.
 */
class LoginErrorLogicTest {

    private data class Sample(
        val isNetwork: Boolean,
        val raw: String,
        val statusCode: Int,
        val expected: Kind
    )

    private val samples = listOf(
        // The ONLY password-wrong forms: explicit refusals.
        Sample(false, "invalid login credentials", 400, Kind.CREDENTIALS),
        Sample(false, "invalid credentials", 400, Kind.CREDENTIALS),
        Sample(false, "invalid_credentials", 400, Kind.CREDENTIALS),
        // Account-state answers keep their own wording.
        Sample(false, "email not confirmed", 400, Kind.NOT_CONFIRMED),
        Sample(false, "permission denied for table profiles 42501", 401, Kind.GRANT_MISSING),
        // Rate limits: by status, by code, by text.
        Sample(false, "", 429, Kind.RATE_LIMITED),
        Sample(false, "over_request_rate_limit", 429, Kind.RATE_LIMITED),
        Sample(false, "request rate limit reached", 429, Kind.RATE_LIMITED),
        Sample(false, "too many requests", -1, Kind.RATE_LIMITED),
        // Transport forms (network verdict computed upstream).
        Sample(true, "unable to resolve host \"wauzvnboblhmqgwudhiz.supabase.co\"", -1, Kind.NETWORK),
        Sample(true, "ssl handshake aborted: failure in ssl library", -1, Kind.NETWORK),
        Sample(true, "certpathvalidatorexception: trust anchor for certification path not found", -1, Kind.NETWORK),
        Sample(true, "java.net.unknownhostexception: unable to resolve host", -1, Kind.NETWORK),
        Sample(true, "no address associated with hostname", -1, Kind.NETWORK),
        Sample(true, "request timeout after 10000ms", -1, Kind.NETWORK),
        Sample(true, "failed to connect to /185.60.216.35:443", -1, Kind.NETWORK),
        // Server forms: by status, by text.
        Sample(false, "database error querying schema", 500, Kind.SERVER),
        Sample(false, "", 502, Kind.SERVER),
        Sample(false, "", 503, Kind.SERVER),
        Sample(false, "bad gateway", -1, Kind.SERVER),
        Sample(false, "service unavailable", -1, Kind.SERVER),
        Sample(false, "internal server error", -1, Kind.SERVER),
        // Anything else stays honestly vague — never the password.
        Sample(false, "something unexpected happened", -1, Kind.UNKNOWN),
        Sample(false, "", -1, Kind.UNKNOWN)
    )

    @Test
    fun sampleTableClassifiesAsExpected() {
        for (sample in samples) {
            assertEquals(
                "raw=${sample.raw} status=${sample.statusCode}",
                sample.expected,
                LoginErrorLogic.classify(
                    sample.isNetwork, sample.raw, sample.statusCode
                )
            )
        }
    }

    @Test
    fun onlyExplicitRefusalsAreCredentials() {
        for (sample in samples) {
            if (sample.expected != Kind.CREDENTIALS) {
                assertNotEquals(
                    "must never read as wrong password: ${sample.raw}",
                    Kind.CREDENTIALS,
                    LoginErrorLogic.classify(
                        sample.isNetwork, sample.raw, sample.statusCode
                    )
                )
            }
        }
    }

    @Test
    fun credentialsWinOverServerStatus() {
        // A refusal stays a refusal even if a proxy stamps a 5xx
        // on it — the server DID judge the password.
        assertEquals(
            Kind.CREDENTIALS,
            LoginErrorLogic.classify(false, "invalid login credentials", 500)
        )
    }

    @Test
    fun rateLimitWinsOverNetworkText() {
        // A 429 whose text happens to mention a timeout is still
        // the server's "slow down", not a transport failure.
        assertEquals(
            Kind.RATE_LIMITED,
            LoginErrorLogic.classify(true, "over_request_rate_limit", 429)
        )
    }
}
