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
    private val crypto: ChatExportCrypto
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

    /**
     * Opens a sealed export and merges it into the local stores.
     * Returns null when the password is wrong or the file is not a
     * readable export — in that case nothing was written anywhere.
     */
    suspend fun importText(sealedText: String, password: String): ImportStats? {
        val plain = crypto.open(sealedText, password) ?: return null
        val payload = try {
            json.decodeFromString<ChatExportPayload>(String(plain, Charsets.UTF_8))
        } catch (e: Exception) {
            return null
        }
        if (payload.version > ChatExportPayload.CURRENT_VERSION) return null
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
        return ImportStats(
            chatAdded = chatAdded,
            groupAdded = groupAdded,
            favoritesAdded = favoritesAdded,
            draftsAdded = draftsAdded,
            remarksAdded = remarksAdded
        )
    }
}
