package com.tuxunchat.android.data

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §49 F4: the shared network-error check. Type first (Ktor's
 * timeout and the engine's connect failures are IOExceptions),
 * text patterns second (for SDK-wrapped failures that keep only
 * their message).
 */
class NetErrorLogicTest {

    @Test
    fun ioExceptionsAreNetwork() {
        assertTrue(NetErrorLogic.isNetworkError(IOException("boom")))
        assertTrue(NetErrorLogic.isNetworkError(SocketTimeoutException()))
        assertTrue(NetErrorLogic.isNetworkError(UnknownHostException("api.example.com")))
    }

    @Test
    fun wrappedMessagesAreNetwork() {
        assertTrue(
            NetErrorLogic.isNetworkError(
                Exception("Unable to resolve host \"wauzvnboblhmqgwudhiz.supabase.co\"")
            )
        )
        assertTrue(NetErrorLogic.isNetworkError(Exception("request timeout after 10000ms")))
        assertTrue(NetErrorLogic.isNetworkError(Exception("The request timed out.")))
        assertTrue(NetErrorLogic.isNetworkError(Exception("Connection reset by peer")))
        assertTrue(NetErrorLogic.isNetworkError(Exception("network is unreachable")))
        assertTrue(NetErrorLogic.isNetworkError(Exception("SSL handshake failed")))
    }

    @Test
    fun tlsTrustAndDnsFormsAreNetwork() {
        // §59.23: TLS trust failures whose messages never say
        // "ssl" — the login audit's headline miss.
        assertTrue(
            NetErrorLogic.isNetworkError(
                Exception(
                    "CertPathValidatorException: Trust anchor for " +
                        "certification path not found."
                )
            )
        )
        assertTrue(
            NetErrorLogic.isNetworkError(
                Exception("java.security.cert.CertificateException: No certificate found")
            )
        )
        assertTrue(
            NetErrorLogic.isNetworkError(Exception("handshake failed"))
        )
        // DNS wordings beyond the one Android string.
        assertTrue(
            NetErrorLogic.isNetworkError(
                Exception("No address associated with hostname")
            )
        )
        assertTrue(
            NetErrorLogic.isNetworkError(
                Exception("java.net.UnknownHostException: wauzvnboblhmqgwudhiz.supabase.co")
            )
        )
        assertTrue(
            NetErrorLogic.isNetworkError(
                Exception("Temporary failure in name resolution")
            )
        )
        assertTrue(
            NetErrorLogic.isNetworkError(
                Exception("failed to connect to /185.60.216.35:443")
            )
        )
    }

    @Test
    fun wrappedIoCauseIsNetwork() {
        // §59.23: an engine wrapper that keeps the cause even when
        // its own message says nothing transport-shaped.
        val wrapped = IllegalStateException(
            "engine failure", IOException("socket closed")
        )
        assertTrue(NetErrorLogic.isNetworkError(wrapped))
        val ssl = RuntimeException(
            "engine failure",
            javax.net.ssl.SSLHandshakeException("bad certificate")
        )
        assertTrue(NetErrorLogic.isNetworkError(ssl))
    }

    @Test
    fun otherFailuresAreNotNetwork() {
        assertFalse(NetErrorLogic.isNetworkError(IllegalStateException("bad state")))
        assertFalse(NetErrorLogic.isNetworkError(Exception("duplicate key value violates unique constraint")))
        assertFalse(NetErrorLogic.isNetworkError(Exception()))
    }

    @Test
    fun rawMessageLowercasesAndToleratesNull() {
        assertEquals("abc def", NetErrorLogic.rawMessage(Exception("ABC Def")))
        assertEquals("", NetErrorLogic.rawMessage(Exception()))
    }
}
