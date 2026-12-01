package com.tuxunchat.android.crypto

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Serializable
private data class GroupKeyFile(
    /** groupId -> (keyVersion as string -> Base64 group key). */
    val keys: Map<String, Map<String, String>> = emptyMap()
)

/**
 * On-device store for group keys (design card §10). Group keys are
 * secrets of the same grade as the identity secret key, so they get
 * the same treatment: the JSON map is AES-GCM wrapped by a Keystore
 * key that never leaves secure storage. Plaintext group keys exist
 * only in memory and inside this wrapped file — never in the plain
 * chat JSON stores.
 */
class GroupKeyVault(context: Context) {

    private val filesDir = context.applicationContext.filesDir

    @Volatile
    private var boundUid: String? = null

    private val file: File
        get() = boundUid?.let {
            com.tuxunchat.android.data.AccountScope.scopedFile(
                filesDir, "group_keys_vault.txt", "group_keys_vault_$it.txt"
            )
        } ?: File(filesDir, "group_keys_vault.txt")

    /** Switches the vault to [uid]'s file (null = no account); drops the in-memory cache. */
    fun bindAccount(uid: String?) {
        synchronized(lock) {
            boundUid = uid
            cache = null
        }
    }
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()

    private var cache: MutableMap<String, MutableMap<Int, ByteArray>>? = null

    /** All key versions I hold for [groupId]: version -> key bytes. */
    fun keysFor(groupId: String): Map<Int, ByteArray> = synchronized(lock) {
        load()[groupId]?.toMap() ?: emptyMap()
    }

    fun keyFor(groupId: String, version: Int): ByteArray? = synchronized(lock) {
        load()[groupId]?.get(version)
    }

    fun putKey(groupId: String, version: Int, key: ByteArray) {
        synchronized(lock) {
            val all = load()
            val versions = all.getOrPut(groupId) { mutableMapOf() }
            if (versions[version]?.contentEquals(key) == true) return
            versions[version] = key
            persist(all)
        }
    }

    /** Drops every version of a group (leave / dissolve / kicked cleanup). */
    fun removeGroup(groupId: String) {
        synchronized(lock) {
            val all = load()
            if (all.remove(groupId) != null) persist(all)
        }
    }

    private fun load(): MutableMap<String, MutableMap<Int, ByteArray>> {
        cache?.let { return it }
        val loaded = mutableMapOf<String, MutableMap<Int, ByteArray>>()
        val decoded = readFromDisk()
        if (decoded != null) {
            val decoder = Base64.getDecoder()
            for ((groupId, versions) in decoded.keys) {
                val map = mutableMapOf<Int, ByteArray>()
                for ((versionText, keyB64) in versions) {
                    val version = versionText.toIntOrNull() ?: continue
                    val key = try {
                        decoder.decode(keyB64)
                    } catch (e: IllegalArgumentException) {
                        continue
                    }
                    if (key.size == 32) map[version] = key
                }
                if (map.isNotEmpty()) loaded[groupId] = map
            }
        }
        cache = loaded
        return loaded
    }

    private fun persist(all: Map<String, Map<Int, ByteArray>>) {
        cache = all.mapValues { it.value.toMutableMap() }.toMutableMap()
        try {
            val encoder = Base64.getEncoder()
            val serializable = GroupKeyFile(
                keys = all.mapValues { (_, versions) ->
                    versions.mapKeys { it.key.toString() }
                        .mapValues { encoder.encodeToString(it.value) }
                }
            )
            val plain = json.encodeToString(serializable).toByteArray(Charsets.UTF_8)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, wrapKey())
            val sealed = cipher.doFinal(plain)
            val text = listOf(
                encoder.encodeToString(cipher.iv),
                encoder.encodeToString(sealed)
            ).joinToString("\n")
            // Audit D11: temp file + rename, never a half-written vault.
            com.tuxunchat.android.util.AtomicFiles.writeTextAtomic(file, text)
        } catch (e: Exception) {
            // Losing the cache write is recoverable: the wrapped copies
            // stay on the server and are re-fetched on next launch.
        }
    }

    private fun readFromDisk(): GroupKeyFile? {
        if (!file.exists()) return null
        return try {
            val lines = file.readText().split("\n").map { it.trim() }
            if (lines.size < 2) return null
            val decoder = Base64.getDecoder()
            val iv = decoder.decode(lines[0])
            val sealed = decoder.decode(lines[1])
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, wrapKey(), GCMParameterSpec(128, iv))
            val plain = cipher.doFinal(sealed)
            json.decodeFromString<GroupKeyFile>(String(plain, Charsets.UTF_8))
        } catch (e: Exception) {
            null
        }
    }

    private fun wrapKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getEntry(WRAP_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let {
            return it.secretKey
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                WRAP_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        const val WRAP_ALIAS = "tuxunchat_group_wrap"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
