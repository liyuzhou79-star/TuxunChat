package com.tuxunchat.android.ui.main

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material3.Card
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.util.HapticLevel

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
    onOpenSettings: () -> Unit
) {
    var tab by remember { mutableIntStateOf(0) }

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
                        icon = { Icon(def.icon, contentDescription = def.label) },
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
                    onOpenNewFriends = onOpenNewFriends,
                    onOpenMyQr = onOpenMyQr,
                    onOpenScan = onOpenScan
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ContactsTab(
    app: TuxunChatApp,
    onOpenNewFriends: () -> Unit,
    onOpenMyQr: () -> Unit,
    onOpenScan: () -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("通讯录") })
        Column(modifier = Modifier.fillMaxSize()) {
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
            EmptyState(
                icon = Icons.Filled.Contacts,
                title = "还没有好友",
                subtitle = "扫对方的二维码，或者搜用户名把人加上",
                buttonText = "扫码加好友",
                onButton = {
                    app.haptics.perform(HapticLevel.L1)
                    onOpenScan()
                },
                modifier = Modifier.weight(1f)
            )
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
