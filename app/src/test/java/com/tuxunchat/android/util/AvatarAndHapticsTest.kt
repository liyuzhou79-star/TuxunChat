package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AvatarAndHapticsTest {

    @Test
    fun initial_prefersDisplayName() {
        assertEquals("龙", AvatarStyle.initial("龙", "someone"))
        assertEquals("A", AvatarStyle.initial("", "alice"))
        assertEquals("?", AvatarStyle.initial("", ""))
        assertEquals("B", AvatarStyle.initial("  bob ", "alice"))
    }

    @Test
    fun colorIndex_stableAndInRange() {
        val a = AvatarStyle.colorIndex("tuxun", 6)
        val b = AvatarStyle.colorIndex("TUXUN", 6)
        assertEquals(a, b)
        assertTrue(a in 0 until 6)
        assertTrue(AvatarStyle.colorIndex("someone-else", 4) in 0 until 4)
    }

    @Test
    fun hapticPatterns_matchDesignCard() {
        assertTrue(HapticPatterns.patternFor(HapticLevel.L1).contentEquals(longArrayOf(0, 10)))
        assertTrue(
            HapticPatterns.patternFor(HapticLevel.L2)
                .contentEquals(longArrayOf(0, 15, 40, 10))
        )
        assertTrue(HapticPatterns.patternFor(HapticLevel.L3).contentEquals(longArrayOf(0, 25)))
        val l4 = HapticPatterns.patternFor(HapticLevel.L4)
        // Three short pulses: on-segments at odd indices 1, 3, 5.
        assertEquals(6, l4.size)
        assertTrue(l4[1] > 0 && l4[3] > 0 && l4[5] > 0)
    }
}
