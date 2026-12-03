package com.tuxunchat.android.data

import com.goterl.lazysodium.LazySodiumJava
import com.goterl.lazysodium.SodiumJava
import com.tuxunchat.android.crypto.MessageCrypto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class ChatStorageLogicTest {

    private val sodium = LazySodiumJava(SodiumJava()).sodium
    private val crypto = MessageCrypto(sodium)

    private fun keyPair(): Pair<ByteArray, ByteArray> {
        val pk = ByteArray(32)
        val sk = ByteArray(32)
        sodium.crypto_box_keypair(pk, sk)
        return pk to sk
    }

    private val alice = keyPair()
    private val bob = keyPair()
    private val groupKey = ByteArray(32) { (it * 7 + 1).toByte() }

    private fun dm(
        id: String,
        ciphertext: String,
        createdMs: Long,
        senderId: String = "me",
        recipientId: String = "peerA"
    ) = LocalMessage(
        id = id,
        senderId = senderId,
        recipientId = recipientId,
        msgType = MessageRow.TYPE_IMAGE,
        ciphertext = ciphertext,
        createdAt = "",
        createdMs = createdMs
    )

    private fun group(
        id: String,
        groupId: String,
        ciphertext: String,
        createdMs: Long
    ) = LocalGroupMessage(
        id = id,
        groupId = groupId,
        senderId = "me",
        msgType = MessageRow.TYPE_IMAGE,
        ciphertext = ciphertext,
        createdAt = "",
        createdMs = createdMs
    )

    private fun imgPayload(path: String) =
        crypto.encryptImage(ByteArray(4), path, alice.second, bob.first).payload

    private fun voicePayload(path: String) =
        crypto.encryptVoice(ByteArray(4), path, 5, alice.second, bob.first).payload

    private fun videoPayload(videoPath: String, thumbPath: String) =
        crypto.encryptVideo(
            ByteArray(4), ByteArray(4), videoPath, thumbPath, 5,
            alice.second, bob.first
        ).payload

    private fun stickerPayload(path: String) =
        crypto.encryptSticker(ByteArray(4), path, alice.second, bob.first).payload

    private fun groupImgPayload(path: String) =
        crypto.encryptGroupImage(ByteArray(4), path, groupKey, 1).payload

    @Test
    fun image_countsTowardsDmPeer() {
        val rows = ChatStorageLogic.attribute(
            dmMessages = listOf(dm("m1", imgPayload("chat-images/a1.bin"), 1000)),
            groupMessages = emptyList(),
            myId = "me",
            cacheFiles = mapOf("a1.bin" to 1200L),
            crypto = crypto
        )
        assertEquals(1, rows.size)
        assertEquals("dm:peerA", rows[0].key)
        assertEquals(1200L, rows[0].imageBytes)
        assertEquals(1200L, rows[0].totalBytes)
        assertEquals(setOf("a1.bin"), rows[0].files)
    }

    @Test
    fun video_countsBothPaths() {
        val rows = ChatStorageLogic.attribute(
            dmMessages = listOf(dm("m1", videoPayload("chat-images/v1.bin", "chat-images/t1.bin"), 1000)),
            groupMessages = emptyList(),
            myId = "me",
            cacheFiles = mapOf("v1.bin" to 5000L, "t1.bin" to 300L),
            crypto = crypto
        )
        assertEquals(1, rows.size)
        assertEquals(5300L, rows[0].videoBytes)
        assertEquals(0L, rows[0].imageBytes)
        assertEquals(setOf("v1.bin", "t1.bin"), rows[0].files)
    }

    @Test
    fun voice_and_sticker_kinds() {
        val rows = ChatStorageLogic.attribute(
            dmMessages = listOf(dm("m1", voicePayload("chat-images/au1.bin"), 1000)),
            groupMessages = listOf(group("g1", "grp1", crypto.encryptGroupSticker(ByteArray(4), "chat-images/s1.bin", groupKey, 1).payload, 1000)),
            myId = "me",
            cacheFiles = mapOf("au1.bin" to 800L, "s1.bin" to 400L),
            crypto = crypto
        )
        assertEquals(2, rows.size)
        val dmRow = rows.single { it.key == "dm:peerA" }
        val groupRow = rows.single { it.key == "group:grp1" }
        assertEquals(800L, dmRow.voiceBytes)
        assertEquals(400L, groupRow.stickerBytes)
        assertEquals(0L, groupRow.imageBytes)
    }

    @Test
    fun sharedFile_countsOnceForEarliest() {
        // Same bucket path forwarded from peerA's chat into peerB's:
        // the file belongs to the conversation that referenced it first.
        val rows = ChatStorageLogic.attribute(
            dmMessages = listOf(
                dm("m1", imgPayload("chat-images/shared.bin"), 2000, recipientId = "peerB"),
                dm("m2", imgPayload("chat-images/shared.bin"), 1000, recipientId = "peerA")
            ),
            groupMessages = emptyList(),
            myId = "me",
            cacheFiles = mapOf("shared.bin" to 900L),
            crypto = crypto
        )
        assertEquals(1, rows.size)
        assertEquals("dm:peerA", rows[0].key)
        assertEquals(900L, rows[0].totalBytes)
    }

    @Test
    fun notDownloaded_countsNothing() {
        val rows = ChatStorageLogic.attribute(
            dmMessages = listOf(dm("m1", imgPayload("chat-images/nope.bin"), 1000)),
            groupMessages = emptyList(),
            myId = "me",
            cacheFiles = emptyMap(),
            crypto = crypto
        )
        assertTrue(rows.isEmpty())
    }

    @Test
    fun textAndCorrupt_skipped() {
        val textRow = dm("m1", "v1:AAAA:BBBB", 1000).copy(msgType = MessageRow.TYPE_TEXT)
        val corruptRow = dm("m2", "img1:not-base64:also-bad", 1001)
        val rows = ChatStorageLogic.attribute(
            dmMessages = listOf(textRow, corruptRow),
            groupMessages = listOf(group("g1", "grp1", "gimg1:0", 1002)),
            myId = "me",
            cacheFiles = mapOf("x.bin" to 100L),
            crypto = crypto
        )
        assertTrue(rows.isEmpty())
    }

    @Test
    fun rows_sortedLargestFirst_zeroByteAbsent() {
        val rows = ChatStorageLogic.attribute(
            dmMessages = listOf(
                dm("m1", imgPayload("chat-images/small.bin"), 1000, recipientId = "peerA"),
                dm("m2", imgPayload("chat-images/big.bin"), 1000, recipientId = "peerB")
            ),
            groupMessages = listOf(group("g1", "grp1", groupImgPayload("chat-images/mid.bin"), 1000)),
            myId = "me",
            cacheFiles = mapOf("small.bin" to 100L, "big.bin" to 3000L, "mid.bin" to 500L),
            crypto = crypto
        )
        assertEquals(listOf("dm:peerB", "group:grp1", "dm:peerA"), rows.map { it.key })
        assertEquals(listOf(3000L, 500L, 100L), rows.map { it.totalBytes })
    }

    @Test
    fun clearFiles_onlyDeletesListedNames() {
        val dir = Files.createTempDirectory("chat-storage-test").toFile()
        val keep = dir.resolve("keep.bin").apply { writeBytes(ByteArray(100)) }
        val drop = dir.resolve("drop.bin").apply { writeBytes(ByteArray(250)) }
        val sub = dir.resolve("sub").apply { mkdir() }
        sub.resolve("inner.bin").apply { writeBytes(ByteArray(50)) }
        val freed = ChatStorageLogic.clearFiles(
            dir, setOf("drop.bin", "missing.bin", "../escape.bin", "sub")
        )
        assertEquals(250L, freed)
        assertTrue(keep.exists())
        assertTrue(sub.resolve("inner.bin").exists())
        assertTrue(!drop.exists())
        dir.deleteRecursively()
    }
}
