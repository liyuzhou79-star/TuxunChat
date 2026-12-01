package com.tuxunchat.android.ui.groups

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.GroupRow
import com.tuxunchat.android.data.GroupsOutcome
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.Relations
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.ui.common.GroupAvatar
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.util.HapticLevel
import kotlinx.coroutines.launch

/** The "还差一步" full-page state used by every group entry point before schema-v3 runs. */
@Composable
fun GroupNeedsUpgradeState() {
    EmptyState(
        icon = Icons.Filled.Groups,
        title = "群聊还差一步",
        subtitle = "服务器还没开通群聊的表（需要先跑 schema-v3.sql），跑完就能建群聊天了"
    )
}

private sealed interface FriendsUi {
    data object Loading : FriendsUi
    data class Failed(val message: String) : FriendsUi
    data object NotConfigured : FriendsUi
    data class Loaded(val friends: List<Profile>) : FriendsUi
}

/** Loads my accepted friends as profiles; shared by the create/invite pickers. */
@Composable
private fun rememberFriends(app: TuxunChatApp, myId: String): FriendsUi {
    var ui by remember { mutableStateOf<FriendsUi>(FriendsUi.Loading) }
    LaunchedEffect(Unit) {
        when (val outcome = app.friends.loadFriendships()) {
            is RepoOutcome.Ok -> {
                val ids = Relations.friendIds(myId, outcome.value)
                when (val profiles = app.friends.loadProfiles(ids)) {
                    is RepoOutcome.Ok -> ui = FriendsUi.Loaded(
                        profiles.value.values.sortedBy { it.shownName }
                    )
                    is RepoOutcome.Failed -> ui = FriendsUi.Failed(profiles.message)
                    RepoOutcome.NotConfigured -> ui = FriendsUi.NotConfigured
                }
            }
            is RepoOutcome.Failed -> ui = FriendsUi.Failed(outcome.message)
            RepoOutcome.NotConfigured -> ui = FriendsUi.NotConfigured
        }
    }
    return ui
}

