package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * §68 F1 (v2.3.11): the shared write-error ruler. The table pins
 * the priority order — a server code is hard evidence and
 * outranks the transport guess — and the boundary between a
 * genuine schema gap (SCHEMA_MISSING) and a missing GRANT
 * (PERMISSION_DENIED), the two causes the old per-repository
 * copies kept conflating into one "not ready" state.
 */
class WriteErrorLogicTest {

    @Test
    fun permissionDeniedByCode() {
        assertEquals(
            WriteErrorKind.PERMISSION_DENIED,
            WriteErrorLogic.kind("42501", "permission denied for table statuses", false)
        )
    }

    @Test
    fun permissionDeniedByText() {
        assertEquals(
            WriteErrorKind.PERMISSION_DENIED,
            WriteErrorLogic.kind(null, "Permission denied for relation", false)
        )
    }

    @Test
    fun permissionDeniedOutranksNetworkGuess() {
        // A 42501 wrapped in a flaky-connection failure is still
        // a 42501: code evidence beats the transport guess.
        assertEquals(
            WriteErrorKind.PERMISSION_DENIED,
            WriteErrorLogic.kind("42501", "permission denied", isNetwork = true)
        )
    }

    @Test
    fun schemaMissingByCodeAndText() {
        assertEquals(
            WriteErrorKind.SCHEMA_MISSING,
            WriteErrorLogic.kind("42P01", "relation \"x\" does not exist", false)
        )
        assertEquals(
            WriteErrorKind.SCHEMA_MISSING,
            WriteErrorLogic.kind("PGRST205", "table not found in schema cache", false)
        )
    }

    @Test
    fun networkWhenFlagged() {
        assertEquals(
            WriteErrorKind.NETWORK,
            WriteErrorLogic.kind(null, "something wrapped", isNetwork = true)
        )
    }

    @Test
    fun refusedByConstraintCodeAndPolicyText() {
        assertEquals(
            WriteErrorKind.REFUSED,
            WriteErrorLogic.kind("23505", "duplicate key value", false)
        )
        assertEquals(
            WriteErrorKind.REFUSED,
            WriteErrorLogic.kind("23514", "check constraint violated", false)
        )
        assertEquals(
            WriteErrorKind.REFUSED,
            WriteErrorLogic.kind(null, "new row violates row-level security policy", false)
        )
    }

    @Test
    fun unknownOtherwise() {
        assertEquals(
            WriteErrorKind.UNKNOWN,
            WriteErrorLogic.kind(null, "totally unexpected", false)
        )
        assertEquals(
            WriteErrorKind.UNKNOWN,
            WriteErrorLogic.kind("XX000", "internal error", false)
        )
    }
}
