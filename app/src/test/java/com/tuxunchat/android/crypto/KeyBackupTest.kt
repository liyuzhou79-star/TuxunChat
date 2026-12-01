package com.tuxunchat.android.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyBackupTest {

    private val secret = ByteArray(32) { (it * 7 + 3).toByte() }

    @Test
    fun roundtrip_recoversSecret() {
        val blob = KeyBackup.encrypt(secret, "correct horse battery")
        val back = KeyBackup.decrypt(blob, "correct horse battery")
        assertArrayEquals(secret, back)
    }

    @Test
    fun wrongPassword_fails() {
        val blob = KeyBackup.encrypt(secret, "right-password")
        assertNull(KeyBackup.decrypt(blob, "wrong-password"))
    }

    @Test
    fun corruptBlob_fails() {
        assertNull(KeyBackup.decrypt("not a blob at all", "whatever1"))
        assertNull(KeyBackup.decrypt("", "whatever1"))
        val blob = KeyBackup.encrypt(secret, "pw123456")
        val tampered = blob.dropLast(4) + "AAAA"
        assertNull(KeyBackup.decrypt(tampered, "pw123456"))
    }

    @Test
    fun samePassword_twiceProducesDifferentBlobs() {
        val a = KeyBackup.encrypt(secret, "pw123456")
        val b = KeyBackup.encrypt(secret, "pw123456")
        assertNotEquals(a, b) // random salt + iv each time
        assertArrayEquals(secret, KeyBackup.decrypt(a, "pw123456"))
        assertArrayEquals(secret, KeyBackup.decrypt(b, "pw123456"))
    }

    @Test
    fun emptyPassword_rejected() {
        var threw = false
        try {
            KeyBackup.encrypt(secret, "")
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)
        val blob = KeyBackup.encrypt(secret, "pw123456")
        assertNull(KeyBackup.decrypt(blob, ""))
    }
}
