package com.tuxunchat.android.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * This device's FCM registration token, one JSON file per account
 * (design card §119: `push_token_<uid>.json`, RemarksStore
 * style). The token is device identity for push delivery — it
 * never leaves this device except in the [PushRepository] upload
 * to the push_tokens table, and it is re-bound per account like
 * every other store (audit A1): a switched-away account's token
 * must never be uploaded under the next account.
 */
class PushTokenStore(context: Context) {

    private val appContext = context.applicationContext
    private val filesDir = context.applicationContext.filesDir
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var boundUid: String? = null
    private val bindGeneration = java.util.concurrent.atomic.AtomicInteger(0)

    @Volatile
    private var activeFile: File? = null

    val token = MutableStateFlow<String?>(null)
    val loaded = MutableStateFlow(false)

    /**
     * Points the store at [uid]'s file and loads it. A null [uid]
     * unbinds and clears in-memory state.
     */
    fun bindAccount(uid: String?) {
        if (uid == boundUid && (uid == null || loaded.value)) return
        boundUid = uid
        val generation = bindGeneration.incrementAndGet()
        loaded.value = false
        ioScope.launch {
            mutex.withLock {
                if (generation != bindGeneration.get()) return@withLock
                activeFile = uid?.let {
                    AccountScope.scopedFile(filesDir, "push_token.json", "push_token_$it.json")
                }
                token.value = activeFile?.let { readFromDisk(it) }
                loaded.value = true
            }
        }
    }

    /** Stores [raw] (a cleaned token, or null to clear) and persists it. */
    fun saveToken(raw: String?) {
        val cleaned = com.tuxunchat.android.util.FcmTokenLogic.cleaned(raw)
        ioScope.launch {
            mutex.withLock {
                if (token.value == cleaned) return@withLock
                token.value = cleaned
                persist(cleaned)
            }
        }
    }

    private fun readFromDisk(file: File): String? {
        if (!file.exists()) return null
        return try {
            json.decodeFromString<TokenData>(file.readText()).token
                ?.takeIf { com.tuxunchat.android.util.FcmTokenLogic.isUsable(it) }
        } catch (e: Exception) {
            // Audit D15, same stance as remarks: keep the
            // undecodable file as evidence instead of silently
            // starting empty.
            com.tuxunchat.android.util.AtomicFiles.preserveCorrupt(file)
            null
        }
    }

    private fun persist(token: String?) {
        val target = activeFile ?: return
        try {
            com.tuxunchat.android.util.AtomicFiles.writeTextAtomic(
                target,
                json.encodeToString(TokenData.serializer(), TokenData(token))
            )
        } catch (e: Exception) {
            // A lost token write is not data loss: the next
            // onNewToken refresh writes it again.
        }
    }

    @Serializable
    private data class TokenData(val token: String? = null)
}
