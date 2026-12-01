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
import androidx.compose.material.icons.filled.Close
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
    onOpenVideo: () -> Unit,
    onOpenForward: () -> Unit,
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

    // Sender names honour my local remarks (§13.2).
    val remarks by app.remarks.remarks.collectAsState()
    val senderDisplay = remember(senderProfiles, remarks) {
        senderProfiles.mapValues { (_, profile) -> app.displayProfile(profile) }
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
    var quoteTarget by remember {
        mutableStateOf<com.tuxunchat.android.data.QuoteData?>(null)
    }

    // ---- draft (§13.4): restore once, debounce-save, clear on send ----
    val draftKey = remember(groupId) {
        com.tuxunchat.android.data.DraftLogic.groupKey(groupId)
    }
    val draftsLoaded by app.drafts.loaded.collectAsState()
    var draftRestored by remember { mutableStateOf(false) }
    LaunchedEffect(draftsLoaded) {
        if (draftsLoaded && !draftRestored) {
            draftRestored = true
            val saved = app.drafts.draftFor(draftKey)
            if (saved != null && input.text.isEmpty()) {
                input = TextFieldValue(saved, TextRange(saved.length))
            }
        }
    }
    LaunchedEffect(input.text) {
        if (!draftRestored) return@LaunchedEffect
        kotlinx.coroutines.delay(500)
        app.drafts.setDraft(draftKey, input.text)
    }
    DisposableEffect(draftKey) {
        onDispose {
            // Leaving the page keeps whatever is still in the box (§13.4).
            app.drafts.setDraft(draftKey, input.text)
        }
    }

    fun reportSendFailure() {
        app.haptics.perform(HapticLevel.L4)
        scope.launch { snackbar.showSnackbar("没发出去，检查一下网络再试") }
    }

    fun sendText() {
        val text = input.text.trim()
        if (text.isEmpty()) return
        input = TextFieldValue("")
        app.drafts.setDraft(draftKey, "")
        attachOpen = false
        emojiOpen = false
        val quote = quoteTarget
        quoteTarget = null
        app.haptics.perform(HapticLevel.L2)
        scope.launch {
            if (!app.groups.sendText(groupId, text, quote = quote)) reportSendFailure()
        }
    }

    // ---- quote / forward / favorite (§12) ----

    fun senderNameOf(message: LocalGroupMessage): String =
        senderProfiles[message.senderId]?.let { app.displayName(it) }
            ?: if (message.senderId == myProfile.id) myProfile.shownName else "群成员"

    fun forwardSourceOf(message: LocalGroupMessage) =
        com.tuxunchat.android.data.ForwardSource.Group(
            message = message,
            groupId = groupId,
            groupName = group?.name ?: "群聊",
            senderName = senderNameOf(message)
        )

    fun forwardMessage(message: LocalGroupMessage) {
        val source = forwardSourceOf(message)
        com.tuxunchat.android.data.ForwardBus.source = source
        com.tuxunchat.android.data.ForwardBus.sources = listOf(source)
        app.haptics.perform(HapticLevel.L1)
        onOpenForward()
    }

    suspend fun favoriteOne(
        message: LocalGroupMessage
    ): com.tuxunchat.android.ui.chats.FavOutcome {
        if (message.isVideo()) {
            return com.tuxunchat.android.ui.chats.FavOutcome.SKIPPED
        }
        val favId = java.util.UUID.randomUUID().toString()
        val base = com.tuxunchat.android.data.FavoriteEntry(
            id = favId,
            kind = com.tuxunchat.android.data.FavoriteEntry.KIND_TEXT,
            sourceKind = com.tuxunchat.android.data.FavoriteEntry.SOURCE_GROUP,
            sourceId = groupId,
            sourceName = group?.name ?: "群聊",
            senderName = senderNameOf(message),
            originalMessageId = message.id,
            originalCreatedMs = message.createdMs,
            savedMs = System.currentTimeMillis()
        )
        val prepared: Pair<com.tuxunchat.android.data.FavoriteEntry, ByteArray?>? =
            when {
                message.isVoice() -> {
                    val bytes = app.groups.voicePlainBytes(message)
                    val duration = app.messageCrypto
                        .parseGroupVoicePayload(message.ciphertext)?.durationSec
                    if (bytes == null || duration == null) {
                        null
                    } else {
                        base.copy(
                            kind = com.tuxunchat.android.data.FavoriteEntry.KIND_VOICE,
                            fileName = "fav-$favId.m4a",
                            durationSec = duration
                        ) to bytes
                    }
                }
                message.isImage() -> {
                    val bytes = app.groups.imagePlainBytes(message)
                    if (bytes == null) {
                        null
                    } else {
                        base.copy(
                            kind = com.tuxunchat.android.data.FavoriteEntry.KIND_IMAGE,
                            fileName = "fav-$favId.jpg"
                        ) to bytes
                    }
                }
                else -> {
                    val body = app.groups.decryptEnvelope(message)?.body
                    if (body == null) {
                        null
                    } else {
                        base.copy(body = body) to null
                    }
                }
            }
        if (prepared == null) {
            return com.tuxunchat.android.ui.chats.FavOutcome.FAILED
        }
        return if (app.favorites.add(prepared.first, prepared.second)) {
            com.tuxunchat.android.ui.chats.FavOutcome.ADDED
        } else {
            com.tuxunchat.android.ui.chats.FavOutcome.DUPLICATE
        }
    }

    fun favoriteMessage(message: LocalGroupMessage) {
        scope.launch {
            when (favoriteOne(message)) {
                com.tuxunchat.android.ui.chats.FavOutcome.ADDED -> {
                    app.haptics.perform(HapticLevel.L2)
                    snackbar.showSnackbar("已收藏")
                }
                com.tuxunchat.android.ui.chats.FavOutcome.DUPLICATE ->
                    snackbar.showSnackbar("已经收藏过了")
                else -> {
                    app.haptics.perform(HapticLevel.L4)
                    snackbar.showSnackbar("这条消息现在收藏不了")
                }
            }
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

    // ---- video (§13.1): pick from album or record with the system camera ----

    fun sendVideoBytes(bytes: ByteArray, thumbBytes: ByteArray, durationSec: Int) {
        app.haptics.perform(HapticLevel.L2)
        scope.launch {
            if (!app.groups.sendVideo(groupId, bytes, thumbBytes, durationSec)) {
                reportSendFailure()
            }
        }
    }

    fun handleVideoUri(uri: android.net.Uri, deleteAfter: File? = null) {
        scope.launch {
            when (val result = com.tuxunchat.android.util.VideoIntake.load(context, uri)) {
                is com.tuxunchat.android.util.VideoIntake.Result.Ok ->
                    sendVideoBytes(
                        result.loaded.bytes,
                        result.loaded.thumbJpeg,
                        result.loaded.durationSec
                    )
                is com.tuxunchat.android.util.VideoIntake.Result.Rejected -> {
                    app.haptics.perform(HapticLevel.L4)
                    snackbar.showSnackbar(result.reason)
                }
                com.tuxunchat.android.util.VideoIntake.Result.Failed -> {
                    app.haptics.perform(HapticLevel.L4)
                    snackbar.showSnackbar("这个视频读不出来，换一个试试")
                }
            }
            deleteAfter?.let { runCatching { it.delete() } }
        }
    }

    val pickVideo = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        attachOpen = false
        if (uri != null) handleVideoUri(uri)
    }

    var recordFile by remember { mutableStateOf<File?>(null) }
    var recordUri by remember { mutableStateOf<android.net.Uri?>(null) }
    val recordVideo = rememberLauncherForActivityResult(
        ActivityResultContracts.CaptureVideo()
    ) { ok ->
        attachOpen = false
        val file = recordFile
        val uri = recordUri
        if (ok && uri != null && file != null && file.exists()) {
            handleVideoUri(uri, deleteAfter = file)
        }
    }

    fun launchRecordVideo() {
        val dir = File(context.cacheDir, "videos").apply { mkdirs() }
        val file = File(dir, "record-${System.currentTimeMillis()}.mp4")
        recordFile = file
        val uri = FileProvider.getUriForFile(
            context, "${context.packageName}.fileprovider", file
        )
        recordUri = uri
        recordVideo.launch(uri)
    }

    // ---- multi-select (§13.5) ----

    var multiSelect by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirmMultiDelete by remember { mutableStateOf(false) }

    fun exitMultiSelect() {
        multiSelect = false
        selectedIds = emptySet()
    }

    fun enterMultiSelect(message: LocalGroupMessage) {
        multiSelect = true
        selectedIds = setOf(message.id)
        app.haptics.perform(HapticLevel.L1)
    }

    fun toggleSelect(message: LocalGroupMessage) {
        selectedIds = com.tuxunchat.android.data.MultiSelectLogic.toggle(
            selectedIds, message.id
        )
        app.haptics.perform(HapticLevel.L1)
    }

    fun selectedMessages(): List<LocalGroupMessage> =
        messages.filter { it.id in selectedIds }
            .sortedWith(compareBy<LocalGroupMessage> { it.createdMs }.thenBy { it.id })

    fun multiForward() {
        val picked = selectedMessages()
        if (picked.isEmpty()) return
        val sources = picked.map { forwardSourceOf(it) }
        com.tuxunchat.android.data.ForwardBus.sources = sources
        com.tuxunchat.android.data.ForwardBus.source = sources.first()
        exitMultiSelect()
        app.haptics.perform(HapticLevel.L1)
        onOpenForward()
    }

    fun multiFavorite() {
        val picked = selectedMessages()
        if (picked.isEmpty()) return
        scope.launch {
            var added = 0
            var skipped = 0
            for (message in picked) {
                when (favoriteOne(message)) {
                    com.tuxunchat.android.ui.chats.FavOutcome.ADDED -> added++
                    else -> skipped++
                }
            }
            exitMultiSelect()
            if (added > 0) app.haptics.perform(HapticLevel.L2)
            snackbar.showSnackbar(
                when {
                    skipped == 0 -> "已收藏 $added 条"
                    added == 0 -> "选中的都没收藏成（已收藏过或暂不支持）"
                    else -> "已收藏 $added 条，$skipped 条已收藏过或跳过"
                }
            )
        }
    }

    fun multiDelete() {
        val picked = selectedMessages()
        scope.launch {
            for (message in picked) {
                app.groupStore.deleteLocal(message.id)
            }
            exitMultiSelect()
            app.haptics.perform(HapticLevel.L2)
            snackbar.showSnackbar("已在这台手机上删除，群里其他人那边还在")
        }
    }

    androidx.activity.compose.BackHandler(enabled = multiSelect) {
        exitMultiSelect()
    }

    val blockedReason = when {
        !Backend.isReady -> "服务器还没配置好"
        iAmMember == false -> "你已不在这个群里，只能看之前的记录"
        else -> null
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            if (multiSelect) {
                TopAppBar(
                    title = { Text("已选 ${selectedIds.size} 条") },
                    navigationIcon = {
                        IconButton(onClick = { exitMultiSelect() }) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = "退出多选"
                            )
                        }
                    }
                )
            } else {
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
            }
        },
        bottomBar = {
            if (multiSelect) {
                com.tuxunchat.android.ui.chats.MultiSelectBar(
                    count = selectedIds.size,
                    onForward = { multiForward() },
                    onFavorite = { multiFavorite() },
                    onDelete = { confirmMultiDelete = true }
                )
            } else {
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
                onPickVideo = {
                    pickVideo.launch(
                        PickVisualMediaRequest(
                            ActivityResultContracts.PickVisualMedia.VideoOnly
                        )
                    )
                },
                onRecordVideo = { launchRecordVideo() },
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
                haptics = app.haptics,
                quoteSender = quoteTarget?.senderName,
                quoteSummary = quoteTarget?.summary,
                onClearQuote = {
                    quoteTarget = null
                    app.haptics.perform(HapticLevel.L1)
                }
            )
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            com.tuxunchat.android.ui.chats.ChatBackgroundLayer(app)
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
                    myName = myProfile.shownName,
                    messages = messages,
                    senderProfiles = senderDisplay,
                    hasKey = hasKey,
                    multiSelect = multiSelect,
                    selectedIds = selectedIds,
                    onToggleSelect = { message -> toggleSelect(message) },
                    onMultiSelect = { message -> enterMultiSelect(message) },
                    onOpenVideo = onOpenVideo,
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
                    onOpenImage = onOpenImage,
                    onQuote = { quote ->
                        quoteTarget = quote
                        app.haptics.perform(HapticLevel.L1)
                    },
                    onForward = { message -> forwardMessage(message) },
                    onFavorite = { message -> favoriteMessage(message) },
                    onQuoteMissing = {
                        app.haptics.perform(HapticLevel.L4)
                        scope.launch { snackbar.showSnackbar("原消息不在这台手机上") }
                    }
                )
            }
        }
    }

    if (confirmMultiDelete) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmMultiDelete = false },
            title = { Text("删除选中的消息") },
            text = {
                Text("删掉选中的 ${selectedIds.size} 条？只删这台手机上的，群里其他人那边还在。")
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        confirmMultiDelete = false
                        multiDelete()
                    },
                    colors = androidx.compose.material3.ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) { Text("删除") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = { confirmMultiDelete = false }
                ) { Text("取消") }
            }
        )
    }
}

