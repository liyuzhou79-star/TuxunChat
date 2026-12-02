package com.tuxunchat.android.ui.videos

import android.annotation.SuppressLint
import android.graphics.BitmapFactory
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.SignalWifiOff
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
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.data.SharedVideo
import com.tuxunchat.android.data.VideosRepository
import com.tuxunchat.android.ui.common.AvatarBlock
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
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var gate by remember { mutableStateOf(GateState.PROBING) }
    var probeTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(probeTick) {
        gate = GateState.PROBING
        val verdict = app.videos.probeYoutube(context)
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
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Black,
                    titleContentColor = Color.White,
                    navigationIconContentColor = Color.White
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
                GateState.FEED -> VideoFeed(app = app, profile = profile)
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
    Column(
        modifier = Modifier
            .fillMaxSize()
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

@Composable
private fun VideoFeed(app: TuxunChatApp, profile: Profile) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var state by remember { mutableStateOf<FeedState>(FeedState.Loading) }
    var authors by remember { mutableStateOf<Map<String, Profile>>(emptyMap()) }
    var shareOpen by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<SharedVideo?>(null) }
    var reloadTick by remember { mutableIntStateOf(0) }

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
            is VideosRepository.FeedOutcome.Failed ->
                state = FeedState.Failed(outcome.message)
        }
    }
    LaunchedEffect(reloadTick) { load() }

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
                text = stringResource(R.string.videos_load_failed)
            )
            is FeedState.Loaded -> {
                if (current.videos.isEmpty()) {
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
                    }
                } else {
                    val pagerState = rememberPagerState(
                        pageCount = { current.videos.size }
                    )
                    VerticalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize()
                    ) { page ->
                        val video = current.videos[page]
                        val active = page == pagerState.currentPage &&
                            !pagerState.isScrollInProgress
                        VideoPage(
                            video = video,
                            author = authors[video.authorId],
                            active = active,
                            mine = video.authorId == profile.id,
                            onDelete = { deleteTarget = video }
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
                            app.videos.deleteMine(target.id)
                            reloadTick++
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
private fun BlockedFeedNote(text: String) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text,
            color = Color.White.copy(alpha = 0.8f),
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(32.dp)
        )
    }
}

@Composable
private fun VideoPage(
    video: SharedVideo,
    author: Profile?,
    active: Boolean,
    mine: Boolean,
    onDelete: () -> Unit
) {
    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (active) {
            // Exactly one player exists at a time: it is composed
            // only for the settled current page and destroyed as
            // soon as the pager moves — leaving the page stops
            // the sound by construction.
            key(video.id) {
                YoutubePlayer(videoId = video.videoId)
            }
        } else {
            UrlImage(
                url = video.thumbUrl.ifEmpty {
                    VideoLinkLogic.thumbUrl(video.videoId)
                },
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
        // Bottom info overlay: title, sharer, date, fallback note.
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(start = 16.dp, end = 88.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (video.title.isNotEmpty()) {
                Text(
                    video.title,
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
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
                Text(
                    (video.createdAt ?: "").take(10),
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

/**
 * The app's ONLY WebView (§59.24 controlled exception): it loads
 * one local HTML page whose sole content is the official YouTube
 * embed iframe. JavaScript is on for this view only, file access
 * stays off, main-frame navigation is refused, and the view is
 * destroyed with the page — its lifecycle is the feed's.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun YoutubePlayer(videoId: String) {
    val context = LocalContext.current
    val webView = remember(videoId) {
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            setBackgroundColor(android.graphics.Color.BLACK)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean = true
            }
            loadDataWithBaseURL(
                "https://www.youtube.com",
                VideoLinkLogic.embedHtml(videoId),
                "text/html",
                "utf-8",
                null
            )
        }
    }
    DisposableEffect(webView) {
        onDispose {
            runCatching {
                webView.loadUrl("about:blank")
                webView.destroy()
            }
        }
    }
    AndroidView(
        factory = { webView },
        modifier = Modifier.fillMaxSize()
    )
}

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
    val cache = android.util.LruCache<String, ImageBitmap>(24)
}

/** Minimal URL image: fetch on IO, decode bounded, cache in memory. */
@Composable
private fun UrlImage(url: String, modifier: Modifier = Modifier) {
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
                    conn.inputStream.use { stream ->
                        BitmapFactory.decodeStream(stream)?.asImageBitmap()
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
