package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * §74.9: the unopenable-message copy is classified by what this
 * device can determine — never by a blanket guess at the peer.
 */
class UndecryptableLogicTest {

    private val born = 1_700_000_000_000L

    @Test
    fun messageOlderThanMyKeyBirth_isMyKeyChanged_bothDirections() {
        // The twin-package shape: this device minted a key at
        // login; everything sealed before that — incoming AND my
        // own messages from the other install — is my rotation.
        assertEquals(
            UndecryptableLogic.Cause.MY_KEY_CHANGED,
            UndecryptableLogic.cause(mine = false, messageCreatedMs = born - 1, myKeyBornMs = born)
        )
        assertEquals(
            UndecryptableLogic.Cause.MY_KEY_CHANGED,
            UndecryptableLogic.cause(mine = true, messageCreatedMs = born - 60_000, myKeyBornMs = born)
        )
    }

    @Test
    fun noBirthStamp_neverBlamesMyKey() {
        // Restored (original) keys and legacy installs carry 0:
        // even an ancient message must not be blamed on this
        // device's key.
        assertEquals(
            UndecryptableLogic.Cause.PEER_KEY_CHANGED,
            UndecryptableLogic.cause(mine = false, messageCreatedMs = 1L, myKeyBornMs = 0L)
        )
        assertEquals(
            UndecryptableLogic.Cause.UNKNOWN,
            UndecryptableLogic.cause(mine = true, messageCreatedMs = 1L, myKeyBornMs = 0L)
        )
    }

    @Test
    fun incomingAfterMyKeyBirth_keepsPeerWording() {
        assertEquals(
            UndecryptableLogic.Cause.PEER_KEY_CHANGED,
            UndecryptableLogic.cause(mine = false, messageCreatedMs = born + 1, myKeyBornMs = born)
        )
    }

    @Test
    fun ownMessageAfterMyKeyBirth_isNeutral_notPeerBlame() {
        // My own message failing under a key born before it cannot
        // be laid on the peer from local evidence alone.
        assertEquals(
            UndecryptableLogic.Cause.UNKNOWN,
            UndecryptableLogic.cause(mine = true, messageCreatedMs = born + 1, myKeyBornMs = born)
        )
    }

    @Test
    fun messageExactlyAtBirth_isNotMyRotation() {
        assertEquals(
            UndecryptableLogic.Cause.PEER_KEY_CHANGED,
            UndecryptableLogic.cause(mine = false, messageCreatedMs = born, myKeyBornMs = born)
        )
    }
}
