package com.tuxunchat.android.ui.main

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.GroupLogic
import com.tuxunchat.android.data.GroupRow
import com.tuxunchat.android.data.MomentsLogic
import com.tuxunchat.android.data.MomentsOutcome
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.Relations
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.ui.common.GroupAvatar
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.util.ContactGroup
import com.tuxunchat.android.util.ContactGroups
import com.tuxunchat.android.util.HapticLevel
import kotlinx.coroutines.launch
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.tuxunchat.android.data.ChatLogic
import java.time.ZoneId
import java.util.Base64
import kotlinx.coroutines.flow.first

private data class TabDef(val label: String, val icon: ImageVector)

private val TABS = listOf(
    TabDef("聊天", Icons.Filled.ChatBubble),
    TabDef("通讯录", Icons.Filled.Contacts),
    TabDef("发现", Icons.Filled.Explore),
    TabDef("我", Icons.Filled.Person)
)

@Composable
fun MainScreen(
    app: TuxunChatApp,
    profile: Profile,
    onOpenSearch: () -> Unit,
    onOpenAddFriend: () -> Unit,
    onOpenScan: () -> Unit,
    onOpenNewFriends: () -> Unit,
    onOpenMyQr: () -> Unit,
    onOpenMoments: () -> Unit,
    onOpenProfile: () -> Unit,
    onOpenFavorites: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenFriendProfile: (String) -> Unit,
    onOpenChat: (String) -> Unit,
    onOpenCreateGroup: () -> Unit,
    onOpenGroups: () -> Unit,
    onOpenGroupChat: (String) -> Unit
) {
    var tab by remember { mutableIntStateOf(0) }
    var pendingCount by remember { mutableIntStateOf(0) }
    var momentsUnseen by remember { mutableStateOf(false) }
    val oneToOneUnread by app.chat.totalUnread.collectAsState()
    val groupUnread by app.groups.totalGroupUnread.collectAsState()
    val totalUnread = oneToOneUnread + groupUnread

    // Chat sync (initial pull + realtime) starts with the main UI.
    LaunchedEffect(Unit) {
        app.chat.startSync()
        app.groups.startSync()
    }

    // Notification permission (Android 13+): asked exactly once —
    // a refusal is respected and never re-prompted.
    val notifPermissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { }
    LaunchedEffect(Unit) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
            !app.notifier.permissionGranted() &&
            !app.settings.notifPermissionAsked.first()
        ) {
            app.settings.setNotifPermissionAsked()
            notifPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // Moments unread dot: someone else's newest moment is newer than
    // the last time the user opened the feed.
    LaunchedEffect(Unit) {
        val outcome = app.moments.latestMoment()
        if (outcome is MomentsOutcome.Ok) {
            val latest = outcome.value
            if (latest != null && latest.authorId != profile.id) {
                val seen = app.settings.momentsLastSeenMs.first()
                momentsUnseen = MomentsLogic.hasUnseen(latest.createdAt, seen)
            }
        }
    }

    // Realtime trigger (§11.6): a moments INSERT re-runs the same
    // watermark check, so the Discover dot lights up live.
    LaunchedEffect(Unit) {
        app.moments.startWatching()
        app.moments.incomingMoments.collect { moment ->
            if (moment.authorId != profile.id) {
                val seen = app.settings.momentsLastSeenMs.first()
                if (MomentsLogic.hasUnseen(moment.createdAt, seen)) {
                    momentsUnseen = true
                }
            }
        }
    }

    // Refresh the contacts badge whenever the user lands on a tab
    // (covers first entry and coming back from handling requests).
    LaunchedEffect(tab) {
        val outcome = app.friends.loadFriendships()
        if (outcome is RepoOutcome.Ok) {
            pendingCount = Relations.pendingIncomingCount(profile.id, outcome.value)
        }
    }

    // C11: a friend request that arrives while the app is open bumps
    // the badge right away instead of waiting for a tab switch.
    val friendshipChanges by app.chat.friendshipChanges.collectAsState()
    LaunchedEffect(friendshipChanges) {
        if (friendshipChanges == 0) return@LaunchedEffect
        val outcome = app.friends.loadFriendships()
        if (outcome is RepoOutcome.Ok) {
            pendingCount = Relations.pendingIncomingCount(profile.id, outcome.value)
        }
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                TABS.forEachIndexed { index, def ->
                    NavigationBarItem(
                        selected = tab == index,
                        onClick = {
                            if (tab != index) {
                                tab = index
                                app.haptics.perform(HapticLevel.L1)
                            }
                        },
                        icon = {
                            val badgeCount = when (index) {
                                0 -> totalUnread
                                1 -> pendingCount
                                else -> 0
                            }
                            when {
                                badgeCount > 0 -> BadgedBox(
                                    badge = {
                                        Badge { Text(badgeCount.toString()) }
                                    }
                                ) {
                                    Icon(def.icon, contentDescription = def.label)
                                }
                                index == 2 && momentsUnseen -> BadgedBox(
                                    badge = { Badge() }
                                ) {
                                    Icon(def.icon, contentDescription = def.label)
                                }
                                else -> Icon(def.icon, contentDescription = def.label)
                            }
                        },
                        label = { Text(def.label) }
                    )
                }
            }
        }
    ) { padding ->
        Crossfade(
            targetState = tab,
            label = "mainTabs",
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) { current ->
            when (current) {
                0 -> ChatsTab(
                    app = app,
                    profile = profile,
                    onOpenSearch = onOpenSearch,
                    onOpenAddFriend = onOpenAddFriend,
                    onOpenScan = onOpenScan,
                    onGoContacts = { tab = 1 },
                    onOpenChat = onOpenChat,
                    onOpenCreateGroup = onOpenCreateGroup,
                    onOpenGroupChat = onOpenGroupChat
                )
                1 -> ContactsTab(
                    app = app,
                    profile = profile,
                    pendingCount = pendingCount,
                    onOpenNewFriends = onOpenNewFriends,
                    onOpenMyQr = onOpenMyQr,
                    onOpenScan = onOpenScan,
                    onOpenFriendProfile = onOpenFriendProfile,
                    onOpenGroups = onOpenGroups
                )
                2 -> DiscoverTab(
                    app = app,
                    profile = profile,
                    momentsUnseen = momentsUnseen,
                    onOpenMoments = {
                        momentsUnseen = false
                        onOpenMoments()
                    },
                    onOpenScan = onOpenScan,
                    onOpenSearch = onOpenSearch
                )
                else -> MeTab(
                    app = app,
                    profile = profile,
                    onOpenProfile = onOpenProfile,
                    onOpenMyQr = onOpenMyQr,
                    onOpenFavorites = onOpenFavorites,
                    onOpenSettings = onOpenSettings
                )
            }
        }
    }
}

