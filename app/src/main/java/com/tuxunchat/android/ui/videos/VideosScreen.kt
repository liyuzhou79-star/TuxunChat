package com.tuxunchat.android.ui.videos

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SignalWifiOff
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.ChatLogic
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.data.SharedVideo
import com.tuxunchat.android.data.SubChannel
import com.tuxunchat.android.data.SubVideoItem
import com.tuxunchat.android.data.SubscriptionsRepository
import com.tuxunchat.android.data.VideosRepository
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.longPressCopy
import com.tuxunchat.android.util.ChannelSubLogic
import com.tuxunchat.android.util.VideoLinkLogic
import com.tuxunchat.android.util.YoutubeProbeLogic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * Short-video page (§59.24): a link feed over YouTube's official
 * embed. Entry is gated by a REAL connectivity probe — never an
 * IP guess: probe generate_204, reachable → feed; unreachable →
 * the explanation page; the probe itself impossible (no usable
 * network) → a different explanation page with its own copy.
 * Both blocked pages offer a re-probe.
 */

private enum class GateState { PROBING, FEED, UNREACHABLE, ERROR }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideosScreen(
    app: TuxunChatApp,
    profile: Profile,
    onBack: () -> Unit,
    onOpenSubscriptions: () -> Unit
) {
    val context = LocalContext.current
    var gate by remember { mutableStateOf(GateState.PROBING) }
    var probeTick by remember { mutableIntStateOf(0) }
    // Subscription refresh (§59.25): the feed runs it, the top
    // bar shows it — state is hoisted here so both sides agree.
    var refreshing by remember { mutableStateOf(false) }
    var manualRefreshTick by remember { mutableIntStateOf(0) }
    // §67 F5: the top-bar actions belong to a working feed —
    // the feed reports its Loaded state up so a failed or
    // still-loading feed shows a clean bar (retry lives in the
    // page body there).
    var feedLoaded by remember { mutableStateOf(false) }
    LaunchedEffect(probeTick) {
        // §69 F1: a REACHABLE verdict stamped moments ago is
        // reused instead of paying a full probe on every entry —
        // above all on every return from the subscriptions page,
        // which recomposes this screen from scratch. Only
        // REACHABLE is ever cached, and only briefly; a retry
        // (probeTick > 0) always really re-probes.
        if (probeTick == 0 &&
            com.tuxunchat.android.util.VideoGateCache
                .freshReachable(System.currentTimeMillis())
        ) {
            gate = GateState.FEED
            return@LaunchedEffect
        }
        gate = GateState.PROBING
        val verdict = app.videos.probeYoutube(context)
        com.tuxunchat.android.util.VideoGateCache
            .stamp(verdict, System.currentTimeMillis())
        gate = when (verdict) {
            YoutubeProbeLogic.Verdict.REACHABLE -> GateState.FEED
            YoutubeProbeLogic.Verdict.UNREACHABLE -> GateState.UNREACHABLE
            YoutubeProbeLogic.Verdict.ERROR -> GateState.ERROR
        }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.videos_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.common_back)
                        )
                    }
                },
                actions = {
                    if (gate == GateState.FEED && feedLoaded) {
                        IconButton(
                            onClick = { manualRefreshTick++ },
                            enabled = !refreshing
                        ) {
                            if (refreshing) {
                                CircularProgressIndicator(
                                    color = Color.White,
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(
                                    Icons.Filled.Refresh,
                                    contentDescription =
                                        stringResource(R.string.subs_refresh)
                                )
                            }
                        }
                        IconButton(onClick = onOpenSubscriptions) {
                            Icon(
                                Icons.Filled.Subscriptions,
                                contentDescription =
                                    stringResource(R.string.subs_title)
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Black,
                    titleContentColor = Color.White,
                    navigationIconContentColor = Color.White,
                    actionIconContentColor = Color.White
                )
            )
        },
        containerColor = Color.Black
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(Color.Black)
        ) {
            when (gate) {
                GateState.PROBING -> Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    CircularProgressIndicator(color = Color.White)
                    Text(
                        stringResource(R.string.videos_probing),
                        color = Color.White,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                GateState.UNREACHABLE -> BlockedPage(
                    icon = Icons.Filled.SignalWifiOff,
                    title = stringResource(R.string.videos_blocked_title),
                    body = stringResource(R.string.videos_blocked_body),
                    onRetry = { probeTick++ },
                    onBack = onBack
                )
                GateState.ERROR -> BlockedPage(
                    icon = Icons.Filled.WifiOff,
                    title = stringResource(R.string.videos_error_title),
                    body = stringResource(R.string.videos_error_body),
                    onRetry = { probeTick++ },
                    onBack = onBack
                )
                GateState.FEED -> VideoFeed(
                    app = app,
                    profile = profile,
                    manualRefreshTick = manualRefreshTick,
                    onRefreshingChange = { refreshing = it },
                    onLoadedChange = { feedLoaded = it },
                    onOpenSubscriptions = onOpenSubscriptions
                )
            }
        }
    }
}