/**
 * Friend multi-picker (create-group and invite share it): checkbox
 * rows, a live count in the confirm button, proper empty/failed
 * states. [excludeIds] are greyed out as "已在群里" on the invite page.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FriendMultiPicker(
    app: TuxunChatApp,
    myProfile: Profile,
    title: String,
    excludeIds: Set<String> = emptySet(),
    minSelection: Int,
    confirmLabel: (Int) -> String,
    onConfirm: (List<String>) -> Unit,
    onBack: () -> Unit
) {
    val ui = rememberFriends(app, myProfile.id)
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        },
        bottomBar = {
            if (ui is FriendsUi.Loaded && ui.friends.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                ) {
                    Button(
                        onClick = { onConfirm(selected.toList()) },
                        enabled = selected.size >= minSelection,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(confirmLabel(selected.size))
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
                FriendsUi.Loading -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) { CircularProgressIndicator() }
                FriendsUi.NotConfigured -> EmptyState(
                    icon = Icons.Filled.WifiOff,
                    title = "服务器还没配置好",
                    subtitle = "填好服务器钥匙后，好友和群聊就能用了"
                )
                is FriendsUi.Failed -> EmptyState(
                    icon = Icons.Filled.WifiOff,
                    title = state.message,
                    subtitle = "检查一下网络，或者等会儿再试"
                )
                is FriendsUi.Loaded -> {
                    if (state.friends.isEmpty()) {
                        EmptyState(
                            icon = Icons.Filled.People,
                            title = "还没有好友",
                            subtitle = "先加几位好友，才能拉他们进群",
                            buttonText = "去加好友",
                            onButton = onBack
                        )
                    } else {
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            items(state.friends, key = { it.id }) { friend ->
                                val inGroup = friend.id in excludeIds
                                ListItem(
                                    headlineContent = { Text(friend.shownName) },
                                    supportingContent = {
                                        Text(
                                            if (inGroup) {
                                                "已在群里"
                                            } else {
                                                "用户名：${friend.username}"
                                            }
                                        )
                                    },
                                    leadingContent = {
                                        AvatarBlock(
                                            displayName = friend.shownName,
                                            username = friend.username,
                                            size = 48,
                                            avatarPath = friend.avatarPath
                                        )
                                    },
                                    trailingContent = {
                                        Checkbox(
                                            checked = friend.id in selected,
                                            onCheckedChange = { checked ->
                                                app.haptics.perform(HapticLevel.L1)
                                                selected = if (checked) {
                                                    selected + friend.id
                                                } else {
                                                    selected - friend.id
                                                }
                                            },
                                            enabled = !inGroup
                                        )
                                    },
                                    modifier = Modifier
                                        .animateItem()
                                        .clickableRow {
                                            if (!inGroup) {
                                                app.haptics.perform(HapticLevel.L1)
                                                selected = if (friend.id in selected) {
                                                    selected - friend.id
                                                } else {
                                                    selected + friend.id
                                                }
                                            }
                                        }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Create-group page: pick at least two friends, one tap builds the group. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateGroupScreen(
    app: TuxunChatApp,
    myProfile: Profile,
    onCreated: (String) -> Unit,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var working by remember { mutableStateOf(false) }
    var needsUpgrade by remember { mutableStateOf(false) }

    if (needsUpgrade) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("发起群聊") },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                        }
                    }
                )
            }
        ) { padding ->
            Box(modifier = Modifier.fillMaxSize().padding(padding)) {
                GroupNeedsUpgradeState()
            }
        }
        return
    }

    Box(modifier = Modifier.fillMaxSize()) {
        FriendMultiPicker(
            app = app,
            myProfile = myProfile,
            title = "发起群聊",
            minSelection = 2,
            confirmLabel = { count ->
                when {
                    working -> "正在建群…"
                    count < 2 -> "再选至少 2 位好友"
                    else -> "完成建群（${count + 1} 人）"
                }
            },
            onConfirm = { picked ->
                if (working) return@FriendMultiPicker
                working = true
                scope.launch {
                    when (val outcome = app.groups.createGroup(picked)) {
                        is GroupsOutcome.Ok -> {
                            app.haptics.perform(HapticLevel.L3)
                            onCreated(outcome.value)
                        }
                        is GroupsOutcome.Failed -> {
                            working = false
                            app.haptics.perform(HapticLevel.L4)
                            snackbar.showSnackbar(outcome.message)
                        }
                        GroupsOutcome.NotConfigured -> {
                            working = false
                            app.haptics.perform(HapticLevel.L4)
                            snackbar.showSnackbar("服务器还没配置好")
                        }
                        GroupsOutcome.NeedsUpgrade -> {
                            working = false
                            needsUpgrade = true
                        }
                    }
                }
            },
            onBack = onBack
        )
        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier.align(Alignment.BottomCenter)
        )
    }
}

/** My groups: every group I belong to, puzzle avatar + name + member count. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupListScreen(
    app: TuxunChatApp,
    myProfile: Profile,
    onOpenGroupChat: (String) -> Unit,
    onOpenCreateGroup: () -> Unit,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf<String?>(null) }
    var needsUpgrade by remember { mutableStateOf(false) }
    val groups by app.groups.myGroups.collectAsState()
    var memberProfiles by remember { mutableStateOf<Map<String, List<Profile>>>(emptyMap()) }
    var memberCounts by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }

    suspend fun load() {
        loading = true
        failed = null
        when (val outcome = app.groups.refreshMyGroups()) {
            is GroupsOutcome.Ok -> {
                val profiles = mutableMapOf<String, List<Profile>>()
                val counts = mutableMapOf<String, Int>()
                for (group in outcome.value) {
                    val members = app.groups.loadMembers(group.id)
                    if (members is GroupsOutcome.Ok) {
                        counts[group.id] = members.value.size
                        val loaded = app.friends.loadProfiles(members.value.map { it.userId })
                        if (loaded is RepoOutcome.Ok) {
                            val byJoinOrder = members.value.mapNotNull { loaded.value[it.userId] }
                            // Owner first, the rest by join order — the collage order of §10.
                            profiles[group.id] = byJoinOrder.sortedByDescending {
                                it.id == group.ownerId
                            }
                        }
                    }
                }
                memberProfiles = profiles
                memberCounts = counts
                loading = false
            }
            is GroupsOutcome.Failed -> {
                failed = outcome.message
                loading = false
            }
            GroupsOutcome.NotConfigured -> {
                failed = "服务器还没配置好"
                loading = false
            }
            GroupsOutcome.NeedsUpgrade -> {
                needsUpgrade = true
                loading = false
            }
        }
    }

    LaunchedEffect(Unit) { load() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("群聊") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when {
                needsUpgrade -> GroupNeedsUpgradeState()
                loading -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) { CircularProgressIndicator() }
                failed != null -> EmptyState(
                    icon = Icons.Filled.WifiOff,
                    title = failed!!,
                    subtitle = "检查一下网络，或者等会儿再试",
                    buttonText = "重试",
                    onButton = { scope.launch { load() } }
                )
                groups.isEmpty() -> EmptyState(
                    icon = Icons.Filled.Groups,
                    title = "还没有群聊",
                    subtitle = "选几位好友，就能建一个加密群一起聊",
                    buttonText = "发起群聊",
                    onButton = {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenCreateGroup()
                    }
                )
                else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(groups, key = { it.id }) { group: GroupRow ->
                        ListItem(
                            headlineContent = { Text(group.name) },
                            supportingContent = {
                                Text("${memberCounts[group.id] ?: 1} 人 · 消息已端到端加密")
                            },
                            leadingContent = {
                                GroupAvatar(
                                    members = memberProfiles[group.id].orEmpty(),
                                    size = 52
                                )
                            },
                            modifier = Modifier
                                .animateItem()
                                .clickableRow {
                                    app.haptics.perform(HapticLevel.L1)
                                    onOpenGroupChat(group.id)
                                }
                        )
                    }
                }
            }
        }
    }
}