/** One row of the merged conversation list: a peer chat or a group chat. */
private sealed interface MergedConv {
    val key: String
    val pinned: Boolean
    val lastMs: Long

    data class Peer(val summary: ChatLogic.ConversationSummary) : MergedConv {
        override val key: String get() = "peer-${summary.peerId}"
        override val pinned: Boolean get() = summary.pinned
        override val lastMs: Long get() = summary.lastMessage.createdMs
    }

    data class Group(val summary: GroupLogic.GroupConversationSummary) : MergedConv {
        override val key: String get() = "group-${summary.groupId}"
        override val pinned: Boolean get() = summary.pinned
        override val lastMs: Long get() = summary.lastMessage.createdMs
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatsTab(
    app: TuxunChatApp,
    profile: Profile,
    onOpenSearch: () -> Unit,
    onOpenAddFriend: () -> Unit,
    onOpenScan: () -> Unit,
    onGoContacts: () -> Unit,
    onOpenChat: (String) -> Unit,
    onOpenCreateGroup: () -> Unit,
    onOpenGroupChat: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var menuOpen by remember { mutableStateOf(false) }
    val messages by app.chatStore.messages.collectAsState()
    val convStates by app.chatStore.convStates.collectAsState()
    val storeLoaded by app.chatStore.loaded.collectAsState()
    var profiles by remember { mutableStateOf<Map<String, Profile>>(emptyMap()) }
    var friendIdSet by remember { mutableStateOf<Set<String>?>(null) }
    var refreshing by remember { mutableStateOf(false) }

    // Drafts (§13.4) and remarks (§13.2) drive the row rendering.
    val drafts by app.drafts.drafts.collectAsState()
    val remarksMap by app.remarks.remarks.collectAsState()

    // Group side of the merged conversation list (design card §10).
    val groupMessages by app.groupStore.messages.collectAsState()
    val groupLastRead by app.groupStore.lastReadMs.collectAsState()
    val groupConvStates by app.groupStore.convStates.collectAsState()
    val myGroups by app.groups.myGroups.collectAsState()
    var groupProfiles by remember {
        mutableStateOf<Map<String, Map<String, Profile>>>(emptyMap())
    }

    suspend fun loadProfiles() {
        val outcome = app.friends.loadFriendships()
        if (outcome is RepoOutcome.Ok) {
            val ids = Relations.friendIds(profile.id, outcome.value)
            friendIdSet = ids.toSet()
            val loaded = app.friends.loadProfiles(ids)
            if (loaded is RepoOutcome.Ok) profiles = loaded.value
        }
    }
    LaunchedEffect(Unit) { loadProfiles() }

    // C11: a friendship change (new request accepted elsewhere, a
    // friend added from another surface) refreshes the friend set
    // behind the conversation list too.
    val chatFriendshipChanges by app.chat.friendshipChanges.collectAsState()
    LaunchedEffect(chatFriendshipChanges) {
        if (chatFriendshipChanges > 0) loadProfiles()
    }

    // Member profiles per group, for the collage avatars and the
    // "sender: preview" prefix on group rows.
    LaunchedEffect(myGroups) {
        val result = mutableMapOf<String, Map<String, Profile>>()
        for (group in myGroups) {
            val members = app.groups.loadMembers(group.id)
            if (members is com.tuxunchat.android.data.GroupsOutcome.Ok) {
                val loaded = app.friends.loadProfiles(members.value.map { it.userId })
                if (loaded is RepoOutcome.Ok) result[group.id] = loaded.value
            }
        }
        if (result.isNotEmpty()) groupProfiles = result
    }

    val conversations = remember(messages, convStates, profile.id) {
        ChatLogic.buildConversations(messages, profile.id, convStates)
    }
    val groupConversations = remember(groupMessages, groupLastRead, groupConvStates, profile.id) {
        GroupLogic.buildGroupConversations(
            groupMessages, profile.id, groupLastRead, groupConvStates
        )
    }
    // One merged list: pinned first, then newest first — group and
    // one-to-one rows interleave purely by their last message time.
    val merged = remember(conversations, groupConversations) {
        val rows = mutableListOf<MergedConv>()
        conversations.forEach { rows += MergedConv.Peer(it) }
        groupConversations.forEach { rows += MergedConv.Group(it) }
        rows.sortedWith(
            compareByDescending<MergedConv> { it.pinned }
                .thenByDescending { it.lastMs }
                .thenBy { it.key }
        )
    }
    val zone = remember { ZoneId.systemDefault() }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("TuxunChat") },
            actions = {
                IconButton(onClick = {
                    app.haptics.perform(HapticLevel.L1)
                    onOpenSearch()
                }) {
                    Icon(Icons.Filled.Search, contentDescription = "搜索")
                }
                IconButton(onClick = {
                    app.haptics.perform(HapticLevel.L1)
                    menuOpen = true
                }) {
                    Icon(Icons.Filled.Add, contentDescription = "更多")
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("发起群聊") },
                        leadingIcon = { Icon(Icons.Filled.GroupAdd, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            onOpenCreateGroup()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("添加朋友") },
                        leadingIcon = { Icon(Icons.Filled.PersonAdd, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            onOpenAddFriend()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("扫一扫") },
                        leadingIcon = { Icon(Icons.Filled.QrCodeScanner, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            onOpenScan()
                        }
                    )
                }
            }
        )
        when {
            !storeLoaded -> Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) { CircularProgressIndicator() }
            merged.isEmpty() -> EmptyState(
                icon = Icons.Filled.ChatBubble,
                title = "还没有聊天",
                subtitle = "加个好友，就能开始第一段加密对话了",
                buttonText = "去加好友",
                onButton = {
                    app.haptics.perform(HapticLevel.L1)
                    onGoContacts()
                }
            )
            else -> PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = {
                    scope.launch {
                        refreshing = true
                        runCatching { app.chat.syncNow() }
                        runCatching { app.groups.refreshMyGroups() }
                        loadProfiles()
                        refreshing = false
                    }
                },
                modifier = Modifier.fillMaxSize()
            ) {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(merged, key = { it.key }) { row ->
                        when (row) {
                            is MergedConv.Peer -> ConversationRow(
                                app = app,
                                summary = row.summary,
                                peerProfile = profiles[row.summary.peerId],
                                remark = remarksMap[row.summary.peerId],
                                draft = drafts[
                                    com.tuxunchat.android.data.DraftLogic
                                        .peerKey(row.summary.peerId)
                                ],
                                peerState = Relations.peerConvState(
                                    row.summary.peerId, friendIdSet
                                ),
                                muted = convStates[row.summary.peerId]?.muted == true,
                                zone = zone,
                                onOpenChat = onOpenChat
                            )
                            is MergedConv.Group -> GroupConversationRow(
                                app = app,
                                myId = profile.id,
                                summary = row.summary,
                                muted = groupConvStates[row.summary.groupId]?.muted == true,
                                group = myGroups.firstOrNull { it.id == row.summary.groupId },
                                memberProfiles = groupProfiles[row.summary.groupId]
                                    ?: emptyMap(),
                                remarksMap = remarksMap,
                                draft = drafts[
                                    com.tuxunchat.android.data.DraftLogic
                                        .groupKey(row.summary.groupId)
                                ],
                                zone = zone,
                                onOpenGroupChat = onOpenGroupChat
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun ConversationRow(
    app: TuxunChatApp,
    summary: ChatLogic.ConversationSummary,
    peerProfile: Profile?,
    remark: String?,
    draft: String?,
    peerState: Relations.PeerConvState,
    muted: Boolean,
    zone: ZoneId,
    onOpenChat: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val dismissState = rememberSwipeToDismissBoxState()
    var menuOpen by remember { mutableStateOf(false) }
    val last = summary.lastMessage
    val peerKey = remember(peerProfile?.publicKey) {
        peerProfile?.publicKey?.takeIf { it.isNotBlank() }?.let {
            runCatching { Base64.getDecoder().decode(it) }.getOrNull()
        }
    }
    val summaryText = remember(last.id, last.ciphertext, peerKey) {
        when {
            last.isVideo() -> "[视频]"
            last.isVoice() -> "[语音]"
            last.isImage() -> "[图片]"
            peerKey != null -> app.chat.decryptEnvelope(last, peerKey)?.body
                ?: "这条消息解不开"
            else -> "这条消息解不开"
        }
    }
    // Remark wins over the nickname (§13.2).
    val shownName = peerProfile?.let {
        com.tuxunchat.android.data.DisplayNames.resolve(it, remark)
    } ?: "好友"
    val notFriend = peerState == Relations.PeerConvState.NOT_FRIEND

    LaunchedEffect(dismissState.currentValue) {
        when (dismissState.currentValue) {
            SwipeToDismissBoxValue.StartToEnd -> {
                app.chat.markRead(summary.peerId)
                dismissState.reset()
            }
            SwipeToDismissBoxValue.EndToStart -> {
                app.chatStore.updateConvState(summary.peerId) {
                    it.copy(hiddenUntilMs = System.currentTimeMillis())
                }
                dismissState.reset()
            }
            SwipeToDismissBoxValue.Settled -> Unit
        }
    }

    SwipeToDismissBox(
        state = dismissState,
        backgroundContent = {
            val direction = dismissState.dismissDirection
            val isDelete = direction == SwipeToDismissBoxValue.EndToStart
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        if (isDelete) {
                            MaterialTheme.colorScheme.errorContainer
                        } else {
                            MaterialTheme.colorScheme.primaryContainer
                        }
                    )
                    .padding(horizontal = 20.dp),
                contentAlignment = if (isDelete) Alignment.CenterEnd else Alignment.CenterStart
            ) {
                Text(
                    if (isDelete) "删除" else "标已读",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isDelete) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    }
                )
            }
        }
    ) {
        Surface(
            color = if (summary.pinned) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
            } else {
                MaterialTheme.colorScheme.surface
            }
        ) {
            Box {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .combinedClickable(
                            onClick = {
                                app.haptics.perform(HapticLevel.L1)
                                onOpenChat(summary.peerId)
                            },
                            onLongClick = { menuOpen = true }
                        )
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AvatarBlock(
                        displayName = shownName,
                        username = peerProfile?.username ?: summary.peerId,
                        size = 52,
                        avatarPath = peerProfile?.avatarPath
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                shownName,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (notFriend) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = MaterialTheme.colorScheme.errorContainer,
                                    modifier = Modifier.padding(end = 8.dp)
                                ) {
                                    Text(
                                        "已不是好友",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.padding(
                                            horizontal = 6.dp, vertical = 2.dp
                                        )
                                    )
                                }
                            }
                            Text(
                                ChatLogic.listTimeLabel(
                                    last.createdMs, zone, System.currentTimeMillis()
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (draft != null) {
                                // Draft marker wins over the last-message
                                // summary (§13.4), in red like WeChat.
                                Text(
                                    "[草稿] $draft",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            } else {
                                Text(
                                    summaryText,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            // Muted rows carry no red badge (§11.4): a
                            // quiet bell icon stands in its place.
                            if (muted) {
                                Icon(
                                    Icons.Filled.NotificationsOff,
                                    contentDescription = "消息免打扰",
                                    modifier = Modifier
                                        .padding(start = 8.dp)
                                        .size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else if (summary.unread > 0) {
                                Badge(
                                    modifier = Modifier.padding(start = 8.dp)
                                ) { Text(summary.unread.toString()) }
                            }
                        }
                    }
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(if (summary.pinned) "取消置顶" else "置顶") },
                        onClick = {
                            menuOpen = false
                            scope.launch {
                                app.chatStore.updateConvState(summary.peerId) {
                                    it.copy(pinned = !summary.pinned)
                                }
                            }
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(if (muted) "取消免打扰" else "消息免打扰") },
                        onClick = {
                            menuOpen = false
                            app.haptics.perform(HapticLevel.L2)
                            scope.launch {
                                app.chatStore.updateConvState(summary.peerId) {
                                    it.copy(muted = !muted)
                                }
                            }
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("标为已读") },
                        onClick = {
                            menuOpen = false
                            scope.launch { app.chat.markRead(summary.peerId) }
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("删除会话") },
                        onClick = {
                            menuOpen = false
                            scope.launch {
                                app.chatStore.updateConvState(summary.peerId) {
                                    it.copy(hiddenUntilMs = System.currentTimeMillis())
                                }
                            }
                        }
                    )
                }
            }
        }
    }
}

/** Group row of the merged conversation list: same gestures as the peer row. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun GroupConversationRow(
    app: TuxunChatApp,
    myId: String,
    summary: GroupLogic.GroupConversationSummary,
    muted: Boolean,
    group: GroupRow?,
    memberProfiles: Map<String, Profile>,
    remarksMap: Map<String, String>,
    draft: String?,
    zone: ZoneId,
    onOpenGroupChat: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val dismissState = rememberSwipeToDismissBoxState()
    var menuOpen by remember { mutableStateOf(false) }
    val last = summary.lastMessage
    val groupId = summary.groupId

    val basePreview = remember(last.id, last.ciphertext) {
        when {
            last.isVideo() -> "[视频]"
            last.isVoice() -> "[语音]"
            last.isImage() -> "[图片]"
            else -> app.groups.decryptEnvelope(last)?.body ?: "这条消息解不开"
        }
    }
    val sender = memberProfiles[last.senderId]
    val summaryText = if (last.senderId != myId && sender != null) {
        // Remark wins over the nickname (§13.2).
        "${com.tuxunchat.android.data.DisplayNames.resolve(sender, remarksMap[sender.id])}：$basePreview"
    } else {
        basePreview
    }
    val collageMembers = remember(memberProfiles, group?.ownerId) {
        val all = memberProfiles.values.toList()
        all.sortedByDescending { it.id == group?.ownerId }
    }

    LaunchedEffect(dismissState.currentValue) {
        when (dismissState.currentValue) {
            SwipeToDismissBoxValue.StartToEnd -> {
                app.groupStore.markRead(groupId)
                dismissState.reset()
            }
            SwipeToDismissBoxValue.EndToStart -> {
                app.groupStore.updateConvState(groupId) {
                    it.copy(hiddenUntilMs = System.currentTimeMillis())
                }
                dismissState.reset()
            }
            SwipeToDismissBoxValue.Settled -> Unit
        }
    }

    SwipeToDismissBox(
        state = dismissState,
        backgroundContent = {
            val direction = dismissState.dismissDirection
            val isDelete = direction == SwipeToDismissBoxValue.EndToStart
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        if (isDelete) {
                            MaterialTheme.colorScheme.errorContainer
                        } else {
                            MaterialTheme.colorScheme.primaryContainer
                        }
                    )
                    .padding(horizontal = 20.dp),
                contentAlignment = if (isDelete) Alignment.CenterEnd else Alignment.CenterStart
            ) {
                Text(
                    if (isDelete) "删除" else "标已读",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isDelete) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    }
                )
            }
        }
    ) {
        Surface(
            color = if (summary.pinned) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
            } else {
                MaterialTheme.colorScheme.surface
            }
        ) {
            Box {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .combinedClickable(
                            onClick = {
                                app.haptics.perform(HapticLevel.L1)
                                onOpenGroupChat(groupId)
                            },
                            onLongClick = { menuOpen = true }
                        )
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GroupAvatar(members = collageMembers, size = 52)
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                group?.name ?: "群聊",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                ChatLogic.listTimeLabel(
                                    last.createdMs, zone, System.currentTimeMillis()
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (draft != null) {
                                Text(
                                    "[草稿] $draft",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            } else {
                                Text(
                                    summaryText,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (muted) {
                                Icon(
                                    Icons.Filled.NotificationsOff,
                                    contentDescription = "消息免打扰",
                                    modifier = Modifier
                                        .padding(start = 8.dp)
                                        .size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else if (summary.unread > 0) {
                                Badge(
                                    modifier = Modifier.padding(start = 8.dp)
                                ) { Text(summary.unread.toString()) }
                            }
                        }
                    }
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(if (summary.pinned) "取消置顶" else "置顶") },
                        onClick = {
                            menuOpen = false
                            scope.launch {
                                app.groupStore.updateConvState(groupId) {
                                    it.copy(pinned = !summary.pinned)
                                }
                            }
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(if (muted) "取消免打扰" else "消息免打扰") },
                        onClick = {
                            menuOpen = false
                            app.haptics.perform(HapticLevel.L2)
                            scope.launch {
                                app.groupStore.updateConvState(groupId) {
                                    it.copy(muted = !muted)
                                }
                            }
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("标为已读") },
                        onClick = {
                            menuOpen = false
                            scope.launch { app.groupStore.markRead(groupId) }
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("删除会话") },
                        onClick = {
                            menuOpen = false
                            scope.launch {
                                app.groupStore.updateConvState(groupId) {
                                    it.copy(hiddenUntilMs = System.currentTimeMillis())
                                }
                            }
                        }
                    )
                }
            }
        }
    }
}

private sealed interface ContactsUi {
    data object Loading : ContactsUi
    data class Failed(val message: String) : ContactsUi
    data class Loaded(val groups: List<ContactGroup>) : ContactsUi
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ContactsTab(
    app: TuxunChatApp,
    profile: Profile,
    pendingCount: Int,
    onOpenNewFriends: () -> Unit,
    onOpenMyQr: () -> Unit,
    onOpenScan: () -> Unit,
    onOpenFriendProfile: (String) -> Unit,
    onOpenGroups: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var ui by remember { mutableStateOf<ContactsUi>(ContactsUi.Loading) }
    // Remarks rename + re-sort the contact list live (§13.2).
    val remarksMap by app.remarks.remarks.collectAsState()

    suspend fun load() {
        when (val outcome = app.friends.loadFriendships()) {
            is RepoOutcome.Ok -> {
                val ids = Relations.friendIds(profile.id, outcome.value)
                when (val profiles = app.friends.loadProfiles(ids)) {
                    is RepoOutcome.Ok -> {
                        ui = ContactsUi.Loaded(
                            ContactGroups.group(
                                profiles.value.values.map { p ->
                                    com.tuxunchat.android.data.DisplayNames
                                        .withRemark(p, remarksMap[p.id])
                                }
                            )
                        )
                    }
                    is RepoOutcome.Failed -> ui = ContactsUi.Failed(profiles.message)
                    RepoOutcome.NotConfigured ->
                        ui = ContactsUi.Failed("服务器还没配置好，暂时看不了好友")
                }
            }
            is RepoOutcome.Failed -> ui = ContactsUi.Failed(outcome.message)
            RepoOutcome.NotConfigured ->
                ui = ContactsUi.Failed("服务器还没配置好，暂时看不了好友")
        }
    }

    LaunchedEffect(remarksMap) { load() }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("通讯录") })
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Column {
                ListItem(
                    headlineContent = { Text("新的朋友") },
                    leadingContent = {
                        Icon(Icons.Filled.PersonAdd, contentDescription = null)
                    },
                    trailingContent = {
                        if (pendingCount > 0) {
                            Badge { Text(pendingCount.toString()) }
                        }
                    },
                    modifier = Modifier.clickableRow {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenNewFriends()
                    }
                )
                ListItem(
                    headlineContent = { Text("群聊") },
                    leadingContent = {
                        Icon(Icons.Filled.Groups, contentDescription = null)
                    },
                    modifier = Modifier.clickableRow {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenGroups()
                    }
                )
                ListItem(
                    headlineContent = { Text("我的二维码") },
                    leadingContent = {
                        Icon(Icons.Filled.QrCode, contentDescription = null)
                    },
                    modifier = Modifier.clickableRow {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenMyQr()
                    }
                )
            }
        }
        Box(modifier = Modifier.weight(1f)) {
            when (val state = ui) {
                ContactsUi.Loading -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) { CircularProgressIndicator() }
                is ContactsUi.Failed -> EmptyState(
                    icon = Icons.Filled.WifiOff,
                    title = state.message,
                    subtitle = "检查一下网络，或者等会儿再试",
                    buttonText = "重试",
                    onButton = {
                        ui = ContactsUi.Loading
                        scope.launch { load() }
                    }
                )
                is ContactsUi.Loaded -> {
                    if (state.groups.isEmpty()) {
                        EmptyState(
                            icon = Icons.Filled.Contacts,
                            title = "还没有好友",
                            subtitle = "扫对方的二维码，或者搜用户名把人加上",
                            buttonText = "扫码加好友",
                            onButton = {
                                app.haptics.perform(HapticLevel.L1)
                                onOpenScan()
                            }
                        )
                    } else {
                        GroupedFriendList(
                            app = app,
                            groups = state.groups,
                            onOpenFriendProfile = onOpenFriendProfile
                        )
                    }
                }
            }
        }
    }
}

/** Friend list with sticky letter headers and a tappable/draggable index bar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GroupedFriendList(
    app: TuxunChatApp,
    groups: List<ContactGroup>,
    onOpenFriendProfile: (String) -> Unit
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // Flat position of each section's header inside the LazyColumn.
    val sectionStart = remember(groups) {
        val map = mutableMapOf<String, Int>()
        var index = 0
        for (group in groups) {
            map[group.letter] = index
            index += 1 + group.friends.size
        }
        map
    }
    var activeLetter by remember { mutableStateOf<String?>(null) }

    fun jumpTo(letter: String) {
        val target = sectionStart[letter] ?: return
        if (activeLetter != letter) {
            activeLetter = letter
            app.haptics.perform(HapticLevel.L1)
        }
        scope.launch { listState.animateScrollToItem(target) }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize()
        ) {
            for (group in groups) {
                stickyHeader(key = "h-" + group.letter) {
                    Text(
                        text = group.letter,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surface)
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                    )
                }
                items(group.friends, key = { it.id }) { friend ->
                    ListItem(
                        headlineContent = { Text(friend.shownName) },
                        supportingContent = { Text("用户名：${friend.username}") },
                        leadingContent = {
                            AvatarBlock(
                                displayName = friend.shownName,
                                username = friend.username,
                                size = 48,
                                avatarPath = friend.avatarPath
                            )
                        },
                        modifier = Modifier
                            .animateItem()
                            .clickableRow {
                                app.haptics.perform(HapticLevel.L1)
                                onOpenFriendProfile(friend.id)
                            }
                    )
                }
            }
        }
        // Alphabet index bar: tap a letter, or drag across letters.
        var barHeightPx by remember { mutableIntStateOf(0) }
        val letters = groups.map { it.letter }
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 4.dp)
                .onSizeChanged { barHeightPx = it.height }
                .pointerInput(letters) {
                    detectVerticalDragGestures { change, _ ->
                        if (barHeightPx > 0 && letters.isNotEmpty()) {
                            val slot = barHeightPx.toFloat() / letters.size
                            val idx = (change.position.y / slot)
                                .toInt()
                                .coerceIn(0, letters.lastIndex)
                            jumpTo(letters[idx])
                        }
                    }
                },
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            for (letter in letters) {
                // The visual dot stays 22dp, but the tap slot is a
                // 36x24dp area and the whole bar also drags (§14.1).
                Box(
                    modifier = Modifier
                        .size(width = 36.dp, height = 24.dp)
                        .clickableRow { jumpTo(letter) },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(
                                if (letter == activeLetter) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                                }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = letter,
                            style = MaterialTheme.typography.labelSmall,
                            textAlign = TextAlign.Center,
                            color = if (letter == activeLetter) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DiscoverTab(
    app: TuxunChatApp,
    profile: Profile,
    momentsUnseen: Boolean,
    onOpenMoments: () -> Unit,
    onOpenScan: () -> Unit,
    onOpenSearch: () -> Unit
) {
    var latestAuthor by remember { mutableStateOf<Profile?>(null) }

    // Preview on the moments row: avatar of whoever posted last.
    LaunchedEffect(Unit) {
        val outcome = app.moments.latestMoment()
        if (outcome is MomentsOutcome.Ok) {
            val latest = outcome.value
            if (latest != null && latest.authorId != profile.id) {
                val author = app.friends.profileById(latest.authorId)
                if (author is RepoOutcome.Ok) latestAuthor = author.value
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("发现") })
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Card {
                ListItem(
                    headlineContent = { Text("朋友圈") },
                    supportingContent = { Text("看看朋友们最近在忙什么") },
                    leadingContent = {
                        Icon(Icons.Filled.PhotoLibrary, contentDescription = null)
                    },
                    trailingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (momentsUnseen) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.error)
                                )
                            }
                            val author = latestAuthor
                            if (author != null) {
                                AvatarBlock(
                                    displayName = app.displayName(author),
                                    username = author.username,
                                    size = 36,
                                    avatarPath = author.avatarPath,
                                    modifier = Modifier.padding(start = 8.dp)
                                )
                            }
                        }
                    },
                    modifier = Modifier.clickableRow {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenMoments()
                    }
                )
            }
            Card {
                Column {
                    ListItem(
                        headlineContent = { Text("扫一扫") },
                        supportingContent = { Text("扫好友的二维码加好友") },
                        leadingContent = {
                            Icon(Icons.Filled.QrCodeScanner, contentDescription = null)
                        },
                        modifier = Modifier.clickableRow {
                            app.haptics.perform(HapticLevel.L1)
                            onOpenScan()
                        }
                    )
                    ListItem(
                        headlineContent = { Text("搜一搜") },
                        supportingContent = { Text("搜联系人和聊天记录") },
                        leadingContent = {
                            Icon(Icons.Filled.Search, contentDescription = null)
                        },
                        modifier = Modifier.clickableRow {
                            app.haptics.perform(HapticLevel.L1)
                            onOpenSearch()
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MeTab(
    app: TuxunChatApp,
    profile: Profile,
    onOpenProfile: () -> Unit,
    onOpenMyQr: () -> Unit,
    onOpenFavorites: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("我") })
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Card {
                ListItem(
                    headlineContent = { Text(profile.shownName) },
                    supportingContent = { Text("用户名：${profile.username}") },
                    leadingContent = {
                        AvatarBlock(
                            displayName = profile.shownName,
                            username = profile.username,
                            size = 56,
                            avatarPath = profile.avatarPath,
                            localAvatarFile = if (profile.avatarPath == null) {
                                app.localAvatarFile()
                            } else {
                                null
                            }
                        )
                    },
                    trailingContent = {
                        Icon(Icons.Filled.QrCode, contentDescription = "我的二维码")
                    },
                    modifier = Modifier.clickableRow {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenProfile()
                    }
                )
            }
            Card {
                Column {
                    ListItem(
                        headlineContent = { Text("我的二维码") },
                        leadingContent = {
                            Icon(Icons.Filled.QrCode, contentDescription = null)
                        },
                        modifier = Modifier.clickableRow {
                            app.haptics.perform(HapticLevel.L1)
                            onOpenMyQr()
                        }
                    )
                    ListItem(
                        headlineContent = { Text("收藏") },
                        supportingContent = { Text("长按消息收藏的文字、图片和语音") },
                        leadingContent = {
                            Icon(Icons.Filled.Star, contentDescription = null)
                        },
                        modifier = Modifier.clickableRow {
                            app.haptics.perform(HapticLevel.L1)
                            onOpenFavorites()
                        }
                    )
                    ListItem(
                        headlineContent = { Text("设置") },
                        leadingContent = {
                            Icon(Icons.Filled.Settings, contentDescription = null)
                        },
                        modifier = Modifier.clickableRow {
                            app.haptics.perform(HapticLevel.L1)
                            onOpenSettings()
                        }
                    )
                }
            }
            Text(
                text = if (profile.activated) "账号已激活" else "账号还没激活",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
