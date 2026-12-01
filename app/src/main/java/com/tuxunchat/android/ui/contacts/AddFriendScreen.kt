package com.tuxunchat.android.ui.contacts

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PersonSearch
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.Backend
import com.tuxunchat.android.data.Friendship
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.RelationState
import com.tuxunchat.android.data.Relations
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.util.HapticLevel
import kotlinx.coroutines.launch

private sealed interface SearchUi {
    data object Idle : SearchUi
    data object Loading : SearchUi
    data class Results(val hits: List<Profile>) : SearchUi
    data class Failed(val message: String) : SearchUi
}

@Composable
fun AddFriendScreen(
    app: TuxunChatApp,
    myProfile: Profile,
    onOpenMyQr: () -> Unit,
    onOpenNewFriends: () -> Unit,
    onOpenFriendProfile: (String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var ui by remember { mutableStateOf<SearchUi>(SearchUi.Idle) }
    var friendships by remember { mutableStateOf<List<Friendship>>(emptyList()) }
    var sendingTo by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        val outcome = app.friends.loadFriendships()
        if (outcome is RepoOutcome.Ok) friendships = outcome.value
    }

    fun toast(text: String) {
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }

    fun search() {
        val q = query.trim()
        if (q.isEmpty()) return
        app.haptics.perform(HapticLevel.L1)
        ui = SearchUi.Loading
        scope.launch {
            when (val outcome = app.friends.searchUsers(q)) {
                is RepoOutcome.Ok -> ui = SearchUi.Results(outcome.value)
                is RepoOutcome.Failed -> {
                    app.haptics.perform(HapticLevel.L4)
                    ui = SearchUi.Failed(outcome.message)
                }
                RepoOutcome.NotConfigured -> ui = SearchUi.Failed("服务器还没配置好，暂时搜不了")
            }
        }
    }

    fun sendRequest(target: Profile) {
        sendingTo = target.id
        scope.launch {
            when (val outcome = app.friends.sendRequest(target.id)) {
                is RepoOutcome.Ok -> {
                    app.haptics.perform(HapticLevel.L2)
                    toast("申请已发出")
                    val fresh = app.friends.loadFriendships()
                    if (fresh is RepoOutcome.Ok) friendships = fresh.value
                }
                is RepoOutcome.Failed -> {
                    app.haptics.perform(HapticLevel.L4)
                    toast(outcome.message)
                }
                RepoOutcome.NotConfigured -> toast("服务器还没配置好，暂时发不了")
            }
            sendingTo = null
        }
    }

    DetailScaffold(title = "添加朋友", onBack = onBack) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (!Backend.isReady) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                ) {
                    Text(
                        "服务器还没配置好：现在搜不了人、发不了申请。等服务器钥匙填好就能用了。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("按用户名搜索") },
                    singleLine = true,
                    shape = RoundedCornerShape(24.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { search() }),
                    modifier = Modifier.weight(1f)
                )
                Button(onClick = { search() }) { Text("搜索") }
            }
            Box(modifier = Modifier.weight(1f)) {
                when (val state = ui) {
                    SearchUi.Idle -> EmptyState(
                        icon = Icons.Filled.PersonSearch,
                        title = "搜用户名加好友",
                        subtitle = "输入对方的用户名，搜到就能发申请；也可以让对方扫你的二维码",
                        buttonText = "看我的二维码",
                        onButton = {
                            app.haptics.perform(HapticLevel.L1)
                            onOpenMyQr()
                        }
                    )
                    SearchUi.Loading -> Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) { CircularProgressIndicator() }
                    is SearchUi.Failed -> EmptyState(
                        icon = Icons.Filled.WifiOff,
                        title = state.message,
                        subtitle = "检查一下网络，或者等会儿再试",
                        buttonText = "重试",
                        onButton = { search() }
                    )
                    is SearchUi.Results -> {
                        if (state.hits.isEmpty()) {
                            EmptyState(
                                icon = Icons.Filled.SearchOff,
                                title = "没找到这个用户名",
                                subtitle = "确认一下拼写；用户名只能是字母、数字和下划线"
                            )
                        } else {
                            LazyColumn(
                                contentPadding = PaddingValues(vertical = 8.dp),
                                modifier = Modifier.fillMaxSize()
                            ) {
                                items(state.hits, key = { it.id }) { hit ->
                                    val relation = Relations.stateBetween(
                                        myProfile.id, hit.id, friendships
                                    )
                                    SearchResultRow(
                                        app = app,
                                        profile = hit,
                                        relation = relation,
                                        sending = sendingTo == hit.id,
                                        onAdd = { sendRequest(hit) },
                                        onOpenNewFriends = onOpenNewFriends,
                                        onOpen = { onOpenFriendProfile(hit.id) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                ListItem(
                    headlineContent = { Text("我的二维码") },
                    supportingContent = { Text("让对方扫一扫，直接加你") },
                    leadingContent = { Icon(Icons.Filled.QrCode, contentDescription = null) },
                    modifier = Modifier.clickableRow {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenMyQr()
                    }
                )
            }
        }
    }
}

@Composable
private fun SearchResultRow(
    app: TuxunChatApp,
    profile: Profile,
    relation: RelationState,
    sending: Boolean,
    onAdd: () -> Unit,
    onOpenNewFriends: () -> Unit,
    onOpen: () -> Unit
) {
    ListItem(
        headlineContent = { Text(profile.shownName) },
        supportingContent = { Text("用户名：${profile.username}") },
        leadingContent = {
            AvatarBlock(displayName = profile.shownName, username = profile.username, size = 48)
        },
        trailingContent = {
            when (relation) {
                RelationState.SELF -> Text(
                    "这是你自己",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                RelationState.FRIEND -> OutlinedButton(onClick = onOpen) { Text("已是好友") }
                RelationState.OUTGOING_PENDING -> TextButton(onClick = {}, enabled = false) {
                    Text("等待对方同意")
                }
                RelationState.INCOMING_PENDING -> Button(onClick = {
                    app.haptics.perform(HapticLevel.L1)
                    onOpenNewFriends()
                }) { Text("去处理") }
                RelationState.NONE -> Button(
                    onClick = {
                        app.haptics.perform(HapticLevel.L1)
                        onAdd()
                    },
                    enabled = !sending
                ) {
                    if (sending) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .padding(end = 8.dp)
                                .size(16.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            Icons.Filled.PersonAdd,
                            contentDescription = null,
                            modifier = Modifier.padding(end = 6.dp)
                        )
                    }
                    Text("添加")
                }
            }
        },
        modifier = Modifier.clickableRow {
            app.haptics.perform(HapticLevel.L1)
            onOpen()
        }
    )
}
