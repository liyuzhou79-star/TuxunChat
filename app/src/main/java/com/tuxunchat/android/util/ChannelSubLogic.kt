package com.tuxunchat.android.util

/**
 * Channel-subscription rules for the short-video feed (§59.25):
 * input parsing, RSS feed parsing, merge/dedupe, refresh throttle
 * and storage caps. Pure logic, sample-table tested — the network
 * and storage layers only carry out what is decided here.
 *
 * Subscriptions are a purely personal, on-device feature: nothing
 * in this file (or its callers) writes to the shared_videos table
 * or speaks for the user on the server.
 */
object ChannelSubLogic {

    /** Hard caps (§59.25): channels, per-channel kept items, total items. */
    const val MAX_CHANNELS = 50
    const val ITEMS_PER_CHANNEL = 15
    const val MAX_ITEMS = 300

    /** Auto-refresh runs at most this often; manual refresh ignores it. */
    const val REFRESH_MIN_INTERVAL_MS = 15L * 60L * 1000L

    // ------------------------------------------------------------------
    // Input parsing
    // ------------------------------------------------------------------

    sealed interface ChannelInput {
        /** The input already carries the channel id. */
        data class Direct(val channelId: String) : ChannelInput

        /** A handle / custom path whose channel id must be resolved. */
        data class Resolve(val pageUrl: String) : ChannelInput

        /** Not anything that looks like a YouTube channel. */
        object Invalid : ChannelInput
    }

    private val CHANNEL_ID = Regex("UC[A-Za-z0-9_-]{22}")
    private val HANDLE = Regex("@[A-Za-z0-9._-]{3,30}")

    /** A bare channel id (UC + 22 chars) anywhere it legitimately sits. */
    fun channelIdIn(text: String): String? = CHANNEL_ID.find(text)?.value

    /**
     * Classifies whatever the user pasted into the subscribe box:
     * a bare UC id, a /channel/UC… link, an @handle (bare or in a
     * URL), a /c/… or /user/… channel path — or none of those.
     */
    fun parseChannelInput(raw: String): ChannelInput {
        val input = raw.trim()
        if (input.isEmpty()) return ChannelInput.Invalid

        // A /channel/UC… link (or a bare id) carries the id itself.
        if ("/channel/" in input || !input.contains("/")) {
            channelIdIn(input)?.let { return ChannelInput.Direct(it) }
        }
        val lower = input.lowercase()
        val isYoutube = "youtube.com" in lower || "youtu.be" in lower
        return when {
            // youtube.com/@handle (optionally with more path after).
            isYoutube && "/@" in input -> {
                val token = input.substringAfter("/@")
                    .takeWhile { !it.isWhitespace() && it != '/' && it != '?' && it != '#' }
                val handle = "@$token"
                if (HANDLE.matches(handle)) {
                    ChannelInput.Resolve("https://www.youtube.com/$handle")
                } else {
                    ChannelInput.Invalid
                }
            }
            // Bare @handle.
            input.startsWith("@") -> {
                if (HANDLE.matches(input)) {
                    ChannelInput.Resolve("https://www.youtube.com/$input")
                } else {
                    ChannelInput.Invalid
                }
            }
            // youtube.com/c/<name> or /user/<name> legacy paths.
            isYoutube && ("/c/" in lower || "/user/" in lower) -> {
                val marker = if ("/c/" in lower) "/c/" else "/user/"
                val name = input.substring(lower.indexOf(marker) + marker.length)
                    .takeWhile { !it.isWhitespace() && it != '/' && it != '?' && it != '#' }
                if (name.isNotEmpty()) {
                    ChannelInput.Resolve("https://www.youtube.com$marker$name")
                } else {
                    ChannelInput.Invalid
                }
            }
            else -> ChannelInput.Invalid
        }
    }

    /** The official keyless RSS endpoint for one channel. */
    fun feedUrl(channelId: String): String =
        "https://www.youtube.com/feeds/videos.xml?channel_id=$channelId"

    // ------------------------------------------------------------------
    // Channel-page extraction (resolution)
    // ------------------------------------------------------------------

    private val PAGE_CHANNEL_ID =
        Regex("\"(?:channelId|externalId)\"\\s*:\\s*\"(UC[A-Za-z0-9_-]{22})\"")
    private val PAGE_CANONICAL_ID =
        Regex("youtube\\.com/channel/(UC[A-Za-z0-9_-]{22})")
    private val PAGE_AVATAR =
        Regex("\"avatar\"\\s*:\\s*\\{\\s*\"thumbnails\"\\s*:\\s*\\[\\s*\\{\\s*\"url\"\\s*:\\s*\"([^\"]+)\"")

    /** The channel id embedded in a channel page's HTML, if present. */
    fun extractChannelId(pageHtml: String): String? =
        PAGE_CHANNEL_ID.find(pageHtml)?.groupValues?.get(1)
            ?: PAGE_CANONICAL_ID.find(pageHtml)?.groupValues?.get(1)

    /** The channel avatar URL embedded in the page, best effort. */
    fun extractAvatarUrl(pageHtml: String): String? =
        PAGE_AVATAR.find(pageHtml)?.groupValues?.get(1)
            ?.replace("\\u0026", "&")

    // ------------------------------------------------------------------
    // RSS parsing
    // ------------------------------------------------------------------

    data class FeedEntry(
        val videoId: String,
        val title: String,
        val publishedMs: Long
    )

    data class FeedParse(
        val channelName: String,
        val entries: List<FeedEntry>
    )