@Composable
private fun GroupMessageList(
    app: TuxunChatApp,
    myId: String,
    myName: String,
    messages: List<LocalGroupMessage>,
    senderProfiles: Map<String, Profile>,
    hasKey: Boolean,
    multiSelect: Boolean,
    selectedIds: Set<String>,
    onToggleSelect: (LocalGroupMessage) -> Unit,
    onMultiSelect: (LocalGroupMessage) -> Unit,
    onOpenVideo: () -> Unit,
    onRetry: (LocalGroupMessage) -> Unit,
    onDelete: (LocalGroupMessage) -> Unit,
    onOpenImage: () -> Unit,
    onQuote: (com.tuxunchat.android.data.QuoteData) -> Unit,
    onForward: (LocalGroupMessage) -> Unit,
    onFavorite: (LocalGroupMessage) -> Unit,
    onQuoteMissing: () -> Unit
) {
    val scope = rememberCoroutineScope()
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
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    var highlightId by remember { mutableStateOf<String?>(null) }

    fun locateQuote(quotedId: String) {
        val reversed = timeline.asReversed()
        val index = reversed.indexOfFirst {
            it is GroupLogic.GroupTimelineItem.Entry && it.message.id == quotedId
        }
        if (index < 0) {
            onQuoteMissing()
        } else {
            scope.launch {
                listState.animateScrollToItem(index)
                highlightId = quotedId
                kotlinx.coroutines.delay(1200)
                if (highlightId == quotedId) highlightId = null
            }
        }
    }

    LazyColumn(
        state = listState,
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
                is GroupLogic.GroupTimelineItem.Entry ->
                    com.tuxunchat.android.ui.chats.SelectableRow(
                        active = multiSelect,
                        selected = item.message.id in selectedIds,
                        onToggle = { onToggleSelect(item.message) }
                    ) {
                        GroupMessageBubble(
                            app = app,
                            message = item.message,
                            mine = item.message.isMine(myId),
                            sender = senderProfiles[item.message.senderId],
                            myName = myName,
                            hasKey = hasKey,
                            fresh = seen != null && item.message.isMine(myId) &&
                                item.message.id !in seen,
                            highlighted = item.message.id == highlightId,
                            onRetry = { onRetry(item.message) },
                            onDelete = { onDelete(item.message) },
                            onOpenImage = onOpenImage,
                            onQuote = onQuote,
                            onLocateQuote = { quotedId -> locateQuote(quotedId) },
                            onForward = onForward,
                            onFavorite = onFavorite,
                            onOpenVideo = onOpenVideo,
                            onMultiSelect = onMultiSelect
                        )
                    }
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
    myName: String,
    hasKey: Boolean,
    fresh: Boolean,
    highlighted: Boolean = false,
    onRetry: () -> Unit,
    onDelete: () -> Unit,
    onOpenImage: () -> Unit,
    onQuote: (com.tuxunchat.android.data.QuoteData) -> Unit = {},
    onLocateQuote: (String) -> Unit = {},
    onForward: (LocalGroupMessage) -> Unit = {},
    onFavorite: (LocalGroupMessage) -> Unit = {},
    onOpenVideo: () -> Unit = {},
    onMultiSelect: (LocalGroupMessage) -> Unit = {}
) {
    val clipboard = LocalClipboardManager.current
    var menuOpen by remember { mutableStateOf(false) }
    val decoded: com.tuxunchat.android.data.TextEnvelope.Decoded? =
        if (!message.isImage() && !message.isVoice() && !message.isVideo()) {
            remember(message.id, message.ciphertext, hasKey) {
                app.groups.decryptEnvelope(message)
            }
        } else {
            null
        }
    val plain: String? = decoded?.body
    val forwarded = when {
        message.isVideo() ->
            app.messageCrypto.parseGroupVideoPayload(message.ciphertext)?.forwarded == true
        message.isVoice() ->
            app.messageCrypto.parseGroupVoicePayload(message.ciphertext)?.forwarded == true
        message.isImage() ->
            app.messageCrypto.parseGroupImagePayload(message.ciphertext)?.forwarded == true
        else -> decoded?.forwarded == true
    }
    val actionable = !message.pending && !message.failed
    val canQuote = actionable &&
        (message.isImage() || message.isVoice() || message.isVideo() || decoded != null)
    val canForward = canQuote
    // Favorites have no video kind (§13.1), so video is forward-only.
    val canFavorite = actionable &&
        (message.isImage() || message.isVoice() || decoded != null)

    fun quoteData(): com.tuxunchat.android.data.QuoteData =
        com.tuxunchat.android.data.QuoteData(
            messageId = message.id,
            senderName = if (mine) myName else sender?.shownName ?: "群成员",
            summary = com.tuxunchat.android.data.TextEnvelope.summarize(
                isVoice = message.isVoice(),
                isImage = message.isImage(),
                textBody = decoded?.body,
                isVideo = message.isVideo()
            )
        )

    val bubbleShape = if (mine) {
        RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp)
    } else {
        RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 6.dp, bottomEnd = 20.dp)
    }
    val baseBubbleColor = if (mine) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainer
    }
    val bubbleColor by androidx.compose.animation.animateColorAsState(
        targetValue = if (highlighted) {
            MaterialTheme.colorScheme.tertiaryContainer
        } else {
            baseBubbleColor
        },
        label = "groupBubbleHighlight"
    )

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
                        Column {
                            if (message.isVideo()) {
                                GroupVideoBubbleContent(
                                    app = app,
                                    message = message,
                                    onOpenVideo = onOpenVideo,
                                    onLongPress = { menuOpen = true }
                                )
                            } else if (message.isVoice()) {
                                GroupVoiceBubbleContent(
                                    app = app,
                                    message = message,
                                    mine = mine,
                                    onLongPress = { menuOpen = true }
                                )
                            } else if (message.isImage()) {
                                GroupImageBubbleContent(
                                    app = app,
                                    message = message,
                                    onOpenImage = onOpenImage,
                                    onLongPress = { menuOpen = true }
                                )
                            } else {
                                Column(
                                    modifier = Modifier.padding(
                                        horizontal = 14.dp, vertical = 10.dp
                                    )
                                ) {
                                    val quote = decoded?.quote
                                    if (quote != null) {
                                        com.tuxunchat.android.ui.chats.QuoteBlock(
                                            quote = quote,
                                            onClick = { onLocateQuote(quote.messageId) },
                                            modifier = Modifier.padding(bottom = 6.dp)
                                        )
                                    }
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
                                        }
                                    )
                                }
                            }
                            if (forwarded) {
                                com.tuxunchat.android.ui.chats.ForwardedCaption(
                                    modifier = Modifier.padding(
                                        start = 14.dp, end = 14.dp, bottom = 8.dp
                                    )
                                )
                            }
                        }
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        if (!message.isImage() && !message.isVoice() && !message.isVideo() && plain != null) {
                            DropdownMenuItem(
                                text = { Text("复制") },
                                onClick = {
                                    menuOpen = false
                                    clipboard.setText(AnnotatedString(plain))
                                }
                            )
                        }
                        if (canQuote) {
                            DropdownMenuItem(
                                text = { Text("引用") },
                                onClick = {
                                    menuOpen = false
                                    onQuote(quoteData())
                                }
                            )
                        }
                        if (canForward) {
                            DropdownMenuItem(
                                text = { Text("转发") },
                                onClick = {
                                    menuOpen = false
                                    onForward(message)
                                }
                            )
                        }
                        if (canFavorite) {
                            DropdownMenuItem(
                                text = { Text("收藏") },
                                onClick = {
                                    menuOpen = false
                                    onFavorite(message)
                                }
                            )
                        }
                        if (actionable) {
                            DropdownMenuItem(
                                text = { Text("多选") },
                                onClick = {
                                    menuOpen = false
                                    onMultiSelect(message)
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
    mine: Boolean,
    onLongPress: () -> Unit = {}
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
            .combinedClickable(onClick = { onTap() }, onLongClick = onLongPress)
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
    onOpenImage: () -> Unit,
    onLongPress: () -> Unit = {}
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
                onLongClick = onLongPress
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

/**
 * Group video bubble body (§13.1): the one-to-one video bubble fed
 * by the group pipeline — thumbnail first, whole video only on tap,
 * decrypted in memory and handed to the shared full-screen player.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GroupVideoBubbleContent(
    app: TuxunChatApp,
    message: LocalGroupMessage,
    onOpenVideo: () -> Unit,
    onLongPress: () -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    var retryTick by remember(message.id) { mutableIntStateOf(0) }
    var thumbBytes by remember(message.id) { mutableStateOf<ByteArray?>(null) }
    var thumbFailed by remember(message.id) { mutableStateOf(false) }
    var opening by remember(message.id) { mutableStateOf(false) }
    var openFailed by remember(message.id) { mutableStateOf(false) }
    val durationSec = remember(message.ciphertext) {
        app.messageCrypto.parseGroupVideoPayload(message.ciphertext)?.durationSec ?: 1
    }

    LaunchedEffect(message.id, retryTick) {
        thumbFailed = false
        val loaded = app.groups.videoThumbBytes(message)
        if (loaded == null) {
            thumbFailed = true
        } else {
            thumbBytes = loaded
        }
    }

    val bitmap = remember(thumbBytes) {
        thumbBytes?.let {
            try {
                BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap()
            } catch (e: Exception) {
                null
            }
        }
    }

    fun open() {
        if (opening) return
        opening = true
        openFailed = false
        scope.launch {
            val bytes = app.groups.videoPlainBytes(message)
            opening = false
            if (bytes == null) {
                openFailed = true
            } else {
                com.tuxunchat.android.ui.chats.VideoPlayerState.bytes = bytes
                onOpenVideo()
            }
        }
    }

    Box(
        modifier = Modifier
            .size(width = 220.dp, height = 165.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .combinedClickable(
                onClick = {
                    when {
                        thumbFailed -> retryTick++
                        bitmap != null -> open()
                    }
                },
                onLongClick = onLongPress
            ),
        contentAlignment = Alignment.Center
    ) {
        when {
            bitmap != null -> Image(
                bitmap = bitmap,
                contentDescription = "视频消息",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().height(165.dp)
            )
            thumbFailed -> Column(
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
                    "视频没加载出来，点一下重试",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
            else -> CircularProgressIndicator(modifier = Modifier.size(24.dp))
        }
        if (bitmap != null) {
            Surface(
                shape = RoundedCornerShape(percent = 50),
                color = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.45f),
                modifier = Modifier.size(48.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (opening) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.dp,
                            color = androidx.compose.ui.graphics.Color.White
                        )
                    } else {
                        Icon(
                            Icons.Filled.PlayArrow,
                            contentDescription = "播放视频",
                            tint = androidx.compose.ui.graphics.Color.White,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
            }
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.55f),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
            ) {
                Text(
                    com.tuxunchat.android.util.VideoLimits.durationLabel(durationSec),
                    style = MaterialTheme.typography.labelSmall,
                    color = androidx.compose.ui.graphics.Color.White,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
            if (openFailed) {
                Text(
                    "视频解不开",
                    style = MaterialTheme.typography.bodySmall,
                    color = androidx.compose.ui.graphics.Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp)
                )
            }
        }
    }
}
