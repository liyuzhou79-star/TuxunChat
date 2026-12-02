package com.tuxunchat.android.data

import com.tuxunchat.android.util.ChannelSubLogic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * Channel subscriptions (§59.25): resolving, adding and refreshing
 * YouTube channels through their official keyless RSS feeds.
 *
 * Everything here happens between this device and YouTube only.
 * Nothing is written to the server, nothing is published under
 * the user's name, and a failed pull degrades one channel quietly
 * — it never blocks the feed or deletes a subscription.
 */
class SubscriptionsRepository(private val store: VideoSubscriptionsStore) {

    sealed interface AddOutcome {
        data class Added(val channel: SubChannel) : AddOutcome
        object AlreadySubscribed : AddOutcome
        object InvalidInput : AddOutcome
        object NotFound : AddOutcome
        object NetworkFailed : AddOutcome
        object CapReached : AddOutcome
    }

    sealed interface RefreshOutcome {
        /** Auto-refresh skipped by the throttle (manual ignores it). */
        object Throttled : RefreshOutcome
        object NoChannels : RefreshOutcome
        data class Done(val newCount: Int, val failedChannels: Int) : RefreshOutcome
    }

    private class HttpStatus(val code: Int) : Exception("http $code")

    /**
     * Subscribes to whatever the user pasted. The full road runs
     * before anything is stored — resolve the id, pull the feed
     * once — so a subscription that lands in the store is one that
     * provably exists; every failure is reported by kind and
     * stores nothing.
     */
    suspend fun addSubscription(raw: String): AddOutcome {
        val current = store.data.value
        if (current.channels.size >= ChannelSubLogic.MAX_CHANNELS) {
            return AddOutcome.CapReached
        }
        val channelId: String
        var avatarUrl: String? = null
        when (val parsed = ChannelSubLogic.parseChannelInput(raw)) {
            ChannelSubLogic.ChannelInput.Invalid -> return AddOutcome.InvalidInput
            is ChannelSubLogic.ChannelInput.Direct -> {
                channelId = parsed.channelId
                // Best effort only: a channel page fetch for the
                // avatar; its failure never blocks subscribing.
                runCatching {
                    val html = fetchText("https://www.youtube.com/channel/$channelId")
                    avatarUrl = ChannelSubLogic.extractAvatarUrl(html)
                }
            }
            is ChannelSubLogic.ChannelInput.Resolve -> {
                val html = try {
                    fetchText(parsed.pageUrl)
                } catch (e: HttpStatus) {
                    return AddOutcome.NotFound
                } catch (e: Exception) {
                    return AddOutcome.NetworkFailed
                }
                channelId = ChannelSubLogic.extractChannelId(html)
                    ?: return AddOutcome.NotFound
                avatarUrl = ChannelSubLogic.extractAvatarUrl(html)
            }
        }
        if (current.channels.any { it.channelId == channelId }) {
            return AddOutcome.AlreadySubscribed
        }
        val feed = try {
            fetchFeed(channelId)
        } catch (e: HttpStatus) {
            return if (e.code == 404) AddOutcome.NotFound else AddOutcome.NetworkFailed
        } catch (e: Exception) {
            return AddOutcome.NetworkFailed
        }
        if (!ChannelSubLogic.isUsableFeed(feed)) {
            return AddOutcome.NotFound
        }
        val now = System.currentTimeMillis()
        val channel = SubChannel(
            channelId = channelId,
            name = feed.channelName.ifEmpty { channelId },
            avatarUrl = avatarUrl,
            addedAtMs = now,
            lastOkMs = now,
            hasError = false
        )
        val items = feed.entries.map {
            SubVideoItem(it.videoId, channelId, it.title, it.publishedMs)
        }
        store.addChannel(channel, items)
        return AddOutcome.Added(channel)
    }

    /**
     * Pulls every subscribed channel's feed once. Auto-refresh
     * honours the §59.25 throttle; manual refresh runs anyway.
     * One channel failing marks only that channel — its cached
     * items stay in the feed.
     */
    suspend fun refresh(manual: Boolean): RefreshOutcome {
        val snapshot = store.data.value
        if (snapshot.channels.isEmpty()) return RefreshOutcome.NoChannels
        val now = System.currentTimeMillis()
        if (!manual && !ChannelSubLogic.shouldAutoRefresh(snapshot.lastRefreshMs, now)) {
            return RefreshOutcome.Throttled
        }
        val knownIds = snapshot.items.map { it.videoId }.toSet()
        val gate = Semaphore(4)
        val results = coroutineScope {
            snapshot.channels.map { channel ->
                async {
                    gate.withPermit {
                        channel.channelId to runCatching {
                            fetchFeed(channel.channelId)
                        }
                    }
                }
            }.awaitAll()
        }
        val fresh = mutableMapOf<String, List<SubVideoItem>>()
        val failed = mutableSetOf<String>()
        var newCount = 0
        for ((channelId, result) in results) {
            result.onSuccess { feed ->
                // §69 F4: a document that is not recognisably a
                // feed (a middlebox block page parses to no name
                // and no entries) is a FAILED pull, never a
                // successful empty one — it must not replace the
                // channel's cached items with nothing.
                if (!ChannelSubLogic.isUsableFeed(feed)) {
                    failed += channelId
                    return@onSuccess
                }
                val items = feed.entries.map {
                    SubVideoItem(it.videoId, channelId, it.title, it.publishedMs)
                }
                fresh[channelId] = items
                newCount += items.count { it.videoId !in knownIds }
            }.onFailure {
                failed += channelId
            }
        }
        // §69 F5: a round in which EVERY channel failed fetched
        // nothing, so it must not stamp the throttle — otherwise
        // auto-refresh stays locked out for the full interval
        // after the network recovers. The store keeps the old
        // stamp in that case and the next page-open retries.
        val nowMs = System.currentTimeMillis()
        val stampMs = if (fresh.isEmpty() && failed.isNotEmpty()) {
            snapshot.lastRefreshMs
        } else {
            nowMs
        }
        store.applyRefresh(fresh, failed, nowMs, stampMs)
        return RefreshOutcome.Done(newCount, failed.size)
    }

    /** Fetches and parses one channel's RSS document. */
    private suspend fun fetchFeed(channelId: String): ChannelSubLogic.FeedParse {
        val xml = fetchText(ChannelSubLogic.feedUrl(channelId))
        return ChannelSubLogic.parseFeed(xml)
    }

    /** Plain HTTP GET (never the feed page's embedded player). */
    private suspend fun fetchText(url: String): String = withContext(Dispatchers.IO) {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 8_000
        conn.readTimeout = 8_000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "TuxunChat")
        val code = conn.responseCode
        if (code !in 200..299) throw HttpStatus(code)
        // §69 F7: bounded read — a feed document is tens of KB;
        // an endpoint (or a redirect) serving an endless body
        // must fail the pull, not eat the heap.
        val bytes = conn.inputStream.use { stream ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                if (out.size() + read > MAX_FEED_BYTES) {
                    throw java.io.IOException("feed body too large")
                }
                out.write(buffer, 0, read)
            }
            out.toByteArray()
        }
        String(bytes, Charsets.UTF_8)
    }

    private companion object {
        /** Generous ceiling for one RSS document or channel page. */
        const val MAX_FEED_BYTES = 8 * 1024 * 1024
    }
}