    private val ENTRY_BLOCK = Regex("<entry>(.*?)</entry>", RegexOption.DOT_MATCHES_ALL)
    private val VIDEO_ID_TAG = Regex("<yt:videoId>([^<]+)</yt:videoId>")
    private val TITLE_TAG = Regex("<title>([^<]*)</title>")
    private val PUBLISHED_TAG = Regex("<published>([^<]+)</published>")
    private val FEED_TITLE = Regex("<feed[^>]*>.*?<title>([^<]*)</title>", RegexOption.DOT_MATCHES_ALL)

    /** Minimal XML entity decoding for feed titles. */
    fun decodeEntities(text: String): String = text
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&#39;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&amp;", "&")
        .trim()

    /**
     * Parses one channel's RSS document. String-level extraction on
     * purpose (the feed shape is fixed and sample-locked); any
     * malformed input degrades to an empty entry list rather than
     * throwing — the caller treats "no entries" as a failed pull
     * when the channel name is missing too.
     */
    fun parseFeed(xml: String): FeedParse {
        val channelName = FEED_TITLE.find(xml)?.groupValues?.get(1)
            ?.let { decodeEntities(it) } ?: ""
        val entries = ENTRY_BLOCK.findAll(xml).mapNotNull { block ->
            val body = block.groupValues[1]
            val videoId = VIDEO_ID_TAG.find(body)?.groupValues?.get(1)?.trim()
                ?: return@mapNotNull null
            val title = TITLE_TAG.find(body)?.groupValues?.get(1)
                ?.let { decodeEntities(it) } ?: ""
            val publishedMs = PUBLISHED_TAG.find(body)?.groupValues?.get(1)
                ?.let { com.tuxunchat.android.data.ChatLogic.parseIsoMs(it) } ?: 0L
            FeedEntry(videoId, title, publishedMs)
        }.toList()
        return FeedParse(channelName, entries)
    }

    /**
     * Whether a parsed document is recognisably a channel feed
     * at all (§69 F4). The parser never throws, so a filtering
     * middlebox's block page (HTTP 200 HTML) parses to "no name,
     * no entries" — indistinguishable from an empty feed unless
     * the caller checks. A document with neither a channel name
     * nor a single entry is NOT usable: subscribing calls it
     * NotFound, refreshing calls it a failed pull, and in both
     * cases nothing already cached may be replaced by it.
     */
    fun isUsableFeed(parse: FeedParse): Boolean =
        parse.channelName.isNotEmpty() || parse.entries.isNotEmpty()

    // ------------------------------------------------------------------
    // Refresh throttle
    // ------------------------------------------------------------------

    /** Auto-refresh is due only when the minimum interval has passed. */
    fun shouldAutoRefresh(lastRefreshMs: Long, nowMs: Long): Boolean =
        lastRefreshMs <= 0L || nowMs - lastRefreshMs >= REFRESH_MIN_INTERVAL_MS

    // ------------------------------------------------------------------
    // Caps
    // ------------------------------------------------------------------

    /**
     * Enforces the storage caps on a flat item list of
     * (channelId, publishedMs) pairs, expressed over item indices:
     * first each channel keeps its newest [ITEMS_PER_CHANNEL], then
     * the whole list keeps its newest [MAX_ITEMS]. Returns the set
     * of indices to KEEP. Channel rows themselves are never capped
     * away here — only their cached items.
     */
    fun cappedKeepIndices(items: List<Pair<String, Long>>): Set<Int> {
        val byChannel = items.indices.groupBy { items[it].first }
        val keep = mutableSetOf<Int>()
        for ((_, indices) in byChannel) {
            keep += indices
                .sortedByDescending { items[it].second }
                .take(ITEMS_PER_CHANNEL)
        }
        if (keep.size > MAX_ITEMS) {
            val global = keep.sortedByDescending { items[it].second }
                .take(MAX_ITEMS)
            return global.toSet()
        }
        return keep
    }

    // ------------------------------------------------------------------
    // Feed merging
    // ------------------------------------------------------------------

    /** One shared-feed row, by index into the caller's list. */
    data class SharedRef(val index: Int, val videoId: String, val ms: Long)

    /** One subscription item, by index; [channelAddedAtMs] breaks duplicates. */
    data class SubRef(
        val index: Int,
        val videoId: String,
        val channelAddedAtMs: Long,
        val ms: Long
    )

    sealed interface MergedRef {
        data class Shared(val index: Int) : MergedRef
        data class Sub(val index: Int) : MergedRef
    }

    /**
     * The merge rules (§59.25), in order:
     * 1. A video id that exists in the shared feed wins — the
     *    subscription copy of the same video never shows twice.
     * 2. The same video from two subscribed channels shows once,
     *    credited to the channel subscribed earliest.
     * 3. Everything left sorts by time, newest first; ties put the
     *    shared copy first, then keep input order.
     */
    fun mergeOrder(shared: List<SharedRef>, subs: List<SubRef>): List<MergedRef> {
        val seen = mutableSetOf<String>()
        val keptShared = shared.filter { seen.add(it.videoId) }
        val keptSubs = subs
            .sortedBy { it.channelAddedAtMs }
            .filter { seen.add(it.videoId) }
        data class Row(val ms: Long, val sharedFirst: Int, val order: Int, val ref: MergedRef)
        val rows = mutableListOf<Row>()
        keptShared.forEachIndexed { order, ref ->
            rows += Row(ref.ms, 0, order, MergedRef.Shared(ref.index))
        }
        keptSubs.forEachIndexed { order, ref ->
            rows += Row(ref.ms, 1, order, MergedRef.Sub(ref.index))
        }
        return rows
            .sortedWith(
                compareByDescending<Row> { it.ms }
                    .thenBy { it.sharedFirst }
                    .thenBy { it.order }
            )
            .map { it.ref }
    }
}