@Composable
private fun BlockedPage(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    body: String,
    onRetry: () -> Unit,
    onBack: () -> Unit
) {
    // §61 F4: the explanation copy is long by design; in a
    // short window (landscape / split-screen, large font) a
    // centred non-scrolling column clipped the retry button
    // off the edge. Scrollable like the gate screens (§41).
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(androidx.compose.foundation.rememberScrollState())
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(56.dp)
        )
        Text(
            title,
            color = Color.White,
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 20.dp)
        )
        Text(
            body,
            color = Color.White.copy(alpha = 0.75f),
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 12.dp)
        )
        Button(
            onClick = onRetry,
            modifier = Modifier.padding(top = 28.dp)
        ) {
            Text(stringResource(R.string.videos_retry))
        }
        OutlinedButton(
            onClick = onBack,
            modifier = Modifier.padding(top = 12.dp)
        ) {
            Text(stringResource(R.string.common_back), color = Color.White)
        }
    }
}

private sealed interface FeedState {
    object Loading : FeedState
    object NeedsUpgrade : FeedState
    data class Failed(val message: String) : FeedState
    data class Loaded(val videos: List<SharedVideo>) : FeedState
}

/**
 * One row of the merged feed (§59.25): either a video a person
 * shared into shared_videos, or a cached new video of a channel
 * the user personally subscribes to. The two are rendered alike
 * but never confused — subscription rows carry their channel's
 * name and the subscription tag, and are nobody's post.
 */
private sealed interface FeedEntry {
    val videoId: String
    data class Shared(val video: SharedVideo) : FeedEntry {
        override val videoId: String get() = video.videoId
    }
    data class FromSub(
        val item: SubVideoItem,
        val channel: SubChannel?
    ) : FeedEntry {
        override val videoId: String get() = item.videoId
    }
}

