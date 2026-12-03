package com.tuxunchat.android

import com.tuxunchat.android.data.AuthLandingLogic
import com.tuxunchat.android.data.SessionHealthLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** §59.21: snapshot throttling, expiry classification, auth landing machine. */
class SessionHealthLogicTest {

    // ---- snapshot throttle ----

    @Test
    fun sameRefreshTokenSkipsTheWrite() {
        assertFalse(SessionHealthLogic.shouldPersistSnapshot("rt-1", "rt-1"))
    }

    @Test
    fun rotatedRefreshTokenWrites() {
        assertTrue(SessionHealthLogic.shouldPersistSnapshot("rt-1", "rt-2"))
    }

    @Test
    fun unreadableOrMissingStoredSnapshotWrites() {
        assertTrue(SessionHealthLogic.shouldPersistSnapshot(null, "rt-2"))
        assertTrue(SessionHealthLogic.shouldPersistSnapshot("", "rt-2"))
    }

    @Test
    fun noNewTokenNeverWrites() {
        assertFalse(SessionHealthLogic.shouldPersistSnapshot("rt-1", null))
        assertFalse(SessionHealthLogic.shouldPersistSnapshot("rt-1", ""))
    }

    // ---- failure classification ----

    @Test
    fun networkFailureIsNeverExpired() {
        assertEquals(
            SessionHealthLogic.FailureKind.NETWORK,
            SessionHealthLogic.classifyFailure(
                isNetwork = true, errorCode = null, description = null, statusCode = null
            )
        )
        // Even a rejection-looking payload loses to a network shape:
        // a request that never reached the server proves nothing.
        assertEquals(
            SessionHealthLogic.FailureKind.NETWORK,
            SessionHealthLogic.classifyFailure(
                isNetwork = true,
                errorCode = "refresh_token_not_found",
                description = null,
                statusCode = 400
            )
        )
    }

    @Test
    fun serverRejectionCodesMarkExpired() {
        for (code in listOf(
            "refresh_token_not_found", "refresh_token_already_used",
            "invalid_refresh_token", "session_not_found", "invalid_grant"
        )) {
            assertEquals(
                code,
                SessionHealthLogic.FailureKind.REJECTED,
                SessionHealthLogic.classifyFailure(
                    isNetwork = false, errorCode = code, description = null, statusCode = null
                )
            )
        }
    }

    @Test
    fun rejectionDescriptionsMarkExpired() {
        assertEquals(
            SessionHealthLogic.FailureKind.REJECTED,
            SessionHealthLogic.classifyFailure(
                isNetwork = false, errorCode = null,
                description = "Invalid Refresh Token: Refresh Token Not Found",
                statusCode = null
            )
        )
        assertEquals(
            SessionHealthLogic.FailureKind.REJECTED,
            SessionHealthLogic.classifyFailure(
                isNetwork = false, errorCode = null,
                description = "Session from session_id claim in JWT does not exist",
                statusCode = null
            )
        )
    }

    @Test
    fun bare400InRefreshContextIsRejection() {
        assertEquals(
            SessionHealthLogic.FailureKind.REJECTED,
            SessionHealthLogic.classifyFailure(
                isNetwork = false, errorCode = null, description = "bad request", statusCode = 400
            )
        )
    }

    @Test
    fun serverErrorsStayUnknownAndUnmarked() {
        assertEquals(
            SessionHealthLogic.FailureKind.UNKNOWN,
            SessionHealthLogic.classifyFailure(
                isNetwork = false, errorCode = "internal", description = "boom", statusCode = 500
            )
        )
        assertEquals(
            SessionHealthLogic.FailureKind.UNKNOWN,
            SessionHealthLogic.classifyFailure(
                isNetwork = false, errorCode = null, description = null, statusCode = null
            )
        )
    }

    // ---- auth landing machine (task B) ----

    @Test
    fun landingStartsOnTheForm() {
        assertEquals(AuthLandingLogic.View.FORM, AuthLandingLogic.initialView())
    }

    @Test
    fun accountsEntryNeedsAccounts() {
        assertFalse(AuthLandingLogic.accountsEntryVisible(0))
        assertTrue(AuthLandingLogic.accountsEntryVisible(1))
        assertTrue(AuthLandingLogic.accountsEntryVisible(3))
    }

    @Test
    fun backFromAccountsReturnsToForm() {
        assertEquals(
            AuthLandingLogic.BackAction.SHOW_FORM,
            AuthLandingLogic.onBack(AuthLandingLogic.View.ACCOUNTS, false, 2)
        )
    }

    @Test
    fun backFromPrefilledFormGoesToAccountsNotOut() {
        assertEquals(
            AuthLandingLogic.BackAction.SHOW_ACCOUNTS,
            AuthLandingLogic.onBack(AuthLandingLogic.View.FORM, true, 2)
        )
    }

    @Test
    fun backOnPlainFormIsTheSystemDefault() {
        assertEquals(
            AuthLandingLogic.BackAction.SYSTEM,
            AuthLandingLogic.onBack(AuthLandingLogic.View.FORM, false, 2)
        )
        assertEquals(
            AuthLandingLogic.BackAction.SYSTEM,
            AuthLandingLogic.onBack(AuthLandingLogic.View.FORM, true, 0)
        )
    }

    // ---- snapshot ownership (§118.7) ----

    @Test
    fun snapshotUidFollowsSessionWhenBindingIsNull() {
        assertEquals("uid-1", SessionHealthLogic.snapshotUid("uid-1", null))
    }

    @Test
    fun snapshotUidWhenBothAgree() {
        assertEquals("uid-1", SessionHealthLogic.snapshotUid("uid-1", "uid-1"))
    }

    @Test
    fun snapshotUidIsNullWithoutASessionUid() {
        assertEquals(null, SessionHealthLogic.snapshotUid(null, "uid-2"))
        assertEquals(null, SessionHealthLogic.snapshotUid("", "uid-2"))
    }

    @Test
    fun snapshotUidFollowsSessionWhenBindingDiffers() {
        // Falling back to the binding would write one account's
        // token under another account's row.
        assertEquals("uid-1", SessionHealthLogic.snapshotUid("uid-1", "uid-2"))
    }
}
