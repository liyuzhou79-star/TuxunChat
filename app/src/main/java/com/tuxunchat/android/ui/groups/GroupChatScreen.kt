package com.tuxunchat.android.ui.groups

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.Backend
import com.tuxunchat.android.data.GroupLogic
import com.tuxunchat.android.data.GroupRow
import com.tuxunchat.android.data.GroupsOutcome
import com.tuxunchat.android.data.LocalGroupMessage
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.ui.chats.ChatInputBar
import com.tuxunchat.android.ui.chats.ImageViewerState
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.util.HapticLevel
import com.tuxunchat.android.util.ImageShrink
import kotlinx.coroutines.launch
import java.io.File
import java.time.ZoneId

/**
 * Group conversation (design card §10): the §3 skeleton with sender
 * names on other people's bubbles, group-key secretbox encryption,
 * and no per-person read receipts — sent is the final state shown.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun GroupChatScreen(
    app: TuxunChatApp,
    myProfile: Profile,
    groupId: String,
    onOpenManage: () -> Unit,
    onOpenEncryptionInfo: () -> Unit,
    onOpenImage: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var group by remember { mutableStateOf<GroupRow?>(null) }
    var memberCount by remember { mutableIntStateOf(0) }
    var iAmMember by remember { mutableStateOf<Boolean?>(null) }
    var senderProfiles by remember { mutableStateOf<Map<String, Profile>>(emptyMap()) }
    var headerLoaded by remember { mutableStateOf(false) }
    var hasKey by remember { mutableStateOf(false) }

    val allMessages by app.groupStore.messages.collectAsState()
    val storeLoaded by app.groupStore.loaded.collectAsState()
    val messages = remember(allMessages, groupId) {
        allMessages.filter { it.groupId == groupId }
            .sortedWith(compareBy<LocalGroupMessage> { it.createdMs }.thenBy { it.id })
    }

    LaunchedEffect(groupId) {
        group = app.groups.groupById(groupId)
        val membersOutcome = app.groups.loadMembers(groupId)
        if (membersOutcome is GroupsOutcome.Ok) {
            val members = membersOutcome.value
            memberCount = members.size
            iAmMember = members.any { it.userId == myProfile.id }
            val loaded = app.friends.loadProfiles(members.map { it.userId })
            if (loaded is RepoOutcome.Ok) senderProfiles = loaded.value
        }
        if (group == null) {
            val refreshed = app.groups.refreshMyGroups()
            if (refreshed is GroupsOutcome.Ok) group = app.groups.groupById(groupId)
        }
        headerLoaded = true
        app.groups.openGroup(groupId)
        hasKey = app.groups.hasAnyKey(groupId)
    }
    DisposableEffect(groupId) {
        onDispose {
            app.groups.closeGroup()
            app.voicePlayer.stop()
        }
    }
    // Anything arriving while this page is open counts as read.
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            app.groupStore.markRead(groupId)
            hasKey = app.groups.hasAnyKey(groupId)
        }
    }

    // ---- sending ----
    var input by remember { mutableStateOf(TextFieldValue("")) }
    var attachOpen by remember { mutableStateOf(false) }
    var emojiOpen by remember { mutableStateOf(false) }

    fun reportSendFailure() {
        app.haptics.perform(HapticLevel.L4)
        scope.launch { snackbar.showSnackbar("没发出去，检查一下网络再试") }
    }

    fun sendText() {
        val text = input.text.trim()
        if (text.isEmpty()) return
        input = TextFieldValue("")
        attachOpen = false
        emojiOpen = false
        app.haptics.perform(HapticLevel.L2)
        scope.launch {
            if (!app.groups.sendText(groupId, text)) reportSendFailure()
        }
    }

    fun sendImageBytes(bytes: ByteArray) {
        app.haptics.perform(HapticLevel.L2)
        scope.launch {
            if (!app.groups.sendImage(groupId, bytes)) reportSendFailure()
        }
    }

    fun sendVoiceBytes(bytes: ByteArray, durationSec: Int) {
        app.haptics.perform(HapticLevel.L2)
        scope.launch {
            if (!app.groups.sendVoice(groupId, bytes, durationSec)) reportSendFailure()
        }
    }

    val pickMedia = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        attachOpen = false
        if (uri != null) {
            scope.launch {
                val bytes = ImageShrink.readAndShrink(context, uri)
                if (bytes != null) {
                    sendImageBytes(bytes)
                } else {
                    reportSendFailure()
                }
            }
        }
    }

    var captureFile by remember { mutableStateOf<File?>(null) }
    val takePicture = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { ok ->
        attachOpen = false
        val file = captureFile
        if (ok && file != null && file.exists()) {
            scope.launch {
                val raw = runCatching { file.readBytes() }.getOrNull()
                val bytes = raw?.let { ImageShrink.shrinkToJpeg(it) }
                if (bytes != null) {
                    sendImageBytes(bytes)
                } else {
                    reportSendFailure()
                }
                runCatching { file.delete() }
            }
        }
    }

    fun launchCamera() {
        val dir = File(context.cacheDir, "images").apply { mkdirs() }
        val file = File(dir, "capture-${System.currentTimeMillis()}.jpg")
        captureFile = file
        val uri = FileProvider.getUriForFile(
            context, "${context.packageName}.fileprovider", file
        )
        takePicture.launch(uri)
    }

    val blockedReason = when {
        !Backend.isReady -> "服务器还没配置好"
        iAmMember == false -> "你已不在这个群里，只能看之前的记录"
        else -> null
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(group?.name ?: "群聊")
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.combinedClickable(
                                onClick = {
                                    app.haptics.perform(HapticLevel.L1)
                                    onOpenEncryptionInfo()
                                }
                            )
                        ) {
                            Icon(
                                Icons.Filled.Lock,
                                contentDescription = null,
                                modifier = Modifier.size(12.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                if (memberCount > 0) {
                                    "群聊 · $memberCount 人 · 消息已端到端加密"
                                } else {
                                    "消息已端到端加密"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenManage()
                    }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "群管理")
                    }
                }
            )
        },
        bottomBar = {
            ChatInputBar(
                input = input,
                onInputChange = { input = it },
                blockedReason = blockedReason,
                attachOpen = attachOpen,
                emojiOpen = emojiOpen,
                onToggleAttach = {
                    attachOpen = !attachOpen
                    if (attachOpen) emojiOpen = false
                },
                onToggleEmoji = {
                    emojiOpen = !emojiOpen
                    if (emojiOpen) attachOpen = false
                },
                onSend = { sendText() },
                onPickAlbum = {
                    pickMedia.launch(
                        PickVisualMediaRequest(
                            ActivityResultContracts.PickVisualMedia.ImageOnly
                        )
                    )
                },
                onTakePhoto = { launchCamera() },
                onPickEmoji = { emoji ->
                    val selection = input.selection
                    val newText = input.text.replaceRange(
                        selection.start, selection.end, emoji
                    )
                    input = TextFieldValue(
                        newText,
                        TextRange(selection.start + emoji.length)
                    )
                },
                onSendVoice = { bytes, durationSec -> sendVoiceBytes(bytes, durationSec) },
                onTooShortVoice = {
                    scope.launch { snackbar.showSnackbar("说话时间太短") }
                },
                haptics = app.haptics
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when {
                !Backend.isReady -> EmptyState(
                    icon = Icons.Filled.WifiOff,
                    title = "服务器还没配置好",
                    subtitle = "填好服务器钥匙后，加密群聊就能用了"
                )
                !storeLoaded || !headerLoaded -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) { CircularProgressIndicator() }
                messages.isEmpty() -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Card(modifier = Modifier.padding(32.dp)) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Filled.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(28.dp)
                            )
                            Text(
                                "群建好了，发第一条消息吧",
                                style = MaterialTheme.typography.titleMedium,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                "群里的消息用一把只有成员才有的群密钥锁着，服务器看不到内容",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
                else -> GroupMessageList(
                    app = app,
                    myId = myProfile.id,
                    messages = messages,
                    senderProfiles = senderProfiles,
                    hasKey = hasKey,
                    onRetry = { message ->
                        scope.launch {
                            if (!app.groups.retrySend(message)) reportSendFailure()
                        }
                    },
                    onDelete = { message ->
                        scope.launch {
                            app.groupStore.deleteLocal(message.id)
                            snackbar.showSnackbar("已在这台手机上删除，群里其他人那边还在")
                        }
                    },
                    onOpenImage = onOpenImage
                )
            }
        }
    }
}

@Composable
private fun GroupMessageList(
    app: TuxunChatApp,
    myId: String,
    messages: List<LocalGroupMessage>,
    senderProfiles: Map<String, Profile>,
    hasKey: Boolean,
    onRetry: (LocalGroupMessage) -> Unit,
    onDelete: (LocalGroupMessage) -> Unit,
    onOpenImage: () -> Unit
) {
    val timeline = remember(messages) {
        GroupLogic.buildTimeline(messages, ZoneId.systemDefault(), System.currentTimeMillis())
    }
    val initialIds = remember { mutableStateOf<Set<String>?>(null) }
    LaunchedEffect(messages) {
        if (initialIds.value == null) {
            initialIds.value = messages.map { it.id }.toSet()
        }
    }
    val seen = initialIds.value
    LazyColumn(
        reverseLayout = true,
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        items(timeline.asReversed(), key = { it.key }) { item ->
            when (item) {
                is GroupLogic.GroupTimelineItem.Separator -> Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest
                    ) {
                        Text(
                            item.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
                is GroupLogic.GroupTimelineItem.Entry -> GroupMessageBubble(
                    app = app,
                    message = item.message,
                    mine = item.message.isMine(myId),
                    sender = senderProfiles[item.message.senderId],
                    hasKey = hasKey,
                    fresh = seen != null && item.message.isMine(myId) &&
                        item.message.id !in seen,
                    onRetry = { onRetry(item.message) },
                    onDelete = { onDelete(item.message) },
                    onOpenImage = onOpenImage
                )
            }
        }
    }
}

/** Spring pop-in for freshly sent bubbles (same motion as §3). */
@Composable
private fun PopIn(fresh: Boolean, content: @Composable () -> Unit) {
    val scale = remember { Animatable(if (fresh) 0.8f else 1f) }
    val alpha = remember { Animatable(if (fresh) 0f else 1f) }
    LaunchedEffect(fresh) {
        if (fresh) {
            launch { scale.animateTo(1f, spring(dampingRatio = 0.6f)) }
            alpha.animateTo(1f)
        }
    }
    Box(
        modifier = Modifier.graphicsLayer {
            scaleX = scale.value
            scaleY = scale.value
            this.alpha = alpha.value
        }
    ) { content() }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GroupMessageBubble(
    app: TuxunChatApp,
    message: LocalGroupMessage,
    mine: Boolean,
    sender: Profile?,
    hasKey: Boolean,
    fresh: Boolean,
    onRetry: () -> Unit,
    onDelete: () -> Unit,
    onOpenImage: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var menuOpen by remember { mutableStateOf(false) }
    val plain: String? = if (!message.isImage() && !message.isVoice()) {
        remember(message.id, message.ciphertext, hasKey) {
            app.groups.decryptText(message)
        }
    } else {
        null
    }

    val bubbleShape = if (mine) {
        RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp)
    } else {
        RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 6.dp, bottomEnd = 20.dp)
    }
    val bubbleColor = if (mine) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainer
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom
    ) {
        if (!mine && sender != null) {
            AvatarBlock(
                displayName = sender.shownName,
                username = sender.username,
                size = 32,
                avatarPath = sender.avatarPath,
                modifier = Modifier.padding(end = 8.dp)
            )
        }
        if (mine) {
            GroupSendStateMark(
                message = message,
                onRetry = onRetry,
                modifier = Modifier.padding(end = 4.dp, bottom = 2.dp)
            )
        }
        PopIn(fresh = fresh && mine) {
            Column(
                horizontalAlignment = if (mine) Alignment.End else Alignment.Start
            ) {
                if (!mine && sender != null) {
                    Text(
                        sender.shownName,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp, bottom = 2.dp)
                    )
                }
                Box {
                    Surface(
                        shape = bubbleShape,
                        color = bubbleColor,
                        modifier = Modifier
                            .widthIn(max = 280.dp)
                            .combinedClickable(
                                onClick = {},
                                onLongClick = { menuOpen = true }
                            )
                    ) {
                        if (message.isVoice()) {
                            GroupVoiceBubbleContent(
                                app = app,
                                message = message,
                                mine = mine
                            )
                        } else if (message.isImage()) {
                            GroupImageBubbleContent(
                                app = app,
                                message = message,
                                onOpenImage = onOpenImage
                            )
                        } else {
                            Text(
                                text = plain ?: if (!hasKey) {
                                    "这条消息解不开（群密钥还没同步到这台手机）"
                                } else {
                                    "这条消息解不开"
                                },
                                style = MaterialTheme.typography.bodyLarge,
                                color = if (plain != null) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                            )
                        }
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        if (!message.isImage() && plain != null) {
                            DropdownMenuItem(
                                text = { Text("复制") },
                                onClick = {
                                    menuOpen = false
                                    clipboard.setText(AnnotatedString(plain))
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("删除（仅这台手机）") },
                            onClick = {
                                menuOpen = false
                                onDelete()
                            }
                        )
                    }
                }
            }
        }
    }
}