@Composable
private fun VideoFeed(
    app: TuxunChatApp,
    profile: Profile,
    manualRefreshTick: Int,
    onRefreshingChange: (Boolean) -> Unit,
    onLoadedChange: (Boolean) -> Unit,
    onOpenSubscriptions: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var state by remember { mutableStateOf<FeedState>(FeedState.Loading) }
    // §67 F5: the top bar shows its actions only over a loaded
    // feed; every state change is reported up.
    LaunchedEffect(state) { onLoadedChange(state is FeedState.Loaded) }
    var authors by remember { mutableStateOf<Map<String, Profile>>(emptyMap()) }
    var shareOpen by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<SharedVideo?>(null) }
    var reloadTick by remember { mutableIntStateOf(0) }
    var refreshRunning by remember { mutableStateOf(false) }

    // Subscription cache (§59.25): collected as state so cached
    // items are in the feed before any network round-trip, and a
    // finished refresh (or an unsubscribe) re-merges at once.
    val subsData by app.videoSubs.data.collectAsState()

    suspend fun load() {
        state = FeedState.Loading
        when (val outcome = app.videos.feed()) {
            is VideosRepository.FeedOutcome.Ok -> {
                state = FeedState.Loaded(outcome.videos)
                val ids = outcome.videos.map { it.authorId }.distinct()
                val loaded = app.friends.loadProfiles(ids)
                if (loaded is RepoOutcome.Ok) authors = loaded.value
            }
            VideosRepository.FeedOutcome.NeedsUpgrade ->
                state = FeedState.NeedsUpgrade
            is VideosRepository.FeedOutcome.Failed -> {
                // A dead shared-feed request must not hide the
                // subscription videos already cached on this
                // phone (§59.25: offline opens still show them).
                state = if (app.videoSubs.data.value.items.isNotEmpty()) {
                    FeedState.Loaded(emptyList())
                } else {
                    FeedState.Failed(outcome.message)
                }
            }
        }
    }

    val refreshNewTemplate = stringResource(R.string.subs_refresh_new)
    val refreshNoneText = stringResource(R.string.subs_refresh_none)
    val refreshPartialTemplate = stringResource(R.string.subs_refresh_partial)
    suspend fun doRefresh(manual: Boolean) {
        if (refreshRunning) return
        refreshRunning = true
        onRefreshingChange(true)
        val outcome = app.subscriptions.refresh(manual)
        onRefreshingChange(false)
        refreshRunning = false
        if (manual && outcome is SubscriptionsRepository.RefreshOutcome.Done) {
            val message = when {
                outcome.newCount > 0 -> refreshNewTemplate.format(outcome.newCount)
                outcome.failedChannels > 0 ->
                    refreshPartialTemplate.format(outcome.failedChannels)
                else -> refreshNoneText
            }
            android.widget.Toast.makeText(
                context, message, android.widget.Toast.LENGTH_SHORT
            ).show()
        }
    }

    LaunchedEffect(reloadTick) {
        load()
        // Opening the page is the one moment subscriptions pull
        // (§59.25): throttled, silent, and only ever after the
        // §59.24 gate let us in — this composable does not exist
        // on the blocked side of the gate.
        if (reloadTick == 0) doRefresh(manual = false)
    }
    LaunchedEffect(manualRefreshTick) {
        if (manualRefreshTick > 0) {
            // §69 F2: the refresh button refreshes the whole
            // page — the shared feed reloads too, not only the
            // subscriptions. (Before this, a video shared while
            // you were watching could never be refreshed into
            // view; only leaving and re-entering brought it.)
            load()
            doRefresh(manual = true)
        }
    }

    // System-share intake (§59.24): links shared into the app
    // from YouTube (or anywhere) wait on this bus; landing on the
    // feed files them and says so out loud — never a black hole.
    // Collected as state (not a one-shot read) so a share that
    // arrives while this page is already open files too.
    val intakeTemplate = stringResource(R.string.videos_intake_result)
    val incoming by com.tuxunchat.android.util.SharedVideoBus.pending
        .collectAsState()
    LaunchedEffect(incoming) {
        if (incoming.isNotEmpty()) {
            val batch = incoming
            com.tuxunchat.android.util.SharedVideoBus.pending.value =
                emptyList()
            val landed = app.videos.shareAll(batch)
            android.widget.Toast.makeText(
                context,
                intakeTemplate.format(batch.size, landed),
                android.widget.Toast.LENGTH_LONG
            ).show()
            if (landed > 0) reloadTick++
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        when (val current = state) {
            FeedState.Loading -> CircularProgressIndicator(
                color = Color.White,
                modifier = Modifier.align(Alignment.Center)
            )
            FeedState.NeedsUpgrade -> BlockedFeedNote(
                text = stringResource(R.string.videos_not_open)
            )
            is FeedState.Failed -> BlockedFeedNote(
                text = stringResource(R.string.videos_load_failed),
                // §60 F11: a failed feed must offer its way back —
                // the retry the blocked page has always had.
                onRetry = { reloadTick++ }
            )
            is FeedState.Loaded -> {
                // The merged feed (§59.25): shared videos and
                // cached subscription videos in one time-ordered
                // stream, deduped by video id with the shared copy
                // winning — the rules live in ChannelSubLogic.
                val entries = remember(current.videos, subsData) {
                    val sharedRefs = current.videos.mapIndexed { index, video ->
                        ChannelSubLogic.SharedRef(
                            index, video.videoId,
                            ChatLogic.parseIsoMs(video.createdAt)
                        )
                    }
                    val addedAtByChannel =
                        subsData.channels.associate { it.channelId to it.addedAtMs }
                    val subRefs = subsData.items.mapIndexed { index, item ->
                        ChannelSubLogic.SubRef(
                            index, item.videoId,
                            addedAtByChannel[item.channelId] ?: 0L,
                            item.publishedMs
                        )
                    }
                    ChannelSubLogic.mergeOrder(sharedRefs, subRefs).map { ref ->
                        when (ref) {
                            is ChannelSubLogic.MergedRef.Shared ->
                                FeedEntry.Shared(current.videos[ref.index])
                            is ChannelSubLogic.MergedRef.Sub -> {
                                val item = subsData.items[ref.index]
                                FeedEntry.FromSub(
                                    item,
                                    subsData.channels.firstOrNull {
                                        it.channelId == item.channelId
                                    }
                                )
                            }
                        }
                    }
                }
                if (entries.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            Icons.Filled.PlayCircle,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(56.dp)
                        )
                        Text(
                            stringResource(R.string.videos_empty_title),
                            color = Color.White,
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            stringResource(R.string.videos_empty_sub),
                            color = Color.White.copy(alpha = 0.75f),
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center
                        )
                        Button(onClick = { shareOpen = true }) {
                            Text(stringResource(R.string.videos_share))
                        }
                        OutlinedButton(onClick = onOpenSubscriptions) {
                            Text(
                                stringResource(R.string.subs_title),
                                color = Color.White
                            )
                        }
                    }
                } else {
                    val pagerState = rememberPagerState(
                        pageCount = { entries.size }
                    )
                    VerticalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize()
                    ) { page ->
                        val entry = entries[page]
                        val active = page == pagerState.currentPage &&
                            !pagerState.isScrollInProgress
                        VideoPage(
                            entry = entry,
                            author = (entry as? FeedEntry.Shared)
                                ?.let { authors[it.video.authorId] },
                            active = active,
                            mine = (entry as? FeedEntry.Shared)
                                ?.video?.authorId == profile.id,
                            onDelete = {
                                (entry as? FeedEntry.Shared)?.let {
                                    deleteTarget = it.video
                                }
                            }
                        )
                    }
                    // Share entry floats over the feed's corner.
                    androidx.compose.material3.FloatingActionButton(
                        onClick = { shareOpen = true },
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(20.dp)
                    ) {
                        Icon(
                            Icons.Filled.Add,
                            contentDescription = stringResource(R.string.videos_share)
                        )
                    }
                }
            }
        }
    }

    if (shareOpen) {
        ShareVideoDialog(
            app = app,
            onDismiss = { shareOpen = false },
            onShared = { summary ->
                shareOpen = false
                android.widget.Toast.makeText(
                    context, summary, android.widget.Toast.LENGTH_LONG
                ).show()
                reloadTick++
            }
        )
    }
    val deleteFailedText = stringResource(R.string.videos_delete_failed)
    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.videos_delete_title)) },
            text = { Text(stringResource(R.string.videos_delete_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteTarget = null
                        scope.launch {
                            // §69 F3: a refused delete used to
                            // reload silently and the video simply
                            // came back, unexplained. Say so.
                            if (app.videos.deleteMine(target.id)) {
                                reloadTick++
                            } else {
                                android.widget.Toast.makeText(
                                    context, deleteFailedText,
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                ) { Text(stringResource(R.string.common_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
}

@Composable
private fun BlockedFeedNote(text: String, onRetry: (() -> Unit)? = null) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text,
                color = Color.White.copy(alpha = 0.8f),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(32.dp)
            )
            if (onRetry != null) {
                androidx.compose.material3.OutlinedButton(onClick = onRetry) {
                    Text(
                        stringResource(R.string.videos_retry),
                        color = Color.White
                    )
                }
            }
        }
    }
}

@Composable
private fun VideoPage(
    entry: FeedEntry,
    author: Profile?,
    active: Boolean,
    mine: Boolean,
    onDelete: () -> Unit
) {
    val title = when (entry) {
        is FeedEntry.Shared -> entry.video.title
        is FeedEntry.FromSub -> entry.item.title
    }
    val thumbUrl = when (entry) {
        is FeedEntry.Shared -> entry.video.thumbUrl.ifEmpty {
            VideoLinkLogic.thumbUrl(entry.video.videoId)
        }
        is FeedEntry.FromSub -> VideoLinkLogic.thumbUrl(entry.item.videoId)
    }
    val dateText = when (entry) {
        is FeedEntry.Shared -> (entry.video.createdAt ?: "").take(10)
        is FeedEntry.FromSub ->
            ChatLogic.isoOf(entry.item.publishedMs).take(10)
    }
    // §127.9 ⑥: the in-player error code, if YouTube is showing
    // one — while it is set the bottom info overlay hides, so
    // the title never sits on top of YouTube's error text.
    var playerError by remember(entry.videoId) { mutableStateOf<String?>(null) }
    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (active) {
            // Exactly one player exists at a time: it is composed
            // only for the settled current page and destroyed as
            // soon as the pager moves — leaving the page stops
            // the sound by construction.
            key(entry.videoId) {
                YoutubePlayer(
                    videoId = entry.videoId,
                    thumbUrl = thumbUrl,
                    onPlayerError = { playerError = it }
                )
            }
        } else {
            UrlImage(
                url = thumbUrl,
                modifier = Modifier.fillMaxSize()
            )
            Icon(
                Icons.Filled.PlayCircle,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.9f),
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(72.dp)
            )
        }
        // Bottom info overlay: title, source, date, fallback note.
        // §127.9 ⑥: hidden while the player-error fallback is up —
        // the overlay sits on top of the player, so leaving it
        // there would put the title on YouTube's error text.
        if (playerError == null) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 88.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
            if (title.isNotEmpty()) {
                Text(
                    title,
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    // §74.6: long-press on the title copies the
                    // video's canonical watch link — the string
                    // worth handing to someone else.
                    modifier = Modifier.longPressCopy(
                        VideoLinkLogic.canonicalUrl(entry.videoId)
                    )
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                when (entry) {
                    is FeedEntry.Shared -> {
                        if (author != null) {
                            AvatarBlock(
                                displayName = author.shownName,
                                username = author.username,
                                size = 28,
                                avatarPath = author.avatarPath
                            )
                            Text(
                                author.shownName,
                                color = Color.White,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(start = 8.dp)
                            )
                        }
                    }
                    is FeedEntry.FromSub -> {
                        // A subscription row is credited to its
                        // channel, never to the user (§59.25): the
                        // tag makes the source unmistakable.
                        ChannelAvatar(channel = entry.channel, size = 28)
                        Text(
                            entry.channel?.name ?: entry.item.channelId,
                            color = Color.White,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(start = 8.dp),
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                        Box(
                            modifier = Modifier
                                .padding(start = 8.dp)
                                .clip(androidx.compose.foundation.shape.RoundedCornerShape(50))
                                .background(Color.White.copy(alpha = 0.22f))
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text(
                                stringResource(R.string.subs_source_tag),
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
                Text(
                    dateText,
                    color = Color.White.copy(alpha = 0.7f),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(start = 10.dp)
                )
            }
            Text(
                stringResource(R.string.videos_unplayable_hint),
                color = Color.White.copy(alpha = 0.55f),
                style = MaterialTheme.typography.bodySmall
            )
            }
        }
        if (mine) {
            IconButton(
                onClick = onDelete,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
            ) {
                Icon(
                    Icons.Filled.Delete,
                    contentDescription = stringResource(R.string.common_delete),
                    tint = Color.White
                )
            }
        }
    }
}

/** A channel's avatar: its own image when known, else an initial block. */
@Composable
internal fun ChannelAvatar(channel: SubChannel?, size: Int) {
    val url = channel?.avatarUrl
    if (!url.isNullOrEmpty()) {
        UrlImage(
            url = url,
            modifier = Modifier
                .size(size.dp)
                .clip(androidx.compose.foundation.shape.CircleShape)
        )
    } else {
        Box(
            modifier = Modifier
                .size(size.dp)
                .clip(androidx.compose.foundation.shape.CircleShape)
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center
        ) {
            Text(
                channel?.name?.firstOrNull()?.toString() ?: "Y",
                color = Color.White,
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
}

/**
 * The app's ONLY WebView (§59.24 controlled exception): it loads
 * the official YouTube embed page itself. JavaScript is on for
 * this view only, file access stays off, main-frame navigation
 * is refused, and the view is destroyed with the page — its
 * lifecycle is the feed's.
 * §65 F2: the embed points at the privacy-enhanced nocookie
 * host, mixed content is refused explicitly, and whatever the
 * session wrote is wiped when the player is destroyed
 * (PlayerDataCleaner). §73 F4: the player used to load a local
 * HTML page wrapping the embed in a cross-origin iframe with
 * every cookie refused; it now loads the embed URL directly
 * and allows first-party cookies for the session (third-party
 * still refused, the destroy-time wipe unchanged) — see the
 * settings block in YoutubePlayerView for the full reasoning.
 */
/**
 * Lifecycle gate for the player (§69 F8): the WebView only
 * follows composition, so pressing Home used to leave it
 * playing — sound running in the background of a chat app.
 * ON_PAUSE unmounts the player entirely (its dispose destroys
 * the view and wipes web residue, as always); ON_RESUME mounts
 * a fresh one. In-app navigation away already destroyed the
 * player; this closes the one door composition cannot see.
 */
@Composable
private fun YoutubePlayer(
    videoId: String,
    thumbUrl: String,
    onPlayerError: (String?) -> Unit = {}
) {
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    var foreground by remember(videoId) { mutableStateOf(true) }
    DisposableEffect(lifecycleOwner, videoId) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE ->
                    foreground = false
                androidx.lifecycle.Lifecycle.Event.ON_RESUME ->
                    foreground = true
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    if (foreground) {
        YoutubePlayerView(
            videoId = videoId,
            thumbUrl = thumbUrl,
            onPlayerError = onPlayerError
        )
    } else {
        Box(modifier = Modifier.fillMaxSize().background(Color.Black))
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun YoutubePlayerView(
    videoId: String,
    thumbUrl: String,
    onPlayerError: (String?) -> Unit = {}
) {
    val context = LocalContext.current
    // §69 F9: the embed page failing to arrive (network died,
    // the embed host is blocked) used to be a silent black box,
    // indistinguishable from a video that forbids embedding.
    var loadFailed by remember(videoId) { mutableStateOf(false) }
    // §73 F4: readiness is a positive signal, not the absence of
    // an error — the failure shape that reached the owner was an
    // embed document that ARRIVED (no error callback fired) with
    // a player inside that never came up, black and tap-dead.
    var ready by remember(videoId) { mutableStateOf(false) }
    var timedOut by remember(videoId) { mutableStateOf(false) }
    // §74.11: the document arrived and a player element exists,
    // yet what it renders is YouTube's own configuration-error
    // page (error 153 — the embed request carried no qualified
    // Referer after §73's move to a direct load). Detected by
    // DOM probe below; gets its own truthful fallback copy
    // instead of the "probably deleted" line.
    var configError by remember(videoId) { mutableStateOf(false) }
    // §127.9 ⑥: the in-player error code (152 family — the
    // owner disabled embedding, or the video is restricted).
    // The document loads and the player element exists, so
    // none of the three failures above fires; only this probe
    // sees it. "true" = error surface present, code unparsed.
    var playerErrorCode by remember(videoId) { mutableStateOf<String?>(null) }
    var loadTick by remember(videoId) { mutableIntStateOf(0) }
    val documentDone = remember(videoId) { mutableIntStateOf(0) }
    val failed = loadFailed || timedOut || configError
    val webView = remember(videoId) {
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            // §73 F4 (revises §65 F2's mechanism, keeps its
            // goal): the embed URL is now loaded DIRECTLY, so the
            // embed page is this view's own first-party document
            // and its cookies are first-party. The old setup —
            // a local HTML page wrapping a cross-origin iframe,
            // with every cookie refused process-wide — made all
            // of the player's requests third-party and cookie-
            // less, a combination some WebView builds stall on
            // silently during player initialisation. First-party
            // cookies are therefore allowed for the session;
            // third-party cookies stay refused, mixed content
            // stays refused, and PlayerDataCleaner still wipes
            // the whole web store when the player is destroyed —
            // the privacy guarantee is "nothing accumulates
            // across sessions or accounts", enforced by the wipe.
            runCatching {
                val cookieManager = android.webkit.CookieManager.getInstance()
                cookieManager.setAcceptCookie(true)
                cookieManager.setAcceptThirdPartyCookies(this, false)
            }
            settings.mixedContentMode =
                android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setBackgroundColor(android.graphics.Color.BLACK)
            webChromeClient = object : android.webkit.WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    if (newProgress >= 100) documentDone.intValue++
                }
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean = true

                // §69 F9: what counts is the embed DOCUMENT
                // itself — now the main frame (the embed URL is
                // loaded directly, §73 F4), or any /embed/ page
                // on a YouTube host reached through a redirect.
                private fun isPlayerFailure(request: WebResourceRequest?): Boolean {
                    if (request?.isForMainFrame == true) return true
                    val url = request?.url ?: return false
                    val host = url.host ?: return false
                    val isEmbedHost = host.endsWith("youtube-nocookie.com") ||
                        host.endsWith("youtube.com")
                    return isEmbedHost &&
                        url.path?.startsWith("/embed/") == true
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: android.webkit.WebResourceError?
                ) {
                    if (isPlayerFailure(request)) loadFailed = true
                }

                override fun onReceivedHttpError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    errorResponse: android.webkit.WebResourceResponse?
                ) {
                    if (isPlayerFailure(request)) loadFailed = true
                }
            }
            // §74.11: a bare loadUrl sends no Referer, and a
            // referer-less embed request is exactly what
            // YouTube's error 153 answers. State the qualified
            // origin explicitly on every load.
            loadUrl(
                VideoLinkLogic.embedUrl(videoId),
                VideoLinkLogic.embedHeaders()
            )
        }
    }
    // §73 F4 readiness probe: once the embed document has
    // finished loading, ask it a few times whether the player
    // element actually exists yet — the document arriving is
    // not the player being up.
    LaunchedEffect(documentDone.intValue, loadTick) {
        if (documentDone.intValue == 0 || ready) return@LaunchedEffect
        repeat(6) {
            if (ready) return@LaunchedEffect
            webView.evaluateJavascript(
                "(function(){return (document.querySelector(" +
                    "'.html5-video-player')!==null||" +
                    "document.querySelector('video')!==null).toString()})()"
            ) { result ->
                if (result == "\"true\"") ready = true
            }
            kotlinx.coroutines.delay(700)
        }
    }
    // §73 F4 watchdog: mounted and still not ready after the
    // deadline — say so and offer a real reload instead of
    // sitting black. An F9 error short-circuits the wait.
    LaunchedEffect(loadTick) {
        timedOut = false
        kotlinx.coroutines.delay(PLAYER_READY_TIMEOUT_MS)
        if (!ready && !loadFailed) timedOut = true
    }
    // §152 F1: a late-ready player clears a stale timeout — the
    // watchdog fires once at the deadline, but the readiness
    // probe can still land after it on a slow link; without
    // this the failure overlay would sit over a working,
    // autoplaying player until the user tapped retry.
    LaunchedEffect(ready) {
        if (ready) timedOut = false
    }
    // §74.11 configuration-error probe: the error page can
    // render AFTER the player element exists (the readiness
    // probe above may already have fired), so this polls on
    // its own cadence while the document is up and no other
    // failure has claimed the surface. A hit swaps the whole
    // surface to the config-error copy via [failed].
    LaunchedEffect(documentDone.intValue, loadTick) {
        if (documentDone.intValue == 0 || configError) return@LaunchedEffect
        repeat(8) {
            if (configError) return@LaunchedEffect
            webView.evaluateJavascript(
                VideoLinkLogic.embedErrorProbeJs()
            ) { result ->
                if (result == "\"true\"") configError = true
            }
            kotlinx.coroutines.delay(900)
        }
    }
    // §127.9 ⑥: in-player error probe — same cadence as the
    // 153 probe. The error page can render after the player
    // element exists, so readiness passing means nothing here.
    // A hit reports the code up (the caller hides its title
    // overlay) and swaps this surface to the embed-blocked
    // fallback below.
    LaunchedEffect(documentDone.intValue, loadTick) {
        if (documentDone.intValue == 0 || playerErrorCode != null) {
            return@LaunchedEffect
        }
        repeat(8) {
            if (playerErrorCode != null) return@LaunchedEffect
            webView.evaluateJavascript(
                VideoLinkLogic.embedPlayerErrorProbeJs()
            ) { result ->
                val code = result?.trim('"')
                if (code != null && code != "false") {
                    playerErrorCode = code
                }
            }
            kotlinx.coroutines.delay(900)
        }
    }
    LaunchedEffect(playerErrorCode) { onPlayerError(playerErrorCode) }
    fun retryLoad() {
        loadFailed = false
        timedOut = false
        configError = false
        playerErrorCode = null
        ready = false
        documentDone.intValue = 0
        loadTick++
        webView.loadUrl(
            VideoLinkLogic.embedUrl(videoId),
            VideoLinkLogic.embedHeaders()
        )
    }
    DisposableEffect(webView) {
        onDispose {
            runCatching {
                webView.loadUrl("about:blank")
                webView.destroy()
            }
            // §65 F2/§73 F4: everything the session wrote —
            // cookies included — goes with the player; nothing
            // web-shaped outlives it.
            com.tuxunchat.android.util.PlayerDataCleaner.clear(context)
        }
    }
    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            factory = { webView },
            modifier = Modifier.fillMaxSize()
        )
        if (!ready && !failed) {
            // §73 F4: while the player is coming up the page
            // shows the cover and a spinner — never a bare black
            // box that reads as dead.
            UrlImage(
                url = thumbUrl,
                modifier = Modifier.fillMaxSize()
            )
            androidx.compose.material3.CircularProgressIndicator(
                color = Color.White,
                modifier = Modifier.align(Alignment.Center)
            )
        }
        // §152 F2: the generic failure overlay never sits under
        // the specific player-error surface — the error overlay
        // below draws on top but consumes no taps, so a tap on
        // its blank area used to fall through to this overlay's
        // full-screen clickable and silently reload the video.
        // Once a code is known, the error surface owns the screen.
        if (failed && playerErrorCode == null) {
            // §69 F9 + §73 F4: the player never came up — say so
            // on the spot, and the whole overlay is the retry
            // (a tap on the black used to do nothing at all).
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable { retryLoad() },
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(32.dp)
                ) {
                    Text(
                        // §74.11: a configuration error gets its
                        // own line — it is not a deleted video,
                        // and the copy must not claim it is.
                        stringResource(
                            if (configError) {
                                R.string.videos_play_config_error
                            } else {
                                R.string.videos_play_failed
                            }
                        ),
                        color = Color.White.copy(alpha = 0.85f),
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center
                    )
                    androidx.compose.material3.OutlinedButton(
                        onClick = { retryLoad() }
                    ) {
                        Text(
                            stringResource(R.string.videos_retry),
                            color = Color.White
                        )
                    }
                }
            }
        }
        if (playerErrorCode != null) {
            // §127.9 ⑥: YouTube's own in-player error (the owner
            // disabled embedding, or the video is gone) — an
            // opaque surface, so YouTube's error text is covered
            // entirely and nothing overlaps it; the caller hides
            // the title overlay while this is up. Retrying a
            // blocked video never helps, so the way out is
            // "watch on YouTube" — never a source workaround,
            // never a fake player.
            val code = playerErrorCode!!
            val kind = VideoLinkLogic.playerErrorKind(code)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(32.dp)
                ) {
                    Text(
                        stringResource(R.string.videos_play_embed_blocked),
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        when (kind) {
                            VideoLinkLogic.PlayerErrorKind.BLOCKED ->
                                stringResource(
                                    R.string.videos_play_embed_blocked_owner
                                )
                            VideoLinkLogic.PlayerErrorKind.GONE ->
                                stringResource(
                                    R.string.videos_play_embed_blocked_gone
                                )
                            VideoLinkLogic.PlayerErrorKind.OTHER ->
                                if (code.length == 3 &&
                                    code.all { it.isDigit() }
                                ) {
                                    stringResource(
                                        R.string.videos_play_embed_blocked_other,
                                        code
                                    )
                                } else {
                                    stringResource(
                                        R.string.videos_play_embed_blocked_other_unknown
                                    )
                                }
                        },
                        color = Color.White.copy(alpha = 0.85f),
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center
                    )
                    Button(
                        onClick = {
                            com.tuxunchat.android.util.SafeLaunch.startActivity(
                                context,
                                Intent(
                                    Intent.ACTION_VIEW,
                                    Uri.parse(
                                        VideoLinkLogic.canonicalUrl(videoId)
                                    )
                                )
                            )
                        }
                    ) {
                        Text(stringResource(R.string.videos_open_youtube))
                    }
                    androidx.compose.material3.OutlinedButton(
                        onClick = { retryLoad() }
                    ) {
                        Text(
                            stringResource(R.string.videos_retry),
                            color = Color.White
                        )
                    }
                }
            }
        }
    }
}

