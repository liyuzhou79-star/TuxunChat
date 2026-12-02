package com.tuxunchat.android.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** §52 F2: intent-extra ids must be plausible before they navigate. */
class IntentIdsTest {

    @Test
    fun uuidShapesPass() {
        assertTrue(IntentIds.isPlausibleId("3f9c1e2a-44b1-4e8f-9a01-0123456789ab"))
        assertTrue(IntentIds.isPlausibleId("abc123"))
        assertTrue(IntentIds.isPlausibleId("a_b-C9"))
    }

    @Test
    fun routeSeparatorsAndJunkAreRejected() {
        assertFalse(IntentIds.isPlausibleId("chat/123"))
        assertFalse(IntentIds.isPlausibleId("../settings"))
        assertFalse(IntentIds.isPlausibleId("a b"))
        assertFalse(IntentIds.isPlausibleId("a?x=1"))
        assertFalse(IntentIds.isPlausibleId("用户123"))
    }

    @Test
    fun emptyNullAndOverlongAreRejected() {
        assertFalse(IntentIds.isPlausibleId(null))
        assertFalse(IntentIds.isPlausibleId(""))
        assertFalse(IntentIds.isPlausibleId("a".repeat(65)))
        assertTrue(IntentIds.isPlausibleId("a".repeat(64)))
    }
}
