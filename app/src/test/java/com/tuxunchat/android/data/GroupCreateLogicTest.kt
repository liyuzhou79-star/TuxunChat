package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §83: a failed group creation must explain itself — the
 * explanation follows the WriteErrorKind one-to-one (REFUSED
 * in particular must not collapse into the generic line), and
 * the diagnostic detail prefers the server's error code, then
 * the exception's own message, then a dash.
 */
class GroupCreateLogicTest {

    @Test
    fun everyKindHasItsOwnExplanation() {
        assertEquals(
            GroupCreateLogic.Explanation.PERMISSION,
            GroupCreateLogic.explanationOf(WriteErrorKind.PERMISSION_DENIED)
        )
        assertEquals(
            GroupCreateLogic.Explanation.NEEDS_UPGRADE,
            GroupCreateLogic.explanationOf(WriteErrorKind.SCHEMA_MISSING)
        )
        assertEquals(
            GroupCreateLogic.Explanation.NETWORK,
            GroupCreateLogic.explanationOf(WriteErrorKind.NETWORK)
        )
        assertEquals(
            GroupCreateLogic.Explanation.REFUSED,
            GroupCreateLogic.explanationOf(WriteErrorKind.REFUSED)
        )
        assertEquals(
            GroupCreateLogic.Explanation.UNKNOWN,
            GroupCreateLogic.explanationOf(WriteErrorKind.UNKNOWN)
        )
    }

    @Test
    fun serverCodeWinsAsDetail() {
        assertEquals(
            "23503",
            GroupCreateLogic.detailOf("23503", "foreign key violation text")
        )
    }

    @Test
    fun exceptionMessageIsTheFallbackDetail() {
        assertEquals(
            "crypto_box_easy(group key wrap) failed",
            GroupCreateLogic.detailOf(null, "crypto_box_easy(group key wrap) failed")
        )
        assertEquals(
            "boom",
            GroupCreateLogic.detailOf("  ", "  boom  ")
        )
    }

    @Test
    fun botJoinBlockedWordIsRecognised() {
        // §172.1: the schema-v32 join guard raise, as
        // PostgREST surfaces it in the error text.
        assertTrue(
            GroupCreateLogic.isBotJoinBlocked("txbot: bot_join_blocked")
        )
        assertTrue(
            GroupCreateLogic.isBotJoinBlocked(
                "{\"code\":\"P0001\",\"message\":\"txbot: bot_join_blocked\"}"
            )
        )
        assertTrue(
            GroupCreateLogic.isBotJoinBlocked("TXBOT: BOT_JOIN_BLOCKED")
        )
    }

    @Test
    fun otherRefusalsAreNotBotJoinBlocked() {
        assertFalse(GroupCreateLogic.isBotJoinBlocked(null))
        assertFalse(GroupCreateLogic.isBotJoinBlocked(""))
        assertFalse(
            GroupCreateLogic.isBotJoinBlocked(
                "new row violates row-level security policy"
            )
        )
        assertFalse(
            GroupCreateLogic.isBotJoinBlocked("txbot: bound_other")
        )
    }

    @Test
    fun noDetailAtAllShowsADash() {
        assertEquals("—", GroupCreateLogic.detailOf(null, null))
        assertEquals("—", GroupCreateLogic.detailOf("", "   "))
    }
}
