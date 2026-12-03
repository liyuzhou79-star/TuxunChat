package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** §118.1: draggable unread badge — clear distance and shrink. */
class DragBadgeLogicTest {

    @Test
    fun withinThresholdDoesNotClear() {
        assertFalse(DragBadgeLogic.shouldClear(0f))
        assertFalse(DragBadgeLogic.shouldClear(72f))
    }

    @Test
    fun pastThresholdClears() {
        assertTrue(DragBadgeLogic.shouldClear(73f))
        assertTrue(DragBadgeLogic.shouldClear(200f))
    }

    @Test
    fun scaleAtRestIsOne() {
        assertEquals(1f, DragBadgeLogic.scaleFor(0f), 0.001f)
    }

    @Test
    fun scaleAtClearDistanceIsMin() {
        assertEquals(0.65f, DragBadgeLogic.scaleFor(72f), 0.001f)
        assertEquals(0.65f, DragBadgeLogic.scaleFor(100f), 0.001f)
    }
}