/** §73 F4: how long a mounted player gets to become ready. */
private const val PLAYER_READY_TIMEOUT_MS = 6_000L

@Composable
private fun ShareVideoDialog(
    app: TuxunChatApp,
    onDismiss: () -> Unit,
    onShared: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var sharing by remember { mutableStateOf(false) }
    val invalidText = stringResource(R.string.videos_invalid_link)
    val unsupportedText = stringResource(R.string.videos_unsupported_platform)
    val failedText = stringResource(R.string.videos_share_failed)
    val batchResultTemplate = stringResource(R.string.videos_batch_result)
    val batchSkippedTemplate = stringResource(R.string.videos_batch_skipped)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.videos_share_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.videos_share_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = input,
                    onValueChange = {
                        input = it
                        error = null
                    },
                    label = { Text(stringResource(R.string.videos_link_label)) },
                    isError = error != null,
                    supportingText = error?.let { msg -> { Text(msg) } },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = !sharing && input.isNotBlank(),
                onClick = {
                    // One link or a whole pasted blob take the
                    // same road (§59.24): extract everything
                    // recognisable, share what landed, and report
                    // the rest in plain words — never bin the
                    // whole paste over one bad segment.
                    val batch = VideoLinkLogic.extractBatch(input)
                    when {
                        batch.supported.isNotEmpty() -> {
                            sharing = true
                            scope.launch {
                                val landed = app.videos.shareAll(batch.supported)
                                sharing = false
                                if (landed == 0) {
                                    error = failedText
                                } else {
                                    var summary = batchResultTemplate.format(
                                        batch.supported.size, landed
                                    )
                                    val skipped = batch.unsupportedCount +
                                        batch.unrecognizedCount
                                    if (skipped > 0) {
                                        summary += batchSkippedTemplate.format(skipped)
                                    }
                                    onShared(summary)
                                }
                            }
                        }
                        batch.unsupportedCount > 0 -> error = unsupportedText
                        else -> error = invalidText
                    }
                }
            ) {
                Text(
                    if (sharing) {
                        stringResource(R.string.common_loading)
                    } else {
                        stringResource(R.string.videos_share)
                    }
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        }
    )
}

