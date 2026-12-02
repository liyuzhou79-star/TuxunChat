package com.tuxunchat.android.data

import android.content.Context
import com.tuxunchat.android.util.ChannelSubLogic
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
 * One subscribed YouTube channel (§59.25). [name] and [avatarUrl]
 * come from the channel's own feed/page at subscribe time; the
 * subscription itself is a purely local, per-account fact — the
 * server never learns it exists.
 */
@Serializable
data class SubChannel(
    val channelId: String,
    val name: String,
    val avatarUrl: String? = null,
    val addedAtMs: Long,
    val lastOkMs: Long = 0,
    val hasError: Boolean = false
)

/** One cached recent video of a subscribed channel (§59.25). */
@Serializable
data class SubVideoItem(
    val videoId: String,
    val channelId: String,
    val title: String,
    val publishedMs: Long
)

@Serializable
data class VideoSubsData(
    val channels: List<SubChannel> = emptyList(),
    val items: List<SubVideoItem> = emptyList(),
    val lastRefreshMs: Long = 0
)

/**
 * The subscription store (§59.25), shaped like DraftsStore:
 * per-account JSON file (`video_subs_<uid>.json`), atomic writes,
 * a corrupt file is preserved as evidence instead of being
 * silently dropped. Everything here is local-only convenience
 * data — losing it loses a list, never anyone's messages.
 */
class VideoSubscriptionsStore(context: Context) {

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

    val data = MutableStateFlow(VideoSubsData())
    val loaded = MutableStateFlow(false)

    fun bindAccount(uid: String?) {
        if (uid == boundUid && (uid == null || loaded.value)) return
        boundUid = uid
        val generation = bindGeneration.incrementAndGet()
        loaded.value = false
        ioScope.launch {
            mutex.withLock {
                if (generation != bindGeneration.get()) return@withLock
                activeFile = uid?.let {
                    AccountScope.scopedFile(filesDir, "video_subs.json", "video_subs_$it.json")
                }
                data.value = activeFile?.let { readFromDisk(it) } ?: VideoSubsData()
                loaded.value = true
            }
        }
    }

    /** Adds a channel with its first batch of items (caps applied). */
    fun addChannel(channel: SubChannel, firstItems: List<SubVideoItem>) {
        ioScope.launch {
            mutex.withLock {
                val current = data.value
                if (current.channels.any { it.channelId == channel.channelId }) {
                    return@withLock
                }
                if (current.channels.size >= ChannelSubLogic.MAX_CHANNELS) {
                    return@withLock
                }
                val next = current.copy(
                    channels = current.channels + channel,
                    items = capped(current.items + firstItems)
                )
                data.value = next
                persist(next)
            }
        }
    }

    /** Removes a channel and every cached item of it, at once. */
    fun removeChannel(channelId: String) {
        ioScope.launch {
            mutex.withLock {
                val current = data.value
                if (current.channels.none { it.channelId == channelId }) {
                    return@withLock
                }
                val next = current.copy(
                    channels = current.channels.filterNot { it.channelId == channelId },
                    items = current.items.filterNot { it.channelId == channelId }
                )
                data.value = next
                persist(next)
            }
        }
    }

    /**
     * Applies one refresh round: [freshByChannel] carries the new
     * item snapshot for each channel that answered (its old items
     * are replaced wholesale — the feed is the channel's latest
     * window), [failedChannelIds] are marked errored but keep
     * their cached items. [nowMs] stamps per-channel success;
     * [stampMs] is what the auto-refresh throttle stamp becomes —
     * the caller passes the previous stamp when the round fetched
     * nothing at all (§69 F5), so a total outage does not lock
     * auto-refresh out after the network recovers.
     */
    fun applyRefresh(
        freshByChannel: Map<String, List<SubVideoItem>>,
        failedChannelIds: Set<String>,
        nowMs: Long,
        stampMs: Long = nowMs
    ) {
        ioScope.launch {
            mutex.withLock {
                val current = data.value
                // §69 F6: a channel unsubscribed while this round
                // was in flight is gone from current.channels —
                // its fresh items must not come back as orphans
                // with no channel to credit them to.
                val liveIds = current.channels.map { it.channelId }.toSet()
                val freshLive = freshByChannel.filterKeys { it in liveIds }
                val channels = current.channels.map { channel ->
                    when {
                        channel.channelId in freshLive -> channel.copy(
                            lastOkMs = nowMs, hasError = false
                        )
                        channel.channelId in failedChannelIds -> channel.copy(
                            hasError = true
                        )
                        else -> channel
                    }
                }
                val kept = current.items.filterNot { it.channelId in freshLive }
                val fresh = freshLive.values.flatten()
                val next = current.copy(
                    channels = channels,
                    items = capped(kept + fresh),
                    lastRefreshMs = stampMs
                )
                data.value = next
                persist(next)
            }
        }
    }

    /** Applies the §59.25 caps to a flat item list. */
    private fun capped(items: List<SubVideoItem>): List<SubVideoItem> {
        if (items.isEmpty()) return items
        val keep = ChannelSubLogic.cappedKeepIndices(
            items.map { it.channelId to it.publishedMs }
        )
        return items.filterIndexed { index, _ -> index in keep }
    }

    private fun readFromDisk(file: File): VideoSubsData {
        if (!file.exists()) return VideoSubsData()
        return try {
            json.decodeFromString<VideoSubsData>(file.readText())
        } catch (e: Exception) {
            if (com.tuxunchat.android.util.AtomicFiles.preserveCorrupt(file)) {
                com.tuxunchat.android.util.StoreRecovery.record(
                    appContext, com.tuxunchat.android.util.StoreRecovery.VIDEO_SUBS
                )
            }
            VideoSubsData()
        }
    }

    private fun persist(snapshot: VideoSubsData) {
        val target = activeFile ?: return
        try {
            com.tuxunchat.android.util.AtomicFiles.writeTextAtomic(
                target, json.encodeToString(VideoSubsData.serializer(), snapshot)
            )
        } catch (e: Exception) {
            // A subscription write failing is a lost convenience,
            // never data loss — the in-memory state still serves
            // this session.
        }
    }
}