/** Group send state: sending / failed / sent. No read state in v1 (§10). */
@Composable
private fun GroupSendStateMark(
    message: LocalGroupMessage,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        when {
            message.pending -> CircularProgressIndicator(
                modifier = Modifier.size(12.dp),
                strokeWidth = 2.dp
            )
            message.failed -> IconButton(
                onClick = onRetry,
                modifier = Modifier.size(20.dp)
            ) {
                Icon(
                    Icons.Filled.Error,
                    contentDescription = "发送失败，点按重发",
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.error
                )
            }
            else -> Icon(
                Icons.Filled.Check,
                contentDescription = "已发送",
                modifier = Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * Group voice bubble body (§11.3): same rendering as the one-to-one
 * voice bubble, fed by the group pipeline (group-key decryption and
 * the group store's played set).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GroupVoiceBubbleContent(
    app: TuxunChatApp,
    message: LocalGroupMessage,
    mine: Boolean
) {
    val scope = rememberCoroutineScope()
    val playback by app.voicePlayer.state.collectAsState()
    val playedIds by app.groupStore.playedVoiceIds.collectAsState()
    val durationSec = remember(message.ciphertext) {
        app.messageCrypto.parseGroupVoicePayload(message.ciphertext)?.durationSec ?: 1
    }
    var bytes by remember(message.id) { mutableStateOf<ByteArray?>(null) }
    var loading by remember(message.id) { mutableStateOf(false) }
    var failed by remember(message.id) { mutableStateOf(false) }

    val isCurrent = playback.messageId == message.id
    val bars = remember(message.id, durationSec) {
        com.tuxunchat.android.util.VoiceLogic.waveform(message.id, durationSec)
    }
    val playedCount = if (isCurrent) {
        com.tuxunchat.android.util.VoiceLogic.playedBars(bars, playback.progress)
    } else {
        0
    }
    val showDot = !mine && message.id !in playedIds

    fun markPlayed() {
        if (!mine) {
            scope.launch { app.groupStore.markVoicePlayed(message.id) }
        }
    }

    fun onTap() {
        if (isCurrent) {
            app.voicePlayer.toggle(message.id) { bytes }
            return
        }
        val ready = bytes
        if (ready != null) {
            app.voicePlayer.toggle(message.id) { ready }
            markPlayed()
            return
        }
        if (loading) return
        loading = true
        failed = false
        scope.launch {
            val loaded = app.groups.voicePlainBytes(message)
            loading = false
            if (loaded == null) {
                failed = true
            } else {
                bytes = loaded
                app.voicePlayer.toggle(message.id) { loaded }
                markPlayed()
            }
        }
    }

    Box(
        modifier = Modifier
            .width(com.tuxunchat.android.util.VoiceLogic.bubbleWidthDp(durationSec).dp)
            .combinedClickable(onClick = { onTap() }, onLongClick = {})
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            when {
                loading -> CircularProgressIndicator(
                    modifier = Modifier.size(20.dp), strokeWidth = 2.dp
                )
                failed -> Icon(
                    Icons.Filled.Error,
                    contentDescription = "语音没加载出来，点一下重试",
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.error
                )
                isCurrent && playback.playing -> Icon(
                    Icons.Filled.Pause,
                    contentDescription = "暂停",
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                else -> Icon(
                    Icons.Filled.PlayArrow,
                    contentDescription = "播放语音",
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
            Spacer(Modifier.width(8.dp))
            if (failed) {
                Text(
                    "语音解不开",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(24.dp)
                ) {
                    bars.forEachIndexed { index, heightFrac ->
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height((5f + 15f * heightFrac).dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(
                                    if (index < playedCount) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                            .copy(alpha = 0.55f)
                                    }
                                )
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    "$durationSec″",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (showDot) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .size(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(MaterialTheme.colorScheme.error)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GroupImageBubbleContent(
    app: TuxunChatApp,
    message: LocalGroupMessage,
    onOpenImage: () -> Unit
) {
    var retryTick by remember(message.id) { mutableIntStateOf(0) }
    var bytes by remember(message.id) { mutableStateOf<ByteArray?>(null) }
    var failed by remember(message.id) { mutableStateOf(false) }

    LaunchedEffect(message.id, retryTick) {
        failed = false
        val loaded = app.groups.imagePlainBytes(message)
        if (loaded == null) {
            failed = true
        } else {
            bytes = loaded
        }
    }

    val bitmap = remember(bytes) {
        bytes?.let {
            try {
                BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap()
            } catch (e: Exception) {
                null
            }
        }
    }

    Box(
        modifier = Modifier
            .size(width = 180.dp, height = 180.dp)
            .clip(RoundedCornerShape(20.dp))
            .combinedClickable(
                onClick = {
                    if (bitmap != null) {
                        ImageViewerState.bitmap = bitmap
                        ImageViewerState.title = "图片"
                        onOpenImage()
                    } else if (failed) {
                        retryTick++
                    }
                },
                onLongClick = {}
            ),
        contentAlignment = Alignment.Center
    ) {
        when {
            bitmap != null -> Image(
                bitmap = bitmap,
                contentDescription = "图片消息",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().height(180.dp)
            )
            failed -> Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(16.dp)
            ) {
                Icon(
                    Icons.Filled.BrokenImage,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "图片没加载出来，点一下重试",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
            else -> CircularProgressIndicator(modifier = Modifier.size(24.dp))
        }
    }
}
