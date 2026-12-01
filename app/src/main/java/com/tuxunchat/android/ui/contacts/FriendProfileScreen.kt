package com.tuxunchat.android.ui.contacts

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PersonOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.crypto.PublicKeyFingerprint
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.RelationState
import com.tuxunchat.android.data.Relations
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.ui.common.ScrollPage
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.util.HapticLevel
import kotlinx.coroutines.launch

private sealed interface FriendProfileUi {
    data object Loading : FriendProfileUi
    data class Failed(val message: String) : FriendProfileUi
    data class Loaded(val profile: Profile, val relation: RelationState) : FriendProfileUi
}

/**
 * A user's profile page. The actions follow the live relation state:
 * friends get 发消息 + 删除好友， strangers get 添加好友， pending pairs
 * get the matching 处理 buttons.
 */
@Composable
fun FriendProfileScreen(
    app: TuxunChatApp,
    myProfile: Profile,
    userId: String,
    onOpenChat: (String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val convStates by app.chatStore.convStates.collectAsState()
    val remarksMap by app.remarks.remarks.collectAsState()
    var ui by remember { mutableStateOf<FriendProfileUi>(FriendProfileUi.Loading) }
    var busy by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var editRemark by remember { mutableStateOf(false) }
    var remarkInput by remember { mutableStateOf("") }
    var fingerprintExpanded by remember { mutableStateOf(false) }

    fun toast(text: String) {
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }

    suspend fun load() {
        val profileOutcome = app.friends.profileById(userId)
        val profile = when (profileOutcome) {
            is RepoOutcome.Ok -> profileOutcome.value
            is RepoOutcome.Failed -> {
                ui = FriendProfileUi.Failed(profileOutcome.message)
                return
            }
            RepoOutcome.NotConfigured -> {
                ui = FriendProfileUi.Failed("服务器还没配置好，暂时看不了资料")
                return
            }
        }
        if (profile == null) {
            ui = FriendProfileUi.Failed("没找到这个用户，可能账号已经不在了")
            return
        }
        val relation = when (val rel = app.friends.loadFriendships()) {
            is RepoOutcome.Ok -> Relations.stateBetween(myProfile.id, userId, rel.value)
            else -> RelationState.NONE
        }
        ui = FriendProfileUi.Loaded(profile, relation)
    }

    LaunchedEffect(userId) { load() }

    fun afterAction(message: String, level: HapticLevel, reload: Boolean = true, pop: Boolean = false) {
        app.haptics.perform(level)
        toast(message)
        if (pop) {
            onBack()
        } else if (reload) {
            scope.launch { load() }
        }
    }

    fun runAction(block: suspend () -> RepoOutcome<Unit>, okText: String, pop: Boolean = false) {
        busy = true
        scope.launch {
            when (val outcome = block()) {
                is RepoOutcome.Ok -> afterAction(okText, HapticLevel.L2, pop = pop)
                is RepoOutcome.Failed -> {
                    app.haptics.perform(HapticLevel.L4)
                    toast(outcome.message)
                }
                RepoOutcome.NotConfigured -> toast("服务器还没配置好")
            }
            busy = false
        }
    }

    DetailScaffold(title = "好友资料", onBack = onBack) { padding ->
        when (val state = ui) {
            FriendProfileUi.Loading -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center
            ) { CircularProgressIndicator() }
            is FriendProfileUi.Failed -> Box(modifier = Modifier.padding(padding)) {
                EmptyState(
                    icon = Icons.Filled.PersonOff,
                    title = state.message,
                    subtitle = "检查一下网络，或者等会儿再试",
                    buttonText = "重试",
                    onButton = {
                        ui = FriendProfileUi.Loading
                        scope.launch { load() }
                    }
                )
            }
            is FriendProfileUi.Loaded -> {
                val profile = state.profile
                val remark = remarksMap[userId]
                // The big title honours my remark; the nickname stays
                // visible underneath when a remark is set (§13.2).
                val displayName = com.tuxunchat.android.data.DisplayNames
                    .resolve(profile, remark)
                val fingerprint = PublicKeyFingerprint.ofBase64(profile.publicKey)
                ScrollPage(padding) {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            AvatarBlock(
                                displayName = displayName,
                                username = profile.username,
                                size = 72,
                                avatarPath = profile.avatarPath
                            )
                            Text(
                                displayName,
                                style = MaterialTheme.typography.headlineSmall
                            )
                            if (remark != null) {
                                Text(
                                    "昵称：${profile.shownName}",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                "用户名：${profile.username}",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            androidx.compose.foundation.layout.Row(
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Filled.Lock,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    "加密公钥指纹",
                                    style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.padding(start = 8.dp)
                                )
                            }
                            if (fingerprint == null) {
                                Text(
                                    "对方还没有生成公钥，等他下次登录后就会有了。",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                Text(
                                    text = if (fingerprintExpanded) {
                                        fingerprint
                                    } else {
                                        fingerprint.take(24) + " …"
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.clickableRow {
                                        fingerprintExpanded = !fingerprintExpanded
                                    }
                                )
                                Text(
                                    "点一下展开/收起。和对方当面对一对，指纹一致才说明没找错人、没被冒充。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                OutlinedButton(
                                    onClick = {
                                        val clipboard = context.getSystemService(
                                            Context.CLIPBOARD_SERVICE
                                        ) as ClipboardManager
                                        clipboard.setPrimaryClip(
                                            ClipData.newPlainText("公钥指纹", fingerprint)
                                        )
                                        app.haptics.perform(HapticLevel.L1)
                                        toast("指纹已复制")
                                    }
                                ) {
                                    Icon(Icons.Filled.ContentCopy, contentDescription = null)
                                    Text("复制指纹", modifier = Modifier.padding(start = 8.dp))
                                }
                            }
                        }
                    }
                    AnimatedVisibility(visible = state.relation == RelationState.FRIEND) {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            ListItem(
                                headlineContent = { Text("备注名") },
                                supportingContent = {
                                    Text(
                                        if (remark != null) {
                                            "当前备注：$remark"
                                        } else {
                                            "未设置"
                                        } +
                                            "。备注只存在这台手机上，全 App 显示都以备注为准"
                                    )
                                },
                                trailingContent = {
                                    Icon(
                                        Icons.Filled.Edit,
                                        contentDescription = "编辑备注"
                                    )
                                },
                                modifier = Modifier.clickableRow {
                                    remarkInput = remark ?: ""
                                    editRemark = true
                                    app.haptics.perform(HapticLevel.L1)
                                }
                            )
                        }
                    }
                    AnimatedVisibility(visible = state.relation == RelationState.FRIEND) {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            ListItem(
                                headlineContent = { Text("消息免打扰") },
                                supportingContent = {
                                    Text("开了之后，他的新消息不弹通知，也不计入底部未读总数；列表里照常能看到")
                                },
                                trailingContent = {
                                    Switch(
                                        checked = convStates[userId]?.muted == true,
                                        onCheckedChange = { checked ->
                                            app.haptics.perform(HapticLevel.L2)
                                            scope.launch {
                                                app.chatStore.updateConvState(userId) {
                                                    it.copy(muted = checked)
                                                }
                                            }
                                        }
                                    )
                                }
                            )
                        }
                    }
                    AnimatedVisibility(visible = state.relation == RelationState.FRIEND) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(
                                onClick = {
                                    app.haptics.perform(HapticLevel.L1)
                                    onOpenChat(profile.id)
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("发消息") }
                            // Danger zone (§13.3): kept apart from the
                            // primary action, red text, full width.
                            Card(modifier = Modifier.fillMaxWidth()) {
                                TextButton(
                                    onClick = { confirmDelete = true },
                                    colors = ButtonDefaults.textButtonColors(
                                        contentColor = MaterialTheme.colorScheme.error
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("删除好友") }
                            }
                        }
                    }
                    AnimatedVisibility(visible = state.relation == RelationState.NONE) {
                        Button(
                            onClick = {
                                runAction(
                                    { app.friends.sendRequest(profile.id) },
                                    "申请已发出"
                                )
                            },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("添加好友") }
                    }
                    AnimatedVisibility(visible = state.relation == RelationState.OUTGOING_PENDING) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(
                                onClick = {},
                                enabled = false,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("等待对方同意") }
                            OutlinedButton(
                                onClick = {
                                    runAction(
                                        { app.friends.removeRelation(profile.id) },
                                        "已撤回申请"
                                    )
                                },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("撤回申请") }
                        }
                    }
                    AnimatedVisibility(visible = state.relation == RelationState.INCOMING_PENDING) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(
                                onClick = {
                                    busy = true
                                    scope.launch {
                                        when (val outcome = app.friends.acceptRequest(profile.id)) {
                                            is RepoOutcome.Ok -> afterAction(
                                                "已成为好友", HapticLevel.L3
                                            )
                                            is RepoOutcome.Failed -> {
                                                app.haptics.perform(HapticLevel.L4)
                                                toast(outcome.message)
                                            }
                                            RepoOutcome.NotConfigured -> toast("服务器还没配置好")
                                        }
                                        busy = false
                                    }
                                },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("接受好友申请") }
                            OutlinedButton(
                                onClick = {
                                    runAction(
                                        { app.friends.removeRelation(profile.id) },
                                        "已拒绝这条申请"
                                    )
                                },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("拒绝") }
                        }
                    }
                    AnimatedVisibility(visible = state.relation == RelationState.SELF) {
                        Text(
                            "这是你自己的资料页。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (editRemark) {
                    AlertDialog(
                        onDismissRequest = { editRemark = false },
                        title = { Text("备注名") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                androidx.compose.material3.OutlinedTextField(
                                    value = remarkInput,
                                    onValueChange = { remarkInput = it },
                                    label = { Text("备注名") },
                                    singleLine = true,
                                    supportingText = {
                                        Text(
                                            "${remarkInput.length}/" +
                                                com.tuxunchat.android.data.DisplayNames.REMARK_MAX
                                        )
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Text(
                                    "备注只存在这台手机上，对方看不到；清空就是取消备注。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    editRemark = false
                                    app.remarks.setRemark(userId, remarkInput)
                                    app.haptics.perform(HapticLevel.L2)
                                    toast("备注已保存")
                                }
                            ) { Text("保存") }
                        },
                        dismissButton = {
                            TextButton(onClick = { editRemark = false }) { Text("取消") }
                        }
                    )
                }
                if (confirmDelete) {
                    AlertDialog(
                        onDismissRequest = { confirmDelete = false },
                        title = { Text("删除好友") },
                        text = {
                            Text(
                                "把 $displayName 从好友里删掉？删掉之后：\n" +
                                    "· 好友关系双向解除，对方那边也不再是好友；\n" +
                                    "· 以前的聊天记录在这台手机上保留，还能翻看，" +
                                    "但对方的新消息不会再送达，你也发不出新消息；\n" +
                                    "· 想恢复只能重新发好友申请，对方同意才行。"
                            )
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    confirmDelete = false
                                    runAction(
                                        { app.friends.removeRelation(profile.id) },
                                        "已删除好友",
                                        pop = true
                                    )
                                }
                            ) {
                                Text(
                                    "删除",
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { confirmDelete = false }) { Text("先不删") }
                        }
                    )
                }
            }
        }
    }
}
