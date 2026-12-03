package com.tuxunchat.android.crypto

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyBackupSyncLogicTest {

    @Test
    fun tagPresent_noReupload() {
        assertFalse(
            KeyBackupSyncLogic.shouldReupload(
                "tag-current",
                listOf("tag-old", "tag-current")
            )
        )
    }

    @Test
    fun tagMissing_reupload() {
        assertTrue(
            KeyBackupSyncLogic.shouldReupload(
                "tag-current",
                listOf("tag-old")
            )
        )
    }

    @Test
    fun noLocalCode_noReupload() {
        assertFalse(KeyBackupSyncLogic.shouldReupload(null, listOf("tag-old")))
        assertFalse(KeyBackupSyncLogic.shouldReupload(null, emptyList()))
    }

    @Test
    fun emptyServerList_reupload() {
        assertTrue(KeyBackupSyncLogic.shouldReupload("tag-current", emptyList()))
    }

    @Test
    fun legacyNullTag_neverMatches() {
        assertTrue(
            KeyBackupSyncLogic.shouldReupload(
                "tag-current",
                listOf(null, null)
            )
        )
        assertFalse(
            KeyBackupSyncLogic.shouldReupload(
                "tag-current",
                listOf(null, "tag-current")
            )
        )
    }
}
