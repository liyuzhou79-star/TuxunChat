package com.tuxunchat.android.ui.discover

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.ChatLogic
import com.tuxunchat.android.data.Friendship
import com.tuxunchat.android.data.Moment
import com.tuxunchat.android.data.MomentLike
import com.tuxunchat.android.data.MomentComment
import com.tuxunchat.android.data.MomentJumpBus
import com.tuxunchat.android.data.MomentsLogic
import com.tuxunchat.android.data.MomentsOutcome
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.ui.chats.ImageViewerState
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.ui.common.EmptyStateContent
import com.tuxunchat.android.ui.common.GroupDivider
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.util.HapticLevel
import java.time.ZoneId
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private sealed interface MomentsUi {
    data object Loading : MomentsUi
    data object NotConfigured : MomentsUi
    data object NeedsUpgrade : MomentsUi
    data class Failed(val message: String) : MomentsUi
    data object Ready : MomentsUi
}

/**
 * Moments feed (design card §6): cover header, then my + friends'
 * moments newest-first, with likes, comments and image grids.
 * Degrades to a plain-language "server still needs its upgrade"
 * state while schema-v2 has not run on the backend yet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MomentsScreen(
    app: TuxunChatApp,
    profile: Profile,
    onOpenCompose: () -> Unit,
    onOpenImage: () -> Unit,
    onOpenVideo: () -> Unit,
    onOpenInteractions: () -> Unit,
    onOpenAuthorMoments: (authorId: String, momentId: String) -> Unit,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    var ui by remember { mutableStateOf<MomentsUi>(MomentsUi.Loading) }
    var feedItems by remember { mutableStateOf<List<MomentsLogic.FeedItem>>(emptyList()) }
    var profiles by remember { mutableStateOf<Map<String, Profile>>(emptyMap()) }
    var friendships by remember { mutableStateOf<List<Friendship>>(emptyList()) }
    var refreshing by remember { mutableStateOf(false) }
    var highlightId by remember { mutableStateOf<String?>(null) }
    var previousTopId by remember { mutableStateOf<String?>(null) }
    var commentTarget by remember { mutableStateOf<String?>(null) }
    var commentText by remember { mutableStateOf("") }
    var commentError by remember { mutableStateOf<String?>(null) }
    // §158 F2: a send in flight — a fast double-tap on the send
    // button used to post the same comment twice (the input only
    // clears on success), and comment rows have no dedup.
    var commentSending by remember { mutableStateOf(false) }
    val tooLongCommentText = stringResource(
        com.tuxunchat.android.R.string.input_too_long,
        com.tuxunchat.android.util.TextLimits.COMMENT_MAX
    )
    var deleteTarget by remember { mutableStateOf<Moment?>(null) }
    var interactionCount by remember { mutableIntStateOf(0) }
    var interactionUnread by remember { mutableIntStateOf(0) }
    var interactionSummary by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val zone = remember { ZoneId.systemDefault() }

    // Names in the feed honour my local remarks (§13.2): one resolved
    // map feeds the author line, likes and comments alike.
    val remarksMap by app.remarks.remarks.collectAsState()
    val displayProfiles = remember(profiles, remarksMap) {
        profiles.mapValues { (id, p) ->
            com.tuxunchat.android.data.DisplayNames.withRemark(p, remarksMap[id])
        }
    }

    /**
     * Interaction inbox summary for the entry row (design card
     * §12.5), on its own so the realtime tick (§104.2) can re-run
     * just this — the badge, the count, the latest line — without
     * reloading the whole feed. Best effort: any failure just
     * leaves the row as it was.
     */
    suspend fun loadInteractionsSummary() {
        val interactionsOutcome = app.moments.loadInteractions()
        if (interactionsOutcome is MomentsOutcome.Ok) {
            val data = interactionsOutcome.value
            interactionCount = data.items.size
            val seen = runCatching {
                app.settings.momentsInteractionsSeenMs.first()
            }.getOrDefault(0L)
            interactionUnread = MomentsLogic.unreadInteractions(data.items, seen)
            val latest = data.items.firstOrNull()
            interactionSummary = when {
                latest == null -> ""
                latest.kind == MomentsLogic.Interaction.Kind.LIKE ->
                    com.tuxunchat.android.util.Str.get(
                        com.tuxunchat.android.R.string.moments_summary_liked,
                        com.tuxunchat.android.data.DisplayNames.resolveOrUnknown(data.profiles[latest.actorId], remarksMap[latest.actorId])
                    )
                // §70 F3: a reminder is not a comment — the
                // summary used to fall into the commented branch
                // and misreport it.
                latest.kind == MomentsLogic.Interaction.Kind.REMIND ->
                    com.tuxunchat.android.util.Str.get(
                        com.tuxunchat.android.R.string.moments_summary_reminded,
                        com.tuxunchat.android.data.DisplayNames.resolveOrUnknown(data.profiles[latest.actorId], remarksMap[latest.actorId])
                    )
                else ->
                    com.tuxunchat.android.util.Str.get(
                        com.tuxunchat.android.R.string.moments_summary_commented,
                        com.tuxunchat.android.data.DisplayNames.resolveOrUnknown(data.profiles[latest.actorId], remarksMap[latest.actorId])
                    )
            }
        }
    }

    suspend fun loadInner() {
        val fr = app.friends.loadFriendships()
        if (fr is RepoOutcome.Ok) friendships = fr.value
        when (val outcome = app.moments.loadFeed(friendships)) {
            is MomentsOutcome.Ok -> {
                feedItems = outcome.value.items
                profiles = outcome.value.profiles
                ui = MomentsUi.Ready
                // §19.1: a watermark write must never take the feed
                // down with it — the store is best-effort here.
                runCatching {
                    app.settings.markMomentsSeen(System.currentTimeMillis())
                }
                val top = feedItems.firstOrNull()
                if (top != null && previousTopId != null &&
                    top.moment.id != previousTopId && top.moment.authorId == profile.id
                ) {
                    highlightId = top.moment.id
                    runCatching {
                        listState.animateScrollToItem(
                            1 + if (interactionCount > 0) 1 else 0
                        )
                    }
                }
                if (top != null) previousTopId = top.moment.id
            }
            is MomentsOutcome.Failed -> ui = MomentsUi.Failed(outcome.message)
            MomentsOutcome.NotConfigured -> ui = MomentsUi.NotConfigured
            MomentsOutcome.NeedsUpgrade -> ui = MomentsUi.NeedsUpgrade
        }
        loadInteractionsSummary()
    }

    // §19.1: the entry load runs Throwable-guarded. The
    // repositories classify Exception into outcomes, but an Error
    // from below them (a decode OOM, a torn local store) used to
    // sail straight past every outcome and kill the process on the
    // way into Moments — the "tap Moments, land on the launcher"
    // crash that two fix rounds missed. Now it lands on the Failed
    // state with a retry button instead.
    suspend fun load() {
        try {
            loadInner()
        } catch (e: Throwable) {
            ui = MomentsUi.Failed(
                com.tuxunchat.android.util.Str.get(
                    com.tuxunchat.android.R.string.moments_load_failed
                )
            )
        }
    }

    LaunchedEffect(Unit) { load() }

    // §120: a background profile refresh lands here — re-read the
    // refreshed actor ids (a pure cache hit now, zero network) and
    // merge them, so a renamed author's new name appears in the
    // feed without a reload.
    LaunchedEffect(Unit) {
        app.profileCache.updates.collect { ids ->
            val wanted = ids.filter { it in profiles }
            if (wanted.isEmpty()) return@collect
            val loaded = app.friends.loadProfiles(wanted)
            if (loaded is RepoOutcome.Ok && loaded.value.isNotEmpty()) {
                profiles = profiles + loaded.value
            }
        }
    }

    // Coming back (e.g. from composing) refreshes the feed.
    val lifecycleOwner = LocalLifecycleOwner.current
    var firstResume by remember { mutableStateOf(true) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                if (firstResume) {
                    firstResume = false
                } else {
                    scope.launch { load() }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(highlightId) {
        if (highlightId != null) {
            delay(1800)
            highlightId = null
        }
    }

    // A tap in the interaction inbox lands here with a moment id:
    // scroll to it and pulse-highlight it (design card §12.5).
    // When the moment is not in the loaded feed (§104.1), the jump
    // falls back to the author's moments page instead of being
    // dropped silently — the author page loads the author's newest
    // hundred, which holds the moment the inbox quoted.
    val pendingJump by MomentJumpBus.pending.collectAsState()
    LaunchedEffect(pendingJump, feedItems, ui) {
        val target = pendingJump ?: return@LaunchedEffect
        if (ui != MomentsUi.Ready) return@LaunchedEffect
        val index = feedItems.indexOfFirst { it.moment.id == target.momentId }
        MomentJumpBus.pending.value = null
        if (index >= 0) {
            val headerItems = 1 + if (interactionCount > 0) 1 else 0
            runCatching { listState.animateScrollToItem(headerItems + index) }
            highlightId = target.momentId
        } else if (target.authorId != null) {
            onOpenAuthorMoments(target.authorId, target.momentId)
        }
    }

    // §104.2: a like/comment/reminder on my moment re-runs just the
    // inbox summary — the entry-row badge rises while the feed sits
    // open, without reloading the whole feed.
    LaunchedEffect(Unit) {
        app.moments.incomingInteractions.collect {
            loadInteractionsSummary()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(com.tuxunchat.android.R.string.moments_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(com.tuxunchat.android.R.string.moments_back))
                    }
                },
                actions = {
                    IconButton(onClick = {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenCompose()
                    }) {
                        Icon(Icons.Filled.CameraAlt, contentDescription = stringResource(com.tuxunchat.android.R.string.moments_compose))
                    }
                }
            )
        },
        bottomBar = {
            if (commentTarget != null) {
                Surface(tonalElevation = 3.dp) {
                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = commentText,
                                onValueChange = {
                                    commentText = it
                                    commentError = null
                                },
                                placeholder = { Text(stringResource(com.tuxunchat.android.R.string.moments_comment_hint)) },
                                singleLine = true,
                                isError = commentError != null,
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = {
                                    // §158 F2: one send at a time —
                                    // the second tap of a fast
                                    // double-tap returns here instead
                                    // of posting the same comment
                                    // twice (90 F2, acceptInFlight).
                                    if (commentSending) return@IconButton
                                    val target = commentTarget ?: return@IconButton
                                    val body = commentText.trim()
                                    if (body.isEmpty()) return@IconButton
                                    // §55.3 F6: comments are capped
                                    // like every other text surface;
                                    // the typed text stays put.
                                    if (com.tuxunchat.android.util.TextLimits.overLimit(
                                            body,
                                            com.tuxunchat.android.util.TextLimits.COMMENT_MAX
                                        )
                                    ) {
                                        commentError = tooLongCommentText
                                        app.haptics.perform(HapticLevel.L4)
                                        return@IconButton
                                    }
                                    commentSending = true
                                    scope.launch {
                                        try {
                                            when (val result = app.moments.addComment(target, body)) {
                                                is MomentsOutcome.Ok -> {
                                                    app.haptics.perform(HapticLevel.L2)
                                                    commentText = ""
                                                    commentTarget = null
                                                    load()
                                                }
                                                is MomentsOutcome.Failed -> {
                                                    commentError = result.message
                                                    app.haptics.perform(HapticLevel.L4)
                                                }
                                                else -> {
                                                    commentError = com.tuxunchat.android.util.Str.get(
                                                        com.tuxunchat.android.R.string.moments_comment_failed
                                                    )
                                                    app.haptics.perform(HapticLevel.L4)
                                                }
                                            }
                                        } finally {
                                            commentSending = false
                                        }
                                    }
                                },
                                enabled = !commentSending
                            ) {
                                Icon(Icons.Filled.Send, contentDescription = stringResource(com.tuxunchat.android.R.string.moments_comment_send))
                            }
                            TextButton(onClick = {
                                commentTarget = null
                                commentText = ""
                                commentError = null
                            }) {
                                Text(stringResource(com.tuxunchat.android.R.string.common_cancel))
                            }
                        }
                        if (commentError != null) {
                            Text(
                                text = commentError!!,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                    }
                }
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when (val state = ui) {
                MomentsUi.Loading -> MomentsSkeleton()
                MomentsUi.NotConfigured -> EmptyState(
                    icon = Icons.Filled.WifiOff,
                    title = stringResource(com.tuxunchat.android.R.string.moments_feed_not_configured_title),
                    subtitle = stringResource(com.tuxunchat.android.R.string.moments_feed_not_configured_sub)
                )
                MomentsUi.NeedsUpgrade -> EmptyState(
                    icon = Icons.Filled.CloudOff,
                    title = stringResource(com.tuxunchat.android.R.string.moments_feed_upgrade_title),
                    subtitle = stringResource(com.tuxunchat.android.R.string.moments_feed_upgrade_sub),
                    buttonText = stringResource(com.tuxunchat.android.R.string.retry),
                    onButton = {
                        ui = MomentsUi.Loading
                        scope.launch { load() }
                    }
                )
                is MomentsUi.Failed -> EmptyState(
                    icon = Icons.Filled.WifiOff,
                    title = state.message,
                    subtitle = stringResource(com.tuxunchat.android.R.string.moments_feed_failed_sub),
                    buttonText = stringResource(com.tuxunchat.android.R.string.retry),
                    onButton = {
                        ui = MomentsUi.Loading
                        scope.launch { load() }
                    }
                )
                MomentsUi.Ready -> PullToRefreshBox(
                    isRefreshing = refreshing,
                    onRefresh = {
                        scope.launch {
                            refreshing = true
                            load()
                            refreshing = false
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize()
                    ) {
                        item(key = "cover") { MomentsCover(app = app, profile = profile) }
                        if (interactionCount > 0) {
                            item(key = "interactions") {
                                // §28.4-5: the bare interactions row gets a
                                // hairline under it, so it reads as its own
                                // band between the cover and the first card.
                                Column {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickableRow {
                                            app.haptics.perform(HapticLevel.L1)
                                            onOpenInteractions()
                                        }
                                        .padding(horizontal = 16.dp, vertical = 12.dp)
                                ) {
                                    Box {
                                        Icon(
                                            Icons.Filled.Notifications,
                                            contentDescription = stringResource(com.tuxunchat.android.R.string.moments_interactions),
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                        if (interactionUnread > 0) {
                                            Badge(
                                                modifier = Modifier.align(Alignment.TopEnd)
                                            ) {
                                                Text(
                                                    if (interactionUnread > 99) {
                                                        "99+"
                                                    } else {
                                                        interactionUnread.toString()
                                                    }
                                                )
                                            }
                                        }
                                    }
                                    Spacer(Modifier.size(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            stringResource(com.tuxunchat.android.R.string.moments_interactions),
                                            style = MaterialTheme.typography.titleMedium
                                        )
                                        if (interactionSummary.isNotBlank()) {
                                            Text(
                                                interactionSummary,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme
                                                    .colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                // §39.7: ellipsis, not a
                                                // hard clip mid-character.
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                                GroupDivider(16.dp)
                                }
                            }
                        }
                        if (feedItems.isEmpty()) {
                            item(key = "empty") {
                                // Non-scrollable core only: a lazy item is
                                // measured with infinite height, so the
                                // full-page EmptyState (which scrolls
                                // itself) crashes here — v2.0.2 fix.
                                EmptyStateContent(
                                    icon = Icons.Filled.PhotoLibrary,
                                    title = stringResource(com.tuxunchat.android.R.string.moments_empty_title),
                                    subtitle = stringResource(com.tuxunchat.android.R.string.moments_empty_sub),
                                    buttonText = stringResource(com.tuxunchat.android.R.string.moments_compose),
                                    onButton = {
                                        app.haptics.perform(HapticLevel.L1)
                                        onOpenCompose()
                                    },
                                    // §44 F2: same breathing room as the
                                    // in-list empty states on the contacts
                                    // tab (h32 v48).
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 32.dp, vertical = 48.dp)
                                )
                            }
                        } else {
                            items(feedItems, key = { it.moment.id }) { item ->
                                MomentCard(
                                    app = app,
                                    item = item,
                                    author = displayProfiles[item.moment.authorId],
                                    profiles = displayProfiles,
                                    myId = profile.id,
                                    zone = zone,
                                    highlighted = item.moment.id == highlightId,
                                    onLike = {
                                        scope.launch {
                                            val nowLiked = !item.likedByMe
                                            // Optimistic local toggle first.
                                            feedItems = feedItems.map { current ->
                                                if (current.moment.id != item.moment.id) {
                                                    current
                                                } else {
                                                    val likes = if (nowLiked) {
                                                        current.likes + MomentLike(
                                                            momentId = current.moment.id,
                                                            userId = profile.id
                                                        )
                                                    } else {
                                                        current.likes.filterNot {
                                                            it.userId == profile.id
                                                        }
                                                    }
                                                    current.copy(likes = likes, likedByMe = nowLiked)
                                                }
                                            }
                                            app.haptics.perform(HapticLevel.L1)
                                            val result = app.moments.setLiked(item.moment.id, nowLiked)
                                            if (result !is MomentsOutcome.Ok) load()
                                        }
                                    },
                                    onComment = {
                                        commentTarget = item.moment.id
                                        commentText = ""
                                        commentError = null
                                        app.haptics.perform(HapticLevel.L1)
                                    },
                                    onDeleteMoment = { deleteTarget = item.moment },
                                    onDeleteComment = { comment ->
                                        scope.launch {
                                            // §74.3: the outcome used
                                            // to be discarded — a
                                            // failed delete looked
                                            // done until the reload
                                            // quietly brought it back.
                                            val outcome =
                                                app.moments.deleteComment(comment.id)
                                            if (outcome !is MomentsOutcome.Ok) {
                                                android.widget.Toast.makeText(
                                                    context,
                                                    com.tuxunchat.android.R.string
                                                        .moments_delete_failed,
                                                    android.widget.Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                            load()
                                        }
                                    },
                                    onOpenImage = onOpenImage,
                                    onOpenVideo = onOpenVideo,
                                    modifier = Modifier.animateItem()
                                )
                            }
                        }
                        item(key = "tail") { Spacer(modifier = Modifier.height(24.dp)) }
                    }
                }
            }
        }
    }

    if (deleteTarget != null) {
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(com.tuxunchat.android.R.string.moments_delete_title)) },
            text = { Text(stringResource(com.tuxunchat.android.R.string.moments_delete_body)) },
            confirmButton = {
                TextButton(onClick = {
                    val target = deleteTarget
                    deleteTarget = null
                    if (target != null) {
                        scope.launch {
                            // §74.3: same discarded-outcome fix
                            // as deleteComment above.
                            val outcome = app.moments.deleteMoment(target)
                            if (outcome !is MomentsOutcome.Ok) {
                                android.widget.Toast.makeText(
                                    context,
                                    com.tuxunchat.android.R.string
                                        .moments_delete_failed,
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                            load()
                        }
                    }
                }) {
                    Text(stringResource(com.tuxunchat.android.R.string.moments_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text(stringResource(com.tuxunchat.android.R.string.moments_think_again)) }
            }
        )
    }
}

@Composable
private fun MomentsCover(app: TuxunChatApp, profile: Profile) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val coverPath = remember(profile.id) {
        com.tuxunchat.android.util.ProfileMediaPaths.coverPath(profile.id)
    }
    var coverBitmap by remember(coverPath) {
        mutableStateOf(com.tuxunchat.android.ui.common.RemoteImageCache.cached(coverPath))
    }
    var coverTick by remember { mutableIntStateOf(0) }
    var coverBusy by remember { mutableStateOf(false) }
    var coverNote by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(coverPath, coverTick) {
        if (coverBitmap == null || coverTick > 0) {
            // §19.1: the cover load is best-effort decoration; any
            // failure leaves the placeholder, never a crash.
            runCatching {
                com.tuxunchat.android.ui.common.RemoteImageCache.load(coverPath)
            }.getOrNull()?.let { coverBitmap = it }
        }
    }

    val pickCover = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        coverBusy = true
        coverNote = null
        scope.launch {
            val jpeg = com.tuxunchat.android.util.ImageShrink.readAndShrink(context, uri)
            if (jpeg == null) {
                coverBusy = false
                coverNote = com.tuxunchat.android.util.Str.get(
                    com.tuxunchat.android.R.string.moments_cover_read_failed
                )
                app.haptics.perform(HapticLevel.L4)
                return@launch
            }
            when (val outcome = app.profileRepo.uploadCover(jpeg)) {
                is MomentsOutcome.Ok -> {
                    com.tuxunchat.android.ui.common.RemoteImageCache.evict(coverPath)
                    coverBitmap = null
                    coverTick++
                    app.haptics.perform(HapticLevel.L2)
                    coverNote = com.tuxunchat.android.util.Str.get(
                        com.tuxunchat.android.R.string.moments_cover_done
                    )
                }
                MomentsOutcome.NeedsUpgrade ->
                    coverNote = com.tuxunchat.android.util.Str.get(
                        com.tuxunchat.android.R.string.moments_cover_needs_upgrade
                    )
                MomentsOutcome.NotConfigured ->
                    coverNote = com.tuxunchat.android.util.Str.get(
                        com.tuxunchat.android.R.string.moments_cover_not_configured
                    )
                is MomentsOutcome.Failed -> {
                    coverNote = outcome.message
                    app.haptics.perform(HapticLevel.L4)
                }
            }
            coverBusy = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(180.dp)
            .background(MaterialTheme.colorScheme.primaryContainer)
            .clickable {
                app.haptics.perform(HapticLevel.L1)
                com.tuxunchat.android.util.SafeLaunch.launch(
                    pickCover,
                    androidx.activity.result.PickVisualMediaRequest(
                        androidx.activity.result.contract.ActivityResultContracts
                            .PickVisualMedia.ImageOnly
                    )
                )
            }
    ) {
        val shownCover = coverBitmap
        if (shownCover != null) {
            Image(
                bitmap = shownCover,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(16.dp)
        ) {
            Text(
                text = when {
                    coverBusy -> stringResource(com.tuxunchat.android.R.string.moments_cover_uploading)
                    coverNote != null -> coverNote!!
                    shownCover == null -> stringResource(com.tuxunchat.android.R.string.moments_cover_set)
                    else -> stringResource(com.tuxunchat.android.R.string.moments_cover_change)
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
            )
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = 12.dp),
            horizontalAlignment = Alignment.End
        ) {
            AvatarBlock(
                displayName = profile.shownName,
                username = profile.username,
                size = 64,
                avatarPath = profile.avatarPath,
                localAvatarFile = if (profile.avatarPath == null) {
                    app.localAvatarFile()
                } else {
                    null
                }
            )
            Text(
                text = profile.shownName,
                style = MaterialTheme.typography.titleMedium,
                color = if (shownCover != null) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onPrimaryContainer
                },
                modifier = Modifier.padding(top = 6.dp)
            )
        }
    }
}

@Composable
internal fun MomentsSkeleton() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        repeat(3) {
            Card {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(16.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.6f)
                            .height(16.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                    )
                }
            }
        }
    }
}

@Composable
internal fun MomentCard(
    app: TuxunChatApp,
    item: MomentsLogic.FeedItem,
    author: Profile?,
    profiles: Map<String, Profile>,
    myId: String,
    zone: ZoneId,
    highlighted: Boolean,
    onLike: () -> Unit,
    onComment: () -> Unit,
    onDeleteMoment: () -> Unit,
    onDeleteComment: (MomentComment) -> Unit,
    onOpenImage: () -> Unit,
    onOpenVideo: () -> Unit,
    modifier: Modifier = Modifier
) {
    val moment = item.moment
    val timeLabels = com.tuxunchat.android.ui.common.rememberTimeLabels()
    val authorName = author?.shownName ?: stringResource(com.tuxunchat.android.R.string.moments_friend_fallback)
    val authorUsername = author?.username ?: moment.authorId
    var expanded by remember(moment.id) { mutableStateOf(false) }
    var actionsOpen by remember(moment.id) { mutableStateOf(false) }
    val cardColor by animateColorAsState(
        targetValue = if (highlighted) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surface
        },
        label = "momentHighlight"
    )
    val needsExpand = moment.body.length > 140

    Card(
        colors = CardDefaults.cardColors(containerColor = cardColor),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row {
                AvatarBlock(
                    displayName = authorName,
                    username = authorUsername,
                    size = 48,
                    avatarPath = author?.avatarPath
                )
                Column(modifier = Modifier.padding(start = 12.dp)) {
                    Text(
                        text = authorName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (moment.body.isNotBlank()) {
                        if (moment.spoiler) {
                            // Whole-body spoiler (§59.18): the
                            // noise cover until tapped; expansion
                            // does not apply under the cover.
                            com.tuxunchat.android.util.SpoilerText(
                                text = moment.body,
                                ranges = listOf(
                                    0..moment.body.length - 1
                                ),
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        } else {
                            // §74.6: a moment's body is long text —
                            // selectable for partial copy. The
                            // spoiler branch above stays copy-free
                            // until revealed, as everywhere.
                            androidx.compose.foundation.text.selection
                                .SelectionContainer {
                                    Text(
                                        text = moment.body,
                                        style = MaterialTheme.typography.bodyLarge,
                                        maxLines = if (expanded) Int.MAX_VALUE else 6,
                                        modifier = Modifier.padding(top = 4.dp)
                                    )
                                }
                        }
                        if (needsExpand && !moment.spoiler) {
                            TextButton(onClick = { expanded = !expanded }) {
                                Text(if (expanded) stringResource(com.tuxunchat.android.R.string.moments_collapse) else stringResource(com.tuxunchat.android.R.string.moments_expand))
                            }
                        }
                    }
                }
            }
            if (moment.imagePaths.isNotEmpty()) {
                MomentImageGrid(
                    app = app,
                    paths = moment.imagePaths,
                    onOpenImage = onOpenImage,
                    modifier = Modifier.padding(top = 10.dp)
                )
            }
            if (moment.videoPath != null) {
                MomentVideoTile(
                    app = app,
                    path = moment.videoPath,
                    durationSec = moment.videoDurationSec ?: 0,
                    onOpenVideo = onOpenVideo,
                    modifier = Modifier.padding(top = 10.dp)
                )
            }
            if (myId in moment.remindUserIds && moment.authorId != myId) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(top = 8.dp)
                ) {
                    Icon(
                        Icons.Filled.Campaign,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.size(4.dp))
                    Text(
                        stringResource(com.tuxunchat.android.R.string.moments_remind_label).format(authorName),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            if (moment.isPrivate && moment.authorId == myId) {
                Text(
                    stringResource(com.tuxunchat.android.R.string.moments_private_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp)
            ) {
                Text(
                    text = ChatLogic.listTimeLabel(
                        ChatLogic.parseIsoMs(moment.createdAt), zone,
                        System.currentTimeMillis(), timeLabels
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.weight(1f))
                if (moment.authorId == myId) {
                    TextButton(onClick = onDeleteMoment) {
                        Text(stringResource(com.tuxunchat.android.R.string.moments_delete), color = MaterialTheme.colorScheme.error)
                    }
                }
                IconButton(onClick = {
                    actionsOpen = !actionsOpen
                    app.haptics.perform(HapticLevel.L1)
                }) {
                    Icon(Icons.Filled.MoreHoriz, contentDescription = stringResource(com.tuxunchat.android.R.string.moments_actions))
                }
            }
            AnimatedVisibility(
                visible = actionsOpen,
                enter = fadeIn() + scaleIn(initialScale = 0.85f),
                exit = fadeOut() + scaleOut(targetScale = 0.85f)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.inverseSurface,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.padding(top = 4.dp)
                ) {
                    Row {
                        TextButton(onClick = {
                            actionsOpen = false
                            onLike()
                        }) {
                            Icon(
                                if (item.likedByMe) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                if (item.likedByMe) stringResource(com.tuxunchat.android.R.string.moments_unlike) else stringResource(com.tuxunchat.android.R.string.moments_like),
                                color = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier.padding(start = 6.dp)
                            )
                        }
                        TextButton(onClick = {
                            actionsOpen = false
                            onComment()
                        }) {
                            Icon(
                                Icons.Filled.ChatBubbleOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                stringResource(com.tuxunchat.android.R.string.moments_comment_action),
                                color = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier.padding(start = 6.dp)
                            )
                        }
                    }
                }
            }
            if (item.likes.isNotEmpty() || item.comments.isNotEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp)
                ) {
                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        if (item.likes.isNotEmpty()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Filled.Favorite,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = item.likes.joinToString(stringResource(com.tuxunchat.android.R.string.moments_list_separator)) { like ->
                                        com.tuxunchat.android.data.DisplayNames.nameOrUnknown(profiles[like.userId]?.shownName)
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.padding(start = 6.dp)
                                )
                            }
                        }
                        if (item.likes.isNotEmpty() && item.comments.isNotEmpty()) {
                            HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                        }
                        item.comments.forEach { comment ->
                            Row(verticalAlignment = Alignment.Top) {
                                Text(
                                    text = buildAnnotatedString {
                                        withStyle(
                                            SpanStyle(
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        ) {
                                            append(com.tuxunchat.android.data.DisplayNames.nameOrUnknown(profiles[comment.authorId]?.shownName))
                                        }
                                        append(stringResource(com.tuxunchat.android.R.string.moments_comment_separator))
                                        append(comment.body)
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f)
                                )
                                if (comment.authorId == myId) {
                                    TextButton(onClick = { onDeleteComment(comment) }) {
                                        Text(stringResource(com.tuxunchat.android.R.string.moments_delete))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MomentImageGrid(
    app: TuxunChatApp,
    paths: List<String>,
    onOpenImage: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (paths.size == 1) {
            MomentImageCell(app = app, path = paths[0], single = true, onOpenImage = onOpenImage)
            return@Column
        }
        val cols = if (paths.size == 2 || paths.size == 4) 2 else 3
        paths.chunked(cols).forEach { rowPaths ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                rowPaths.forEach { path ->
                    MomentImageCell(
                        app = app,
                        path = path,
                        single = false,
                        onOpenImage = onOpenImage,
                        modifier = Modifier.weight(1f)
                    )
                }
                repeat(cols - rowPaths.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun MomentImageCell(
    app: TuxunChatApp,
    path: String,
    single: Boolean,
    onOpenImage: () -> Unit,
    modifier: Modifier = Modifier
) {
    var bitmap by remember(path) { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember(path) { mutableStateOf(false) }
    // §49 F3: a failed cell can be tapped to retry, like the chat
    // image bubbles have always done — on a weak network a feed
    // cell that failed once no longer stays broken while visible.
    var retryTick by remember(path) { mutableIntStateOf(0) }
    LaunchedEffect(path, retryTick) {
        // Audit P2 (§32.6): ride the shared RemoteImageCache
        // pipeline (memory → disk → network, sampled decode at
        // 1024px) on a background dispatcher — the old code
        // re-downloaded the original and full-decoded it on the
        // main thread every time a cell recomposed.
        failed = false
        val decoded = kotlinx.coroutines.withContext(
            kotlinx.coroutines.Dispatchers.Default
        ) {
            com.tuxunchat.android.ui.common.RemoteImageCache.load(path)
        }
        if (decoded != null) {
            bitmap = decoded
        } else {
            failed = true
        }
    }
    val sized = if (single) {
        modifier.size(width = 220.dp, height = 165.dp)
    } else {
        modifier.aspectRatio(1f)
    }
    Box(
        modifier = sized
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(enabled = bitmap != null || failed) {
                val current = bitmap
                if (current != null) {
                    // §61 F7: through the single open() door —
                    // a moments photo carries no raw bytes, and
                    // must not inherit a previous viewing's.
                    ImageViewerState.open(
                        bitmap = current,
                        bytes = null,
                        saveAllowed = true,
                        title = com.tuxunchat.android.util.Str.get(
                            com.tuxunchat.android.R.string.moments_image
                        ),
                        secure = false
                    )
                    app.haptics.perform(HapticLevel.L1)
                    onOpenImage()
                } else if (failed) {
                    // §49 F3: tap a broken cell to load it again.
                    app.haptics.perform(HapticLevel.L1)
                    retryTick++
                }
            },
        contentAlignment = Alignment.Center
    ) {
        when {
            bitmap != null -> Image(
                bitmap = bitmap!!,
                contentDescription = stringResource(com.tuxunchat.android.R.string.moments_image),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            failed -> Icon(
                Icons.Filled.BrokenImage,
                contentDescription = stringResource(com.tuxunchat.android.R.string.moments_image_failed),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            else -> CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp
            )
        }
    }
}


/**
 * Video tile of a video moment (§18.8): a plain cover with a play
 * button and the duration; the bytes download only when tapped,
 * then the shared video player takes over.
 */
@Composable
private fun MomentVideoTile(
    app: TuxunChatApp,
    path: String,
    durationSec: Int,
    onOpenVideo: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    var loading by remember(path) { mutableStateOf(false) }
    var failed by remember(path) { mutableStateOf(false) }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable {
                if (loading) return@clickable
                loading = true
                failed = false
                scope.launch {
                    val bytes = app.moments.downloadVideo(path)
                    loading = false
                    if (bytes == null) {
                        failed = true
                    } else {
                        com.tuxunchat.android.ui.chats.VideoPlayerState.bytes = bytes
                        onOpenVideo()
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        when {
            loading -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp))
                Text(
                    stringResource(com.tuxunchat.android.R.string.moments_video_loading),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
            failed -> Text(
                stringResource(com.tuxunchat.android.R.string.moments_video_failed_load),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.error
            )
            else -> Icon(
                Icons.Filled.PlayArrow,
                contentDescription = null,
                modifier = Modifier.size(44.dp),
                tint = MaterialTheme.colorScheme.primary
            )
        }
        if (durationSec > 0) {
            Text(
                com.tuxunchat.android.util.VideoLimits.durationLabel(durationSec),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(10.dp)
            )
        }
    }
}
