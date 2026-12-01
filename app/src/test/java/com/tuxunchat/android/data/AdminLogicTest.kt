package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * U4 regression (§30.2): the admin check must keep "not an admin"
 * and "the check failed" apart — the old code collapsed every
 * failure into false and the admin entry flickered out.
 */
class AdminLogicTest {

    @Test
    fun rawResultsMapToStates() {
        assertEquals(AdminCheck.Admin, AdminLogic.fromRawResult("true"))
        assertEquals(AdminCheck.Admin, AdminLogic.fromRawResult("\"true\""))
        assertEquals(AdminCheck.Admin, AdminLogic.fromRawResult(" true "))
        assertEquals(AdminCheck.NotAdmin, AdminLogic.fromRawResult("false"))
        assertEquals(AdminCheck.NotAdmin, AdminLogic.fromRawResult("\"false\""))
    }

    @Test
    fun undecodableResultsAreFailuresNotNotAdmin() {
        val garbage = AdminLogic.fromRawResult("null")
        assertTrue(garbage is AdminCheck.Failed)
        val empty = AdminLogic.fromRawResult("")
        assertTrue(empty is AdminCheck.Failed)
    }

    @Test
    fun classifyMissingFunctionAsNeedsUpgrade() {
        assertEquals(
            AdminFailureKind.NEEDS_UPGRADE,
            AdminLogic.classifyError(
                "PGRST202",
                "Could not find the function public.is_app_admin",
                isNetwork = false
            )
        )
        assertEquals(
            AdminFailureKind.NEEDS_UPGRADE,
            AdminLogic.classifyError(null, "schema cache miss", false)
        )
    }

    @Test
    fun classifyDeniedSeparately() {
        assertEquals(
            AdminFailureKind.DENIED,
            AdminLogic.classifyError("42501", "permission denied", false)
        )
        assertEquals(
            AdminFailureKind.DENIED,
            AdminLogic.classifyError(null, "not an app admin", false)
        )
    }

    @Test
    fun classifyNetworkAndUnknown() {
        assertEquals(
            AdminFailureKind.NETWORK,
            AdminLogic.classifyError(null, "timeout", isNetwork = true)
        )
        assertEquals(
            AdminFailureKind.UNKNOWN,
            AdminLogic.classifyError("XX000", "something else", isNetwork = false)
        )
    }

    @Test
    fun needsUpgradeBeatsNetwork() {
        // A missing-function error stays NEEDS_UPGRADE even when the
        // caller also flagged a network problem: the fix is the
        // schema, not the retry button.
        assertEquals(
            AdminFailureKind.NEEDS_UPGRADE,
            AdminLogic.classifyError("PGRST202", "", isNetwork = true)
        )
    }
}
