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
