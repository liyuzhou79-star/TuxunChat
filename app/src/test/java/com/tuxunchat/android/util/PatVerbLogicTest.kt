package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The double-tap-avatar verb templates (§76.5). */
class PatVerbLogicTest {

    @Test
    fun templates_areTheFiveAgreedVerbs() {
        assertEquals(
            listOf("pat", "hug", "poke", "pinch", "look"),
            PatVerbLogic.KEYS
        )
        assertEquals("pat", PatVerbLogic.DEFAULT)
    }

    @Test
    fun normalize_knownVerbsPass_unknownFallsBack() {
        assertEquals("hug", PatVerbLogic.normalize("hug"))
        assertEquals("poke", PatVerbLogic.normalize(" POKE "))
        assertEquals("pat", PatVerbLogic.normalize("kick"))
        assertEquals("pat", PatVerbLogic.normalize(null))
        assertEquals("pat", PatVerbLogic.normalize(""))
        assertEquals("pat", PatVerbLogic.normalize("   "))
    }

    @Test
    fun isKnown_distinguishesRealVerbsFromFallback() {
        assertTrue(PatVerbLogic.isKnown("look"))
        assertFalse(PatVerbLogic.isKnown("kick"))
        assertFalse(PatVerbLogic.isKnown(null))
    }
}
