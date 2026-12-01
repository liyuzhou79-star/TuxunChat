package com.tuxunchat.android.ui.groups

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.GroupLogic
import com.tuxunchat.android.data.GroupMemberRow
import com.tuxunchat.android.data.GroupRow
import com.tuxunchat.android.data.GroupsOutcome
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.ui.common.GroupAvatar
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.util.HapticLevel
import kotlinx.coroutines.launch

/**
 * Group management (design card §10): info card, rename (owner),
 * member grid with invite tile, kick (owner, long-press), leave and
 * dissolve with honest confirm dialogs.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun GroupManageScreen(
    app: TuxunChatApp,
    myProfile: Profile,
    groupId: String,
    onOpenInvite: () -> Unit,
    onLeftGroup: () -> Unit,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val groupsFlow by app.groups.myGroups.collectAsState()
    val groupConvStates by app.groupStore.convStates.collectAsState()
    var group by remember { mutableStateOf<GroupRow?>(null) }
    var members by remember { mutableStateOf<List<GroupMemberRow>>(emptyList()) }
    var profiles by remember { mutableStateOf<Map<String, Profile>>(emptyMap()) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf<String?>(null) }
    var needsUpgrade by remember { mutableStateOf(false) }

    var renameOpen by remember { mutableStateOf(false) }
    var kickTarget by remember { mutableStateOf<Profile?>(null) }
    var leaveOpen by remember { mutableStateOf(false) }
    var dissolveOpen by remember { mutableStateOf(false) }
    var dissolveConfirmOpen by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }

    suspend fun load() {
        loading = true
        failed = null
        group = app.groups.groupById(groupId)
        when (val outcome = app.groups.loadMembers(groupId)) {
            is GroupsOutcome.Ok -> {
                members = outcome.value
                val loaded = app.friends.loadProfiles(outcome.value.map { it.userId })
                if (loaded is RepoOutcome.Ok) profiles = loaded.value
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
        if (group == null) {
            app.groups.refreshMyGroups()
            group = app.groups.groupById(groupId)
        }
    }

    LaunchedEffect(groupId) { load() }
    // Keep the header name fresh after a rename.
    LaunchedEffect(groupsFlow) {
        val fresh = groupsFlow.firstOrNull { it.id == groupId }
        if (fresh != null) group = fresh
    }

    fun reportFailed(message: String) {
        app.haptics.perform(HapticLevel.L4)
        scope.launch { snackbar.showSnackbar(message) }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("群管理") },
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
                else -> {
                    val current = group
                    if (current == null) {
                        EmptyState(
                            icon = Icons.Filled.Groups,
                            title = "这个群找不到了",
                            subtitle = "可能已经被解散，或者你已经不在群里"
                        )
                    } else {
                        GroupManageBody(
                            app = app,
                            group = current,
                            members = members,
                            profiles = profiles,
                            myId = myProfile.id,
                            muted = groupConvStates[groupId]?.muted == true,
                            onToggleMute = { checked ->
                                app.haptics.perform(HapticLevel.L2)
                                scope.launch {
                                    app.groupStore.updateConvState(groupId) {
                                        it.copy(muted = checked)
                                    }
                                }
                            },
                            onRenameClick = {
                                if (GroupLogic.canRename(current, myProfile.id)) {
                                    renameOpen = true
                                } else {
                                    scope.launch {
                                        snackbar.showSnackbar("只有群主能改群名")
                                    }
                                }
                            },
                            onInviteClick = {
                                app.haptics.perform(HapticLevel.L1)
                                onOpenInvite()
                            },
                            onKickTarget = { kickTarget = it },
                            onLeaveClick = { leaveOpen = true },
                            onDissolveClick = { dissolveOpen = true }
                        )
                    }
                }
            }
        }
    }

    // ---- dialogs ----

    if (renameOpen && group != null) {
        var name by remember { mutableStateOf(group!!.name) }
        AlertDialog(
            onDismissRequest = { renameOpen = false },
            title = { Text("改群名") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { if (it.length <= 30) name = it },
                    label = { Text("群名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank() && !working,
                    onClick = {
                        working = true
                        scope.launch {
                            when (val outcome = app.groups.renameGroup(groupId, name.trim())) {
                                is GroupsOutcome.Ok -> {
                                    app.haptics.perform(HapticLevel.L2)
                                    renameOpen = false
                                    snackbar.showSnackbar("群名改好了")
                                }
                                is GroupsOutcome.Failed -> reportFailed(outcome.message)
                                GroupsOutcome.NotConfigured -> reportFailed("服务器还没配置好")
                                GroupsOutcome.NeedsUpgrade -> reportFailed("服务器还没开通群聊")
                            }
                            working = false
                        }
                    }
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { renameOpen = false }) { Text("取消") }
            }
        )
    }

    val target = kickTarget
    if (target != null) {
        AlertDialog(
            onDismissRequest = { kickTarget = null },
            title = { Text("移出群聊") },
            text = {
                Text(
                    "把 ${target.shownName} 移出群聊？他将不能再看新消息，" +
                        "之前的聊天记录在他手机上还留着。"
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !working,
                    onClick = {
                        working = true
                        scope.launch {
                            when (val outcome = app.groups.kickMember(groupId, target.id)) {
                                is GroupsOutcome.Ok -> {
                                    app.haptics.perform(HapticLevel.L2)
                                    kickTarget = null
                                    snackbar.showSnackbar("已移出，并换上了新群密钥")
                                    load()
                                }
                                is GroupsOutcome.Failed -> reportFailed(outcome.message)
                                GroupsOutcome.NotConfigured -> reportFailed("服务器还没配置好")
                                GroupsOutcome.NeedsUpgrade -> reportFailed("服务器还没开通群聊")
                            }
                            working = false
                        }
                    }
                ) { Text("移出") }
            },
            dismissButton = {
                TextButton(onClick = { kickTarget = null }) { Text("取消") }
            }
        )
    }

    if (leaveOpen) {
        AlertDialog(
            onDismissRequest = { leaveOpen = false },
            title = { Text("退出群聊") },
            text = {
                Text("退出后你将收不到新消息，本机的群密钥会删掉，这个群也会从你的列表里消失。")
            },
            confirmButton = {
                TextButton(
                    enabled = !working,
                    onClick = {
                        working = true
                        scope.launch {
                            when (val outcome = app.groups.leaveGroup(groupId)) {
                                is GroupsOutcome.Ok -> {
                                    app.haptics.perform(HapticLevel.L2)
                                    leaveOpen = false
                                    onLeftGroup()
                                }
                                is GroupsOutcome.Failed -> reportFailed(outcome.message)
                                GroupsOutcome.NotConfigured -> reportFailed("服务器还没配置好")
                                GroupsOutcome.NeedsUpgrade -> reportFailed("服务器还没开通群聊")
                            }
                            working = false
                        }
                    }
                ) { Text("退出") }
            },
            dismissButton = {
                TextButton(onClick = { leaveOpen = false }) { Text("取消") }
            }
        )
    }

    if (dissolveOpen) {
        AlertDialog(
            onDismissRequest = { dissolveOpen = false },
            title = { Text("解散群聊") },
            text = {
                Text("解散后所有成员都进不了这个群，服务器上的群资料会删掉；大家手机上已存的记录还留着。")
            },
            confirmButton = {
                TextButton(onClick = {
                    dissolveOpen = false
                    dissolveConfirmOpen = true
                }) { Text("继续") }
            },
            dismissButton = {
                TextButton(onClick = { dissolveOpen = false }) { Text("取消") }
            }
        )
    }

    if (dissolveConfirmOpen) {
        AlertDialog(
            onDismissRequest = { dissolveConfirmOpen = false },
            title = { Text("真的要解散吗") },
            text = { Text("这一步不能撤销。") },
            confirmButton = {
                TextButton(
                    enabled = !working,
                    onClick = {
                        working = true
                        scope.launch {
                            when (val outcome = app.groups.dissolveGroup(groupId)) {
                                is GroupsOutcome.Ok -> {
                                    app.haptics.perform(HapticLevel.L2)
                                    dissolveConfirmOpen = false
                                    onLeftGroup()
                                }
                                is GroupsOutcome.Failed -> reportFailed(outcome.message)
                                GroupsOutcome.NotConfigured -> reportFailed("服务器还没配置好")
                                GroupsOutcome.NeedsUpgrade -> reportFailed("服务器还没开通群聊")
                            }
                            working = false
                        }
                    }
                ) {
                    Text(
                        "解散",
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { dissolveConfirmOpen = false }) { Text("再想想") }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GroupManageBody(
    app: TuxunChatApp,
    group: GroupRow,
    members: List<GroupMemberRow>,
    profiles: Map<String, Profile>,
    myId: String,
    muted: Boolean,
    onToggleMute: (Boolean) -> Unit,
    onRenameClick: () -> Unit,
    onInviteClick: () -> Unit,
    onKickTarget: (Profile) -> Unit,
    onLeaveClick: () -> Unit,
    onDissolveClick: () -> Unit
) {
    val iAmOwner = GroupLogic.isOwner(group, myId)
    val canInvite = GroupLogic.canInvite(members, myId)
    val orderedProfiles = members.mapNotNull { member ->
        profiles[member.userId]?.let { member to it }
    }.sortedByDescending { it.first.isOwner }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Card {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GroupAvatar(
                        members = orderedProfiles.map { it.second },
                        size = 56
                    )
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            group.name,
                            style = MaterialTheme.typography.titleLarge
                        )
                        Text(
                            "${members.size} 位成员 · 消息已端到端加密",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "群编号 ${group.id.take(8)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        item {
            Card {
                ListItem(
                    headlineContent = { Text("消息免打扰") },
                    supportingContent = {
                        Text("开了之后，这个群的新消息不弹通知，也不计入底部未读总数；列表里照常能看到")
                    },
                    trailingContent = {
                        Switch(
                            checked = muted,
                            onCheckedChange = onToggleMute
                        )
                    }
                )
            }
        }
        item {
            Card {
                ListItem(
                    headlineContent = { Text("群名称") },
                    supportingContent = { Text(group.name) },
                    trailingContent = {
                        Text(
                            if (iAmOwner) "群主可改" else "只有群主能改",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    },
                    modifier = Modifier.clickableRow(onClick = onRenameClick)
                )
            }
        }
        item {
            Card {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("群成员", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(12.dp))
                    val cells: List<Pair<GroupMemberRow, Profile>?> =
                        orderedProfiles.map { it.first to it.second } +
                            if (canInvite) listOf(null) else emptyList()
                    cells.chunked(4).forEach { rowCells ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            for (cell in rowCells) {
                                if (cell == null) {
                                    InviteTile(
                                        modifier = Modifier.weight(1f),
                                        onClick = onInviteClick
                                    )
                                } else {
                                    MemberTile(
                                        app = app,
                                        member = cell.first,
                                        profile = cell.second,
                                        kickable = GroupLogic.canKick(
                                            group, members, myId, cell.first.userId
                                        ),
                                        onKick = { onKickTarget(cell.second) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                            repeat(4 - rowCells.size) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                    Text(
                        "新成员进群后能看到之前的聊天记录。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (iAmOwner) {
                        Text(
                            "你是群主：群主不能直接退群，只能解散群聊。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        item {
            when {
                GroupLogic.canDissolve(group, myId) -> Button(
                    onClick = onDissolveClick,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("解散群聊") }
                GroupLogic.canLeave(group, members, myId) -> Button(
                    onClick = onLeaveClick,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("退出群聊") }
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MemberTile(
    app: TuxunChatApp,
    member: GroupMemberRow,
    profile: Profile,
    kickable: Boolean,
    onKick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var menuOpen by remember { mutableStateOf(false) }
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box {
            AvatarBlock(
                displayName = profile.shownName,
                username = profile.username,
                size = 52,
                avatarPath = profile.avatarPath,
                modifier = if (kickable) {
                    Modifier.combinedClickable(
                        onClick = {},
                        onLongClick = { menuOpen = true }
                    )
                } else {
                    Modifier
                }
            )
            if (member.isOwner) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.align(Alignment.BottomEnd)
                ) {
                    Text(
                        "群主",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text("移出群聊") },
                    onClick = {
                        menuOpen = false
                        app.haptics.perform(HapticLevel.L1)
                        onKick()
                    }
                )
            }
        }
        Text(
            profile.shownName,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun InviteTile(modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outline,
                    shape = RoundedCornerShape(12.dp)
                )
                .clickableRow(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Filled.Add, contentDescription = "邀请成员")
        }
        Text("邀请", style = MaterialTheme.typography.labelMedium)
    }
}

/** Invite page: friend picker minus the people already in the group. */
@Composable
fun GroupInviteScreen(
    app: TuxunChatApp,
    myProfile: Profile,
    groupId: String,
    onDone: () -> Unit,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var memberIds by remember { mutableStateOf<Set<String>?>(null) }
    var working by remember { mutableStateOf(false) }

    LaunchedEffect(groupId) {
        val outcome = app.groups.loadMembers(groupId)
        memberIds = if (outcome is GroupsOutcome.Ok) {
            outcome.value.map { it.userId }.toSet()
        } else {
            emptySet()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        FriendMultiPicker(
            app = app,
            myProfile = myProfile,
            title = "邀请成员",
            excludeIds = memberIds ?: emptySet(),
            minSelection = 1,
            confirmLabel = { count ->
                when {
                    working -> "正在邀请…"
                    count == 0 -> "选要邀请的好友"
                    else -> "邀请（$count 人）"
                }
            },
            onConfirm = { picked ->
                if (working) return@FriendMultiPicker
                working = true
                scope.launch {
                    when (val outcome = app.groups.inviteMembers(groupId, picked)) {
                        is GroupsOutcome.Ok -> {
                            app.haptics.perform(HapticLevel.L2)
                            onDone()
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
                            app.haptics.perform(HapticLevel.L4)
                            snackbar.showSnackbar("服务器还没开通群聊")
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
