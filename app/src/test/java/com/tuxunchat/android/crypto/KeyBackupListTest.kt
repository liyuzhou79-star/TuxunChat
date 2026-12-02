package com.tuxunchat.android.crypto

import com.goterl.lazysodium.LazySodiumJava
import com.goterl.lazysodium.SodiumJava
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §75.1/§75.10: the backup column's list form — legacy parsing,
 * upsert discipline, and the full code-restore round trip through
 * the real KeyBackup + KeyRecovery primitives.
 */
class KeyBackupListTest {

    private val sodium = LazySodiumJava(SodiumJava()).sodium
    private val recovery = KeyRecovery(sodium)

    private fun keyPair(): IdentityKeyPair {
        val pk = ByteArray(32)
        val sk = ByteArray(32)
        assertEquals(0, sodium.crypto_box_keypair(pk, sk))
        return IdentityKeyPair(pk, sk)
    }

    @Test
    fun legacyBareBlobParsesAsOneMetadataLessEntry() {
        val entries = KeyBackupList.parse("TCKB1:whatever")
        assertEquals(1, entries.size)
        assertNull(entries[0].pub)
        assertNull(entries[0].tag)
        assertEquals("TCKB1:whatever", entries[0].blob)
    }

    @Test
    fun emptyAndGarbageParseEmpty() {
        assertTrue(KeyBackupList.parse(null).isEmpty())
        assertTrue(KeyBackupList.parse("").isEmpty())
        assertTrue(KeyBackupList.parse("TCKL1:{not json").isEmpty())
    }

    @Test
    fun serializeParseRoundTrips() {
        val entries = listOf(
            KeyBackupList.Entry(pub = "pubA", tag = "tagA", blob = "blobA"),
            KeyBackupList.Entry(pub = "pubB", tag = "tagB", blob = "blobB")
        )
        val parsed = KeyBackupList.parse(KeyBackupList.serialize(entries))
        assertEquals(entries, parsed)
        assertTrue(KeyBackupList.isListForm(KeyBackupList.serialize(entries)))
    }

    @Test
    fun upsertReplacesSameEraAndKeepsOthers() {
        val start = listOf(
            KeyBackupList.Entry(pub = "pubA", tag = "tagA", blob = "old"),
            KeyBackupList.Entry(pub = "pubB", tag = "tagB", blob = "keep")
        )
        val next = KeyBackupList.upsert(
            start,
            KeyBackupList.Entry(pub = "pubA", tag = "tagA2", blob = "new"),
            keepPub = "pubA"
        )
        assertEquals(2, next.size)
        assertEquals("new", KeyBackupList.findByPub(next, "pubA")?.blob)
        assertEquals("keep", KeyBackupList.findByPub(next, "pubB")?.blob)
        assertNull(KeyBackupList.findByTag(next, "tagA"))
        assertEquals("new", KeyBackupList.findByTag(next, "tagA2")?.blob)
    }

    @Test
    fun upsertCapsAtMaxAndNeverDropsTheKeptEra() {
        var entries = emptyList<KeyBackupList.Entry>()
        for (i in 0 until KeyBackupList.MAX_ENTRIES + 3) {
            entries = KeyBackupList.upsert(
                entries,
                KeyBackupList.Entry(pub = "pub$i", tag = "tag$i", blob = "blob$i"),
                keepPub = "pub0"
            )
        }
        assertEquals(KeyBackupList.MAX_ENTRIES, entries.size)
        assertNotNull(KeyBackupList.findByPub(entries, "pub0"))
    }

    @Test
    fun codeRestoreRoundTripThroughTheList() {
        // Era 1 key sealed under its code, era 2 under its own;
        // each code must find and open exactly its own era.
        val era1 = keyPair()
        val era2 = keyPair()
        val code1 = AccountCodeLogic.generate()
        val code2 = AccountCodeLogic.generate()
        var entries = emptyList<KeyBackupList.Entry>()
        entries = KeyBackupList.upsert(
            entries,
            KeyBackupList.Entry(
                pub = era1.publicKeyBase64,
                tag = AccountCodeLogic.tag(code1),
                blob = KeyBackup.encrypt(era1.secretKey, code1)
            ),
            keepPub = era1.publicKeyBase64
        )
        entries = KeyBackupList.upsert(
            entries,
            KeyBackupList.Entry(
                pub = era2.publicKeyBase64,
                tag = AccountCodeLogic.tag(code2),
                blob = KeyBackup.encrypt(era2.secretKey, code2)
            ),
            keepPub = era2.publicKeyBase64
        )
        val stored = KeyBackupList.serialize(entries)
        val parsed = KeyBackupList.parse(stored)

        val hit1 = KeyBackupList.findByTag(parsed, AccountCodeLogic.tag(code1))
        assertNotNull(hit1)
        val restored1 = recovery.restore(hit1!!.blob, code1, era1.publicKeyBase64)
        assertNotNull(restored1)
        assertEquals(era1.publicKeyBase64, restored1!!.publicKeyBase64)

        // The other era's code must not open this blob.
        assertNull(recovery.restore(hit1.blob, code2, era1.publicKeyBase64))
        // A code with no entry finds nothing.
        assertNull(
            KeyBackupList.findByTag(
                parsed, AccountCodeLogic.tag(AccountCodeLogic.generate())
            )
        )
    }
}
