package com.tuxunchat.android.data

import com.tuxunchat.android.crypto.ChatExportCrypto
import java.util.Base64
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Assembles and applies chat-history exports (design card §14.2).
 * Building reads the current store snapshots; importing merges a
 * payload into the stores with the local-wins rules of
 * [ChatExportLogic]. Nothing here ever talks to the server — an
 * export is a device-to-device move, by design.
 */
class ChatExporter(
    private val chatStore: LocalChatStore,
    private val groupStore: GroupStore,
    private val favorites: FavoritesStore,
    private val drafts: DraftsStore,
    private val remarks: RemarksStore,
    private val crypto: ChatExportCrypto,
    /** The account an export belongs to (audit C8); null = unbound. */
    private val ownerId: () -> String? = { null }
) {

    private val json = Json { ignoreUnknownKeys = true }

    /** Snapshot of everything an export carries, as a payload. */
    fun buildPayload(nowMs: Long = System.currentTimeMillis()): ChatExportPayload {
        val favoriteEntries = favorites.entries.value
        val favoriteFiles = favoriteEntries.mapNotNull { entry ->
            val name = entry.fileName ?: return@mapNotNull null
            val bytes = favorites.attachmentBytes(entry) ?: return@mapNotNull null
            name to Base64.getEncoder().encodeToString(bytes)
        }.toMap()
        return ChatExportPayload(
            version = ChatExportPayload.CURRENT_VERSION,
            exportedAtMs = nowMs,
            owner = ownerId().orEmpty(),
            chatMessages = chatStore.messages.value,
            chatConvStates = chatStore.convStates.value,
            chatDeletedIds = chatStore.deletedIdsSnapshot(),
            chatPlayedVoiceIds = chatStore.playedVoiceIds.value,
            groupMessages = groupStore.messages.value,
            groupLastReadMs = groupStore.lastReadMs.value,
            groupConvStates = groupStore.convStates.value,
            groupDeletedIds = groupStore.deletedIdsSnapshot(),
            groupPlayedVoiceIds = groupStore.playedVoiceIds.value,
            favorites = favoriteEntries,
            favoriteFiles = favoriteFiles,
            drafts = drafts.drafts.value,
            remarks = remarks.remarks.value
        )
    }

    /** The sealed export file content for [password]. */
    fun exportText(password: String): String {
        val payloadJson = json.encodeToString(buildPayload())
        return crypto.seal(payloadJson.toByteArray(Charsets.UTF_8), password)
    }

    /** Why an import ended the way it did (audit C8: a wrong-owner file is its own answer). */
    sealed interface ImportResult {
        data class Done(val stats: ImportStats) : ImportResult
        data object Unreadable : ImportResult
        data object WrongOwner : ImportResult
    }

    /**
     * Opens a sealed export and merges it into the local stores.
     * [ImportResult.Unreadable] when the password is wrong or the
     * file is not a readable export — nothing was written anywhere.
     * [ImportResult.WrongOwner] when the file names a different
     * account (audit C8) — again, nothing was written.
     */
    suspend fun importText(sealedText: String, password: String): ImportResult {
        val plain = crypto.open(sealedText, password) ?: return ImportResult.Unreadable
        val payload = try {
            json.decodeFromString<ChatExportPayload>(String(plain, Charsets.UTF_8))
        } catch (e: Exception) {
            return ImportResult.Unreadable
        }
        if (payload.version > ChatExportPayload.CURRENT_VERSION) return ImportResult.Unreadable
        if (!ChatExportLogic.ownerAccepted(payload.owner, ownerId())) {
            return ImportResult.WrongOwner
        }
        val chatAdded = chatStore.importData(
            payload.chatMessages, payload.chatConvStates,
            payload.chatDeletedIds, payload.chatPlayedVoiceIds
        )
        val groupAdded = groupStore.importData(
            payload.groupMessages, payload.groupLastReadMs, payload.groupConvStates,
            payload.groupDeletedIds, payload.groupPlayedVoiceIds
        )
        val favoriteBytes = payload.favoriteFiles.mapNotNull { (name, base64) ->
            try {
                name to Base64.getDecoder().decode(base64)
            } catch (e: IllegalArgumentException) {
                null
            }
        }.toMap()
        val favoritesAdded = favorites.importEntries(payload.favorites, favoriteBytes)
        val draftsAdded = drafts.importAll(payload.drafts)
        val remarksAdded = remarks.importAll(payload.remarks)
        return ImportResult.Done(
            ImportStats(
                chatAdded = chatAdded,
                groupAdded = groupAdded,
                favoritesAdded = favoritesAdded,
                draftsAdded = draftsAdded,
                remarksAdded = remarksAdded
            )
        )
    }
}
