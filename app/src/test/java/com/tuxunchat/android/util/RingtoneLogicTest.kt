package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §38.4 fallback rules: the incoming ringtone is the custom choice
 * only while it is stored AND still resolves; every other state
 * falls back to the system default instead of going silent.
 */
class RingtoneLogicTest {

    @Test
    fun nothingStoredMeansDefault() {
        assertNull(RingtoneLogic.effectiveCustomUri(null, storedResolvable = true))
        assertNull(RingtoneLogic.effectiveCustomUri(null, storedResolvable = false))
        assertFalse(RingtoneLogic.hasCustomChoice(null))
    }

    @Test
    fun blankStoredMeansDefault() {
        assertNull(RingtoneLogic.effectiveCustomUri("", storedResolvable = true))
        assertNull(RingtoneLogic.effectiveCustomUri("   ", storedResolvable = true))
        assertFalse(RingtoneLogic.hasCustomChoice("  "))
    }

    @Test
    fun storedAndResolvablePlaysCustom() {
        val uri = "content://media/internal/audio/media/42"
        assertEquals(uri, RingtoneLogic.effectiveCustomUri(uri, storedResolvable = true))
        assertTrue(RingtoneLogic.hasCustomChoice(uri))
    }

    @Test
    fun storedButGoneFallsBackToDefault() {
        // The file was deleted / the grant revoked: resolvable=false
        // must degrade to default (null), never keep the dead URI.
        val uri = "content://media/internal/audio/media/42"
        assertNull(RingtoneLogic.effectiveCustomUri(uri, storedResolvable = false))
        // The choice itself is still on record, so the settings row
        // keeps offering "restore default".
        assertTrue(RingtoneLogic.hasCustomChoice(uri))
    }

    @Test
    fun storedValueIsTrimmed() {
        val uri = "content://media/internal/audio/media/42"
        assertEquals(uri, RingtoneLogic.effectiveCustomUri("  $uri  ", storedResolvable = true))
        assertEquals(uri, RingtoneLogic.storedOrNull(" $uri "))
    }

    @Test
    fun pickerDefaultSelectionIsRecognized() {
        val def = "content://settings/system/ringtone"
        assertTrue(RingtoneLogic.isDefaultUri(def, def))
        assertFalse(RingtoneLogic.isDefaultUri("content://media/x", def))
        assertFalse(RingtoneLogic.isDefaultUri(null, def))
        assertFalse(RingtoneLogic.isDefaultUri(def, null))
    }
}