/** Tiny in-memory image cache for cover art (no new image library). */
private object UrlImageCache {
    // §64 F1: byte-bounded, like RemoteImageCache — the old
    // entry-count cache (24 entries, default sizeOf 1) had no
    // relationship to the memory it actually held.
    val cache = object : android.util.LruCache<String, ImageBitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            (value.width * value.height * 4).coerceAtLeast(1)
    }
}

/** Cover/avatar bodies are thumbnails; anything past this is not one. */
private const val MAX_COVER_BYTES = 8 * 1024 * 1024

/** Reads at most [cap] bytes from [stream]; null when the body runs past it. */
private fun readCapped(stream: java.io.InputStream, cap: Int): ByteArray? {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    while (true) {
        val read = stream.read(buffer)
        if (read < 0) break
        if (out.size() + read > cap) return null
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}

/** Minimal URL image: fetch on IO, decode bounded, cache in memory. */
@Composable
internal fun UrlImage(url: String, modifier: Modifier = Modifier) {
    var bitmap by remember(url) {
        mutableStateOf(UrlImageCache.cache.get(url))
    }
    LaunchedEffect(url) {
        if (bitmap == null && url.isNotEmpty()) {
            val loaded = withContext(Dispatchers.IO) {
                try {
                    val conn = URL(url).openConnection() as HttpURLConnection
                    conn.connectTimeout = 6_000
                    conn.readTimeout = 6_000
                    val bytes = conn.inputStream.use { stream ->
                        readCapped(stream, MAX_COVER_BYTES)
                    }
                    // §64 F1: the bounded decode this comment always
                    // promised — a raw decodeStream of whatever the
                    // URL serves is a full-size decode waiting for a
                    // big thumbnail; the shared ruler caps the edge.
                    bytes?.let {
                        com.tuxunchat.android.util.ImageShrink
                            .decodeBounded(it, 1024)?.asImageBitmap()
                    }
                } catch (e: Exception) {
                    null
                }
            }
            if (loaded != null) {
                UrlImageCache.cache.put(url, loaded)
                bitmap = loaded
            }
        }
    }
    val current = bitmap
    if (current != null) {
        androidx.compose.foundation.Image(
            bitmap = current,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier
        )
    } else {
        Box(modifier = modifier.background(Color.DarkGray))
    }
}
