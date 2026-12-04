package com.tuxunchat.android.ui.contacts

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Female
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Male
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.AuthorMomentsOutcome
import com.tuxunchat.android.data.GroupLogic
import com.tuxunchat.android.data.GroupsOutcome
import com.tuxunchat.android.data.MomentLike
import com.tuxunchat.android.data.MomentsLogic
import com.tuxunchat.android.data.MomentsOutcome
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.data.displayName
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.ui.common.GroupAvatar
import com.tuxunchat.android.ui.common.GroupDivider
import com.tuxunchat.android.ui.common.RemoteImageCache
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.ui.discover.MomentCard
import com.tuxunchat.android.ui.discover.MomentsSkeleton
import com.tuxunchat.android.ui.groups.GroupNeedsUpgradeState
import com.tuxunchat.android.util.HapticLevel
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One decorative moment thumbnail for the profile page's moments
 * row (§37.1): same RemoteImageCache pipeline as the feed cells.
 * A path that cannot be loaded just stays an empty tile — the row
 * never invents a placeholder image.
 */
@Composable
internal fun MomentThumb(path: String) {
    var bitmap by remember(path) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(path) {
        bitmap = withContext(Dispatchers.Default) { RemoteImageCache.load(path) }
    }
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
    ) {
        val current = bitmap
        if (current != null) {
            Image(
                bitmap = current,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

// ---- common groups (§37.2) ----

private sealed interface CommonGroupsUi {
    data object Loading : CommonGroupsUi
    data object NeedsUpgrade : CommonGroupsUi
    data class Failed(val message: String) : CommonGroupsUi
    data class Ready(val groups: List<GroupLogic.CommonGroup>) : CommonGroupsUi
}

/**
 * The groups I share with one friend (§37.2). Assembly is batched
 * in the repository — this page never loads members group by
 * group. Tapping a row opens that group chat.
 */
@Composable
fun CommonGroupsScreen(
    app: TuxunChatApp,
    userId: String,
    onOpenGroupChat: (String) -> Unit,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var ui by remember(userId) { mutableStateOf<CommonGroupsUi>(CommonGroupsUi.Loading) }
    var memberProfiles by remember(userId) {
        mutableStateOf<Map<String, Profile>>(emptyMap())
    }
    val notConfiguredText = stringResource(R.string.contacts_not_configured)
    val loadFailedText = stringResource(R.string.common_load_failed)

    suspend fun load() {
        ui = CommonGroupsUi.Loading
        try {
            when (val outcome = app.groups.commonGroupsWith(userId)) {
                is GroupsOutcome.Ok -> {
                    val ids = outcome.value.flatMap { it.memberIds }.distinct()
                    val loaded = app.friends.loadProfiles(ids)
                    if (loaded is RepoOutcome.Ok) memberProfiles = loaded.value
                    ui = CommonGroupsUi.Ready(outcome.value)
                }
                is GroupsOutcome.Failed -> ui = CommonGroupsUi.Failed(outcome.message)
                GroupsOutcome.NotConfigured -> ui = CommonGroupsUi.Failed(notConfiguredText)
                GroupsOutcome.NeedsUpgrade -> ui = CommonGroupsUi.NeedsUpgrade
            }
        } catch (e: Throwable) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            ui = CommonGroupsUi.Failed(loadFailedText)
        }
    }

    LaunchedEffect(userId) { load() }

    DetailScaffold(title = stringResource(R.string.profile_common_groups), onBack = onBack) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when (val state = ui) {
                CommonGroupsUi.Loading -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) { CircularProgressIndicator() }
                CommonGroupsUi.NeedsUpgrade -> GroupNeedsUpgradeState()
                is CommonGroupsUi.Failed -> EmptyState(
                    icon = Icons.Filled.WifiOff,
                    title = state.message,
                    subtitle = stringResource(R.string.contacts_check_network),
                    buttonText = stringResource(R.string.common_retry),
                    onButton = { scope.launch { load() } }
                )
                is CommonGroupsUi.Ready -> {
                    if (state.groups.isEmpty()) {
                        EmptyState(
                            icon = Icons.Filled.Groups,
                            title = stringResource(R.string.common_groups_empty_title),
                            subtitle = stringResource(R.string.common_groups_empty_sub)
                        )
                    } else {
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            itemsIndexed(state.groups, key = { _, item -> item.group.id }) { index, common ->
                                Column {
                                    ListItem(
                                        headlineContent = {
                                            Text(common.group.displayName)
                                        },
                                        supportingContent = {
                                            Text(
                                                stringResource(
                                                    R.string.picker_group_meta,
                                                    common.memberCount
                                                )
                                            )
                                        },
                                        leadingContent = {
                                            val members = common.memberIds
                                                .mapNotNull { memberProfiles[it] }
                                                .sortedByDescending {
                                                    it.id == common.group.ownerId
                                                }
                                            GroupAvatar(members = members, size = 52)
                                        },
                                        modifier = Modifier
                                            .animateItem()
                                            .clickableRow {
                                                app.haptics.perform(HapticLevel.L1)
                                                onOpenGroupChat(common.group.id)
                                            }
                                    )
                                    if (index < state.groups.lastIndex) {
                                        GroupDivider(72.dp)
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

// ---- one friend's moments (§37.3) ----

private sealed interface FriendMomentsUi {
    data object Loading : FriendMomentsUi
    data object Blocked : FriendMomentsUi
    data object NotConfigured : FriendMomentsUi
    data object NeedsUpgrade : FriendMomentsUi
    data class Failed(val message: String) : FriendMomentsUi
    data object Ready : FriendMomentsUi
}

/**
 * A single friend's moments (§37.3), reusing the feed's own card.
 * The permission gate lives in the repository: when it says no,
 * this page shows the blocked state and no moment was ever
 * fetched. Likes and comments ride the exact same repository
 * paths as the feed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FriendMomentsScreen(
    app: TuxunChatApp,
    myProfile: Profile,
    userId: String,
    highlightMomentId: String? = null,
    onOpenImage: () -> Unit,
    onOpenVideo: () -> Unit,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    var ui by remember(userId) { mutableStateOf<FriendMomentsUi>(FriendMomentsUi.Loading) }
    var feedItems by remember(userId) {
        mutableStateOf<List<MomentsLogic.FeedItem>>(emptyList())
    }
    var profiles by remember(userId) { mutableStateOf<Map<String, Profile>>(emptyMap()) }
    var authorProfile by remember(userId) { mutableStateOf<Profile?>(null) }
    // §76.7: when the friendship row was created (fallback for the
    // friend-days chip when this device never observed the
    // establishment itself).
    var friendshipCreatedMs by remember(userId) { mutableStateOf(0L) }
    var refreshing by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    var highlightId by remember(userId) { mutableStateOf<String?>(null) }
    var commentTarget by remember { mutableStateOf<String?>(null) }
    var commentText by remember { mutableStateOf("") }
    var commentError by remember { mutableStateOf<String?>(null) }
    // §158 F2: a send in flight — same double-tap guard as the
    // feed's comment bar (MomentsScreen): the input only clears
    // on success, so without this the same comment posts twice.
    var commentSending by remember { mutableStateOf(false) }
    val zone = remember { ZoneId.systemDefault() }
    val loadFailedText = stringResource(R.string.moments_load_failed)
    // §144 F1: the comment box on this page caps like the feed's —
    // §55.3 F6, the same 500-character ruler and the same copy.
    val tooLongCommentText = stringResource(
        R.string.input_too_long,
        com.tuxunchat.android.util.TextLimits.COMMENT_MAX
    )

    val remarksMap by app.remarks.remarks.collectAsState()
    val displayProfiles = remember(profiles, remarksMap) {
        profiles.mapValues { (id, p) ->
            com.tuxunchat.android.data.DisplayNames.withRemark(p, remarksMap[id])
        }
    }
    val title = authorProfile?.let {
        com.tuxunchat.android.data.DisplayNames.resolve(it, remarksMap[it.id])
    } ?: stringResource(R.string.main_moments)

    suspend fun load() {
        try {
            val friendships = when (val fr = app.friends.loadFriendships()) {
                is RepoOutcome.Ok -> fr.value
                else -> emptyList()
            }
            val pair = friendships.firstOrNull { row ->
                row.status == com.tuxunchat.android.data.Friendship.STATUS_ACCEPTED &&
                    ((row.requesterId == myProfile.id && row.addresseeId == userId) ||
                        (row.requesterId == userId && row.addresseeId == myProfile.id))
            }
            if (pair != null) {
                friendshipCreatedMs =
                    com.tuxunchat.android.data.ChatLogic.parseIsoMs(pair.createdAt) ?: 0L
            }
            if (authorProfile == null) {
                val loaded = app.friends.profileById(userId)
                if (loaded is RepoOutcome.Ok) authorProfile = loaded.value
            }
            when (val outcome = app.moments.loadAuthorMoments(userId, friendships)) {
                is AuthorMomentsOutcome.Ready -> {
                    feedItems = outcome.data.items
                    profiles = outcome.data.profiles
                    ui = FriendMomentsUi.Ready
                }
                AuthorMomentsOutcome.Blocked -> ui = FriendMomentsUi.Blocked
                is AuthorMomentsOutcome.Failed -> ui = FriendMomentsUi.Failed(outcome.message)
                AuthorMomentsOutcome.NotConfigured -> ui = FriendMomentsUi.NotConfigured
                AuthorMomentsOutcome.NeedsUpgrade -> ui = FriendMomentsUi.NeedsUpgrade
            }
        } catch (e: Throwable) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            ui = FriendMomentsUi.Failed(loadFailedText)
        }
    }

    LaunchedEffect(userId) { load() }

    // §104.1: a jump from the interaction inbox lands here with the
    // moment to scroll to and pulse-highlight — the same 1.8s pulse
    // as the feed. When the moment is not in this author's newest
    // hundred, nothing scrolls; the user is already on the right
    // person's page, which is the fallback's whole point.
    LaunchedEffect(highlightMomentId, feedItems, ui) {
        val target = highlightMomentId ?: return@LaunchedEffect
        if (ui != FriendMomentsUi.Ready) return@LaunchedEffect
        val index = feedItems.indexOfFirst { it.moment.id == target }
        if (index >= 0) {
            runCatching { listState.animateScrollToItem(1 + index) }
            highlightId = target
        }
    }

    LaunchedEffect(highlightId) {
        if (highlightId != null) {
            delay(1800)
            highlightId = null
        }
    }

    Scaffold(
        topBar = {
            // §81.1: the Ready state is full-bleed — the cover
            // header carries its own back button (reference 5404
            // has no title bar). The other states keep the bar.
            if (ui !is FriendMomentsUi.Ready) {
                TopAppBar(
                    title = { Text(title) },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.common_back)
                            )
                        }
                    }
                )
            }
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
                                placeholder = {
                                    Text(stringResource(R.string.moments_comment_hint))
                                },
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
                                    // §144 F1: same 500-character cap as
                                    // the feed's comment box (§55.3 F6) —
                                    // refused before anything is sent,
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
                                                    commentError = loadFailedText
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
                                Icon(
                                    Icons.Filled.Send,
                                    contentDescription = stringResource(
                                        R.string.moments_comment_send
                                    )
                                )
                            }
                            TextButton(onClick = {
                                commentTarget = null
                                commentText = ""
                                commentError = null
                            }) {
                                Text(stringResource(R.string.common_cancel))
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
                FriendMomentsUi.Loading -> MomentsSkeleton()
                FriendMomentsUi.Blocked -> EmptyState(
                    icon = Icons.Filled.VisibilityOff,
                    title = stringResource(R.string.friend_moments_blocked_title),
                    subtitle = stringResource(R.string.friend_moments_blocked_sub)
                )
                FriendMomentsUi.NotConfigured -> EmptyState(
                    icon = Icons.Filled.WifiOff,
                    title = stringResource(R.string.moments_feed_not_configured_title),
                    subtitle = stringResource(R.string.moments_feed_not_configured_sub)
                )
                FriendMomentsUi.NeedsUpgrade -> EmptyState(
                    icon = Icons.Filled.WifiOff,
                    title = stringResource(R.string.moments_feed_upgrade_title),
                    subtitle = stringResource(R.string.moments_feed_upgrade_sub),
                    buttonText = stringResource(R.string.retry),
                    onButton = {
                        ui = FriendMomentsUi.Loading
                        scope.launch { load() }
                    }
                )
                is FriendMomentsUi.Failed -> EmptyState(
                    icon = Icons.Filled.WifiOff,
                    title = state.message,
                    subtitle = stringResource(R.string.moments_feed_failed_sub),
                    buttonText = stringResource(R.string.retry),
                    onButton = {
                        ui = FriendMomentsUi.Loading
                        scope.launch { load() }
                    }
                )
                FriendMomentsUi.Ready -> PullToRefreshBox(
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
                    // §81.1: one scroll column — the cover header
                    // first, then the timeline in the left-date-
                    // column layout (the feed's own cards and
                    // interaction paths unchanged).
                    val convStates by app.chatStore.convStates.collectAsState()
                    val friendDays = remember(convStates, friendshipCreatedMs) {
                        val since = convStates[userId]?.friendNoticeMs
                            ?.takeIf { it > 0 } ?: friendshipCreatedMs
                        if (since > 0) {
                            ((System.currentTimeMillis() - since) / 86_400_000L)
                                .toInt() + 1
                        } else {
                            null
                        }
                    }
                    // §81.1: the timeline's day heads — the first
                    // item of each local day carries its date in
                    // the left column; the rest of that day leaves
                    // the column empty (WeChat reference 5404).
                    val dayHeads = remember(feedItems, zone) {
                        val seenDays = mutableSetOf<java.time.LocalDate>()
                        feedItems.map { item ->
                            val ms = com.tuxunchat.android.data.ChatLogic
                                .parseIsoMs(item.moment.createdAt) ?: 0L
                            val date = java.time.Instant.ofEpochMilli(ms)
                                .atZone(zone).toLocalDate()
                            if (seenDays.add(date)) date else null
                        }
                    }
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                        item(key = "fm-header") {
                            FriendMomentsCoverHeader(
                                app = app,
                                author = authorProfile,
                                displayName = title,
                                friendDays = friendDays,
                                onBack = onBack
                            )
                        }
                        if (feedItems.isEmpty()) {
                            // The gate passed and there is simply
                            // nothing yet.
                            item(key = "fm-empty") {
                                com.tuxunchat.android.ui.common.EmptyStateContent(
                                    icon = Icons.Filled.PhotoLibrary,
                                    title = stringResource(
                                        R.string.friend_moments_empty_title
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 32.dp, vertical = 40.dp)
                                )
                            }
                        }
                        itemsIndexed(
                            feedItems,
                            key = { _, it -> it.moment.id }
                        ) { index, item ->
                            Row(modifier = Modifier.fillMaxWidth()) {
                                FriendMomentDateColumn(
                                    date = dayHeads[index],
                                    zone = zone
                                )
                                Box(modifier = Modifier.weight(1f)) {
                                MomentCard(
                                    app = app,
                                    item = item,
                                    author = displayProfiles[item.moment.authorId],
                                    profiles = displayProfiles,
                                    myId = myProfile.id,
                                    zone = zone,
                                    highlighted = item.moment.id == highlightId,
                                    onLike = {
                                        scope.launch {
                                            val nowLiked = !item.likedByMe
                                            feedItems = feedItems.map { current ->
                                                if (current.moment.id != item.moment.id) {
                                                    current
                                                } else {
                                                    val likes = if (nowLiked) {
                                                        current.likes + MomentLike(
                                                            momentId = current.moment.id,
                                                            userId = myProfile.id
                                                        )
                                                    } else {
                                                        current.likes.filterNot {
                                                            it.userId == myProfile.id
                                                        }
                                                    }
                                                    current.copy(
                                                        likes = likes,
                                                        likedByMe = nowLiked
                                                    )
                                                }
                                            }
                                            app.haptics.perform(HapticLevel.L1)
                                            val result = app.moments.setLiked(
                                                item.moment.id, nowLiked
                                            )
                                            if (result !is MomentsOutcome.Ok) load()
                                        }
                                    },
                                    onComment = {
                                        commentTarget = item.moment.id
                                        commentText = ""
                                        commentError = null
                                        app.haptics.perform(HapticLevel.L1)
                                    },
                                    onDeleteMoment = {},
                                    onDeleteComment = { comment ->
                                        scope.launch {
                                            // §74.3: discarded outcome,
                                            // same fix as MomentsScreen.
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
                        }
                        item(key = "tail") { Spacer(modifier = Modifier.height(24.dp)) }
                    }
                }
            }
        }
    }
}

/**
 * The friend-moments cover header (§81.1, WeChat reference 5404):
 * the author's real cover full-bleed, the nickname in white at
 * the cover's lower right, the avatar square straddling the
 * cover's bottom-right corner, and the signature right-aligned
 * below it. No cover set (or a failed load) leaves a plain M3
 * colour field — never an invented picture. The chips and the
 * recent-photos strip of the §76.7 header are gone: the timeline
 * below is the content now.
 */
@Composable
private fun FriendMomentsCoverHeader(
    app: TuxunChatApp,
    author: Profile?,
    displayName: String,
    friendDays: Int?,
    onBack: () -> Unit
) {
    val coverPath = remember(author?.id) {
        author?.let {
            com.tuxunchat.android.util.ProfileMediaPaths.coverPath(it.id)
        }
    }
    var coverBitmap by remember(coverPath) {
        mutableStateOf(
            coverPath?.let {
                com.tuxunchat.android.ui.common.RemoteImageCache.cached(it)
            }
        )
    }
    LaunchedEffect(coverPath) {
        if (coverBitmap == null && coverPath != null) {
            runCatching {
                com.tuxunchat.android.ui.common.RemoteImageCache.load(coverPath)
            }.getOrNull()?.let { coverBitmap = it }
        }
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(264.dp)
        ) {
            val shown = coverBitmap
            if (shown != null) {
                Image(
                    bitmap = shown,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.primaryContainer)
                )
            }
            // Bottom scrim: the white name stays readable on any cover.
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(96.dp)
                    .background(
                        androidx.compose.ui.graphics.Brush.verticalGradient(
                            listOf(
                                androidx.compose.ui.graphics.Color.Transparent,
                                androidx.compose.ui.graphics.Color.Black
                                    .copy(alpha = 0.38f)
                            )
                        )
                    )
            )
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(4.dp)
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.common_back),
                    tint = androidx.compose.ui.graphics.Color.White
                )
            }
            Text(
                text = displayName,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = androidx.compose.ui.graphics.Color.White,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 116.dp, bottom = 12.dp)
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp)
                    .offset(y = 42.dp)
                    .size(84.dp)
                    .clip(RoundedCornerShape(8.dp))
            ) {
                com.tuxunchat.android.ui.common.AvatarBlock(
                    displayName = displayName,
                    username = author?.username ?: "",
                    size = 84,
                    avatarPath = author?.avatarPath
                )
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 50.dp, bottom = 8.dp),
            horizontalAlignment = Alignment.End
        ) {
            author?.bio?.takeIf { it.isNotBlank() }?.let { bio ->
                Text(
                    bio,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.End
                )
            }
            val meta = listOfNotNull(
                author?.region?.takeIf { it.isNotBlank() },
                friendDays?.let {
                    stringResource(R.string.friend_moments_friend_days, it)
                }
            )
            if (meta.isNotEmpty()) {
                Text(
                    meta.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
    }
}

/**
 * The timeline's left date column (§81.1, reference 5404): the
 * first item of a day carries the date — 今天/昨天 as one big
 * word, older days as a small month name over a big day number —
 * and the rest of the day leaves the column empty. The Moment
 * model carries no location, so the reference's location line
 * under the date has no data here and is omitted, not invented.
 */
@Composable
private fun FriendMomentDateColumn(
    date: java.time.LocalDate?,
    zone: ZoneId
) {
    val monthNames = androidx.compose.ui.res.stringArrayResource(
        R.array.friend_moments_months
    )
    Column(
        modifier = Modifier
            .width(88.dp)
            .padding(start = 16.dp, top = 16.dp)
    ) {
        if (date != null) {
            val today = remember(zone) { java.time.LocalDate.now(zone) }
            when (date) {
                today -> Text(
                    stringResource(R.string.friend_moments_today),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                today.minusDays(1) -> Text(
                    stringResource(R.string.friend_moments_yesterday),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                else -> {
                    Text(
                        monthNames.getOrElse(date.monthValue - 1) { "" },
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        date.dayOfMonth.toString(),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
