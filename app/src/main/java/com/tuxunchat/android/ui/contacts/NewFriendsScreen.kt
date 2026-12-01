package com.tuxunchat.android.ui.contacts

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.Friendship
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.Relations
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.util.HapticLevel
import kotlinx.coroutines.launch

private data class RequestRow(
    val friendship: Friendship,
    val other: Profile
)

private sealed interface NewFriendsUi {
    data object Loading : NewFriendsUi
    data class Failed(val message: String) : NewFriendsUi
    data class Loaded(
        val incoming: List<RequestRow>,
        val outgoing: List<RequestRow>
    ) : NewFriendsUi
}

@Composable
fun NewFriendsScreen(
    app: TuxunChatApp,
    myProfile: Profile,
    onOpenFriendProfile: (String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var ui by remember { mutableStateOf<NewFriendsUi>(NewFriendsUi.Loading) }
    // Ids I just accepted: their rows stay visible, flipped to "已添加".
    var justAccepted by remember { mutableStateOf<Set<String>>(emptySet()) }
    var busyId by remember { mutableStateOf<String?>(null) }

    fun toast(text: String) {
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }

    suspend fun load() {
        when (val outcome = app.friends.loadFriendships()) {
            is RepoOutcome.Ok -> {
                val rows = outcome.value
                val ids = rows.flatMap { listOf(it.requesterId, it.addresseeId) }
                    .filter { it != myProfile.id }
                when (val profiles = app.friends.loadProfiles(ids)) {
                    is RepoOutcome.Ok -> {
                        val map = profiles.value
                        fun rowsOf(list: List<Friendship>): List<RequestRow> =
                            list.mapNotNull { f ->
                                map[f.otherId(myProfile.id)]?.let { RequestRow(f, it) }
                            }
                        ui = NewFriendsUi.Loaded(
                            incoming = rowsOf(Relations.incomingRequests(myProfile.id, rows)),
                            outgoing = rowsOf(Relations.outgoingRequests(myProfile.id, rows))
                        )
                    }
                    is RepoOutcome.Failed -> ui = NewFriendsUi.Failed(profiles.message)
                    RepoOutcome.NotConfigured -> ui = NewFriendsUi.Failed("服务器还没配置好，暂时看不了申请")
                }
            }
            is RepoOutcome.Failed -> ui = NewFriendsUi.Failed(outcome.message)
            RepoOutcome.NotConfigured -> ui = NewFriendsUi.Failed("服务器还没配置好，暂时看不了申请")
        }
    }

    LaunchedEffect(Unit) { load() }

    fun accept(row: RequestRow) {
        busyId = row.other.id
        scope.launch {
            when (val outcome = app.friends.acceptRequest(row.other.id)) {
                is RepoOutcome.Ok -> {
                    app.haptics.perform(HapticLevel.L3)
                    toast("已和 ${app.displayName(row.other)} 成为好友")
                    justAccepted = justAccepted + row.other.id
                }
                is RepoOutcome.Failed -> {
                    app.haptics.perform(HapticLevel.L4)
                    toast(outcome.message)
                }
                RepoOutcome.NotConfigured -> toast("服务器还没配置好")
            }
            busyId = null
        }
    }

    fun remove(row: RequestRow, doneText: String) {
        busyId = row.other.id
        scope.launch {
            when (val outcome = app.friends.removeRelation(row.other.id)) {
                is RepoOutcome.Ok -> {
                    app.haptics.perform(HapticLevel.L2)
                    toast(doneText)
                    load()
                }
                is RepoOutcome.Failed -> {
                    app.haptics.perform(HapticLevel.L4)
                    toast(outcome.message)
                }
                RepoOutcome.NotConfigured -> toast("服务器还没配置好")
            }
            busyId = null
        }
    }

    DetailScaffold(title = "新的朋友", onBack = onBack) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when (val state = ui) {
                NewFriendsUi.Loading -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) { CircularProgressIndicator() }
                is NewFriendsUi.Failed -> EmptyState(
                    icon = Icons.Filled.WifiOff,
                    title = state.message,
                    subtitle = "检查一下网络，或者等会儿再试",
                    buttonText = "重试",
                    onButton = {
                        ui = NewFriendsUi.Loading
                        scope.launch { load() }
                    }
                )
                is NewFriendsUi.Loaded -> {
                    if (state.incoming.isEmpty() && state.outgoing.isEmpty()) {
                        EmptyState(
                            icon = Icons.Filled.PersonAdd,
                            title = "没有新的好友申请",
                            subtitle = "别人向你发申请时，会出现在这里"
                        )
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(vertical = 8.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            if (state.incoming.isNotEmpty()) {
                                item {
                                    SectionTitle("收到的申请")
                                }
                                items(state.incoming, key = { "in-" + it.other.id }) { row ->
                                    val accepted = row.other.id in justAccepted
                                    IncomingRow(
                                        app = app,
                                        row = row,
                                        accepted = accepted,
                                        busy = busyId == row.other.id,
                                        onAccept = { accept(row) },
                                        onReject = { remove(row, "已拒绝这条申请") },
                                        onOpen = { onOpenFriendProfile(row.other.id) },
                                        modifier = Modifier.animateItem()
                                    )
                                }
                            }
                            if (state.outgoing.isNotEmpty()) {
                                item {
                                    SectionTitle("我发出的申请")
                                }
                                items(state.outgoing, key = { "out-" + it.other.id }) { row ->
                                    OutgoingRow(
                                        app = app,
                                        row = row,
                                        busy = busyId == row.other.id,
                                        onWithdraw = { remove(row, "已撤回申请") },
                                        onOpen = { onOpenFriendProfile(row.other.id) },
                                        modifier = Modifier.animateItem()
                                    )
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
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
    )
}

@Composable
private fun IncomingRow(
    app: TuxunChatApp,
    row: RequestRow,
    accepted: Boolean,
    busy: Boolean,
    onAccept: () -> Unit,
    onReject: () -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier
) {
    ListItem(
        headlineContent = { Text(app.displayName(row.other)) },
        supportingContent = {
            Text(
                if (accepted) "你们已经是好友了" else "用户名：${row.other.username}"
            )
        },
        leadingContent = {
            AvatarBlock(
                displayName = app.displayName(row.other),
                username = row.other.username,
                size = 48,
                avatarPath = row.other.avatarPath
            )
        },
        trailingContent = {
            AnimatedVisibility(
                visible = !accepted,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                androidx.compose.foundation.layout.Row {
                    TextButton(onClick = onReject, enabled = !busy) { Text("拒绝") }
                    Button(onClick = onAccept, enabled = !busy) { Text("接受") }
                }
            }
            AnimatedVisibility(
                visible = accepted,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Text(
                    "已添加",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        },
        modifier = modifier.clickableRow {
            app.haptics.perform(HapticLevel.L1)
            onOpen()
        }
    )
}

@Composable
private fun OutgoingRow(
    app: TuxunChatApp,
    row: RequestRow,
    busy: Boolean,
    onWithdraw: () -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier
) {
    ListItem(
        headlineContent = { Text(app.displayName(row.other)) },
        supportingContent = { Text("用户名：${row.other.username}") },
        leadingContent = {
            AvatarBlock(
                displayName = app.displayName(row.other),
                username = row.other.username,
                size = 48,
                avatarPath = row.other.avatarPath
            )
        },
        trailingContent = {
            androidx.compose.foundation.layout.Row(
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "等待同意",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(onClick = onWithdraw, enabled = !busy) { Text("撤回") }
            }
        },
        modifier = modifier.clickableRow {
            app.haptics.perform(HapticLevel.L1)
            onOpen()
        }
    )
}
