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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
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
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.Relations
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.util.ContactGroup
import com.tuxunchat.android.util.ContactGroups
import com.tuxunchat.android.util.HapticLevel
import kotlinx.coroutines.launch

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
    onOpenSettings: () -> Unit,
    onOpenFriendProfile: (String) -> Unit
) {
    var tab by remember { mutableIntStateOf(0) }
    var pendingCount by remember { mutableIntStateOf(0) }

    // Refresh the contacts badge whenever the user lands on a tab
    // (covers first entry and coming back from handling requests).
    LaunchedEffect(tab) {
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
                            if (index == 1 && pendingCount > 0) {
                                BadgedBox(
                                    badge = {
                                        Badge { Text(pendingCount.toString()) }
                                    }
                                ) {
                                    Icon(def.icon, contentDescription = def.label)
                                }
                            } else {
                                Icon(def.icon, contentDescription = def.label)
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
                    onOpenSearch = onOpenSearch,
                    onOpenAddFriend = onOpenAddFriend,
                    onOpenScan = onOpenScan,
                    onGoContacts = { tab = 1 }
                )
                1 -> ContactsTab(
                    app = app,
                    profile = profile,
                    pendingCount = pendingCount,
                    onOpenNewFriends = onOpenNewFriends,
                    onOpenMyQr = onOpenMyQr,
                    onOpenScan = onOpenScan,
                    onOpenFriendProfile = onOpenFriendProfile
                )
                2 -> DiscoverTab(app = app, onOpenMoments = onOpenMoments)
                else -> MeTab(
                    app = app,
                    profile = profile,
                    onOpenProfile = onOpenProfile,
                    onOpenMyQr = onOpenMyQr,
                    onOpenSettings = onOpenSettings
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatsTab(
    app: TuxunChatApp,
    onOpenSearch: () -> Unit,
    onOpenAddFriend: () -> Unit,
    onOpenScan: () -> Unit,
    onGoContacts: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }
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
        EmptyState(
            icon = Icons.Filled.ChatBubble,
            title = "还没有聊天",
            subtitle = "加个好友，就能开始第一段加密对话了",
            buttonText = "去加好友",
            onButton = {
                app.haptics.perform(HapticLevel.L1)
                onGoContacts()
            }
        )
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
    onOpenFriendProfile: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var ui by remember { mutableStateOf<ContactsUi>(ContactsUi.Loading) }

    suspend fun load() {
        when (val outcome = app.friends.loadFriendships()) {
            is RepoOutcome.Ok -> {
                val ids = Relations.friendIds(profile.id, outcome.value)
                when (val profiles = app.friends.loadProfiles(ids)) {
                    is RepoOutcome.Ok -> {
                        ui = ContactsUi.Loaded(
                            ContactGroups.group(profiles.value.values.toList())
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

    LaunchedEffect(Unit) { load() }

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
                                size = 48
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
                        )
                        .clickableRow { jumpTo(letter) },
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DiscoverTab(app: TuxunChatApp, onOpenMoments: () -> Unit) {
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
                    modifier = Modifier.clickableRow {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenMoments()
                    }
                )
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
                            size = 56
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
