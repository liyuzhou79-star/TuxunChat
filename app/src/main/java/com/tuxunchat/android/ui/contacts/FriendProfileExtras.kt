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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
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
    var commentTarget by remember { mutableStateOf<String?>(null) }
    var commentText by remember { mutableStateOf("") }
    var commentError by remember { mutableStateOf<String?>(null) }
    val zone = remember { ZoneId.systemDefault() }
    val loadFailedText = stringResource(R.string.moments_load_failed)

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

    Scaffold(
        topBar = {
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
                                    val target = commentTarget ?: return@IconButton
                                    val body = commentText.trim()
                                    if (body.isEmpty()) return@IconButton
                                    scope.launch {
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
                                    }
                                }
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
                    // §76.7: one scroll column — the profile header
                    // first, then the feed grouped by month (the
                    // feed's own cards and paths unchanged).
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
                    val grouped = remember(feedItems, zone) {
                        feedItems.groupBy { item ->
                            val ms = com.tuxunchat.android.data.ChatLogic
                                .parseIsoMs(item.moment.createdAt) ?: 0L
                            java.time.YearMonth.from(
                                java.time.Instant.ofEpochMilli(ms).atZone(zone)
                            )
                        }
                    }
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        item(key = "fm-header") {
                            FriendMomentsHeader(
                                app = app,
                                author = authorProfile,
                                displayName = title,
                                friendDays = friendDays,
                                totalCount = feedItems.size,
                                recentPaths = feedItems
                                    .flatMap { it.moment.imagePaths }
                                    .take(4),
                                onOpenImage = onOpenImage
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
                        grouped.forEach { (month, monthItems) ->
                            item(key = "fm-month-$month") {
                                Text(
                                    text = stringResource(
                                        R.string.friend_moments_month,
                                        month.year, month.monthValue
                                    ),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(
                                        horizontal = 16.dp, vertical = 10.dp
                                    )
                                )
                            }
                            items(monthItems, key = { it.moment.id }) { item ->
                                MomentCard(
                                    app = app,
                                    item = item,
                                    author = displayProfiles[item.moment.authorId],
                                    profiles = displayProfiles,
                                    myId = myProfile.id,
                                    zone = zone,
                                    highlighted = false,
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
                        item(key = "tail") { Spacer(modifier = Modifier.height(24.dp)) }
                    }
                }
            }
        }
    }
}

/**
 * The friend-moments header (§76.7). The layout rhythm follows
 * the only WeChat references the 站长 supplied: the profile
 * page's header (big avatar left, name with a gender mark, the
 * TChatID and region as grey lines under the name) and its
 * moments entry row (up to four recent thumbnails). There is NO
 * WeChat reference for this feed page itself, so there is no
 * invented cover-photo header — the chips (friend days, post
 * count) and the month grouping below are this app's own M3
 * elements, named as such in the delivery report.
 */
@Composable
private fun FriendMomentsHeader(
    app: TuxunChatApp,
    author: Profile?,
    displayName: String,
    friendDays: Int?,
    totalCount: Int,
    recentPaths: List<String>,
    onOpenImage: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            com.tuxunchat.android.ui.common.AvatarBlock(
                displayName = displayName,
                username = author?.username ?: "",
                size = 64,
                avatarPath = author?.avatarPath
            )
            Spacer(Modifier.width(14.dp))
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        displayName,
                        style = MaterialTheme.typography.titleLarge
                    )
                    if (author?.gender == Profile.GENDER_MALE) {
                        Icon(
                            Icons.Filled.Male,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .padding(start = 6.dp)
                                .size(18.dp)
                        )
                    }
                    if (author?.gender == Profile.GENDER_FEMALE) {
                        Icon(
                            Icons.Filled.Female,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier
                                .padding(start = 6.dp)
                                .size(18.dp)
                        )
                    }
                }
                Text(
                    stringResource(
                        R.string.friend_moments_id_line,
                        author?.shownTChatId ?: ""
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                author?.region?.takeIf { it.isNotBlank() }?.let { region ->
                    Text(
                        stringResource(R.string.friend_moments_region_line, region),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        author?.bio?.takeIf { it.isNotBlank() }?.let { bio ->
            Spacer(Modifier.height(10.dp))
            Text(bio, style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (friendDays != null) {
                androidx.compose.material3.AssistChip(
                    onClick = {},
                    label = {
                        Text(
                            stringResource(
                                R.string.friend_moments_friend_days, friendDays
                            )
                        )
                    },
                    leadingIcon = {
                        Icon(
                            Icons.Filled.Groups,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                )
            }
            androidx.compose.material3.AssistChip(
                onClick = {},
                label = {
                    Text(
                        stringResource(R.string.friend_moments_total, totalCount)
                    )
                },
                leadingIcon = {
                    Icon(
                        Icons.Filled.PhotoLibrary,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                }
            )
        }
        if (recentPaths.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            Text(
                stringResource(R.string.friend_moments_recent),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                recentPaths.forEach { path ->
                    FriendMomentThumb(app = app, path = path, onOpenImage = onOpenImage)
                }
            }
        }
    }
}

/** One recent-photo thumbnail in the header (§76.7). */
@Composable
private fun FriendMomentThumb(
    app: TuxunChatApp,
    path: String,
    onOpenImage: () -> Unit
) {
    var bitmap by remember(path) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(path) {
        bitmap = kotlinx.coroutines.withContext(
            kotlinx.coroutines.Dispatchers.Default
        ) {
            RemoteImageCache.load(path)
        }
    }
    Box(
        modifier = Modifier
            .size(64.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(enabled = bitmap != null) {
                val current = bitmap ?: return@clickable
                com.tuxunchat.android.ui.chats.ImageViewerState.open(
                    bitmap = current,
                    bytes = null,
                    saveAllowed = true,
                    title = com.tuxunchat.android.util.Str.get(
                        R.string.moments_image
                    ),
                    secure = false
                )
                app.haptics.perform(
                    com.tuxunchat.android.util.HapticLevel.L1
                )
                onOpenImage()
            },
        contentAlignment = Alignment.Center
    ) {
        val current = bitmap
        if (current != null) {
            Image(
                bitmap = current,
                contentDescription = stringResource(R.string.moments_image),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                Icons.Filled.PhotoLibrary,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
