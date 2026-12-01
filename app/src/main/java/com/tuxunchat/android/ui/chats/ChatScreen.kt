package com.tuxunchat.android.ui.chats

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mood
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Button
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
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import com.tuxunchat.android.data.BubbleState
import com.tuxunchat.android.data.ChatLogic
import com.tuxunchat.android.data.LocalMessage
import com.tuxunchat.android.data.MessageRow
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.RelationState
import com.tuxunchat.android.data.Relations
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.util.HapticLevel
import com.tuxunchat.android.util.ImageShrink
import kotlinx.coroutines.launch
import java.io.File
import java.time.ZoneId

/**
 * One-to-one encrypted conversation (design card §3). Messages come
 * from the local store (ciphertext), are decrypted in memory for
 * display, and are sent through [com.tuxunchat.android.data.ChatRepository].
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ChatScreen(
    app: TuxunChatApp,
    myProfile: Profile,
    peerId: String,
    onOpenEncryptionInfo: () -> Unit,
    onOpenPeerProfile: () -> Unit,
    onOpenImage: () -> Unit,
    onOpenVideo: () -> Unit,
    onOpenForward: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var peer by remember { mutableStateOf<Profile?>(null) }
    var relation by remember { mutableStateOf<RelationState?>(null) }
    var peerKey by remember { mutableStateOf<ByteArray?>(null) }
    var headerLoaded by remember { mutableStateOf(false) }

    // My local remark for this friend drives every name on this page (§13.2).
    val remarks by app.remarks.remarks.collectAsState()
    val peerDisplay = remember(peer, remarks) { peer?.let { app.displayProfile(it) } }

    val allMessages by app.chatStore.messages.collectAsState()
    val storeLoaded by app.chatStore.loaded.collectAsState()
    val messages = remember(allMessages, peerId) {
        allMessages.filter { it.peerId(myProfile.id) == peerId }
            .sortedWith(compareBy<LocalMessage> { it.createdMs }.thenBy { it.id })
    }

    LaunchedEffect(peerId) {
        val profileOutcome = app.friends.profileById(peerId)
        if (profileOutcome is RepoOutcome.Ok) peer = profileOutcome.value
        val relOutcome = app.friends.loadFriendships()
        if (relOutcome is RepoOutcome.Ok) {
            relation = Relations.stateBetween(myProfile.id, peerId, relOutcome.value)
        }
        peerKey = app.chat.peerPublicKey(peerId)
        headerLoaded = true
        app.chat.openConversation(peerId)
    }
    DisposableEffect(peerId) {
        onDispose {
            app.chat.closeConversation()
            app.voicePlayer.stop()
        }
    }
    // C2: if the peer adopted a new identity, the cached public key
    // opens nothing they sent since. When incoming text rows exist
    // but none of them decrypt, fetch the peer's current key once
    // and swap it in instead of showing "cannot decrypt" forever.
    var keyRefreshed by remember { mutableStateOf(false) }
    LaunchedEffect(messages, peerKey) {
        val key = peerKey ?: return@LaunchedEffect
        if (keyRefreshed) return@LaunchedEffect
        val incoming = messages.filter {
            it.senderId == peerId && it.msgType == MessageRow.TYPE_TEXT
        }
        if (incoming.isEmpty()) return@LaunchedEffect
        val anyOpens = incoming.any { app.chat.decryptText(it, key) != null }
        if (!anyOpens) {
            keyRefreshed = true
            app.chat.peerPublicKey(peerId, forceRefresh = true)?.let { peerKey = it }
        }
    }
    // Anything arriving while this page is open counts as read.
    LaunchedEffect(messages) {
        if (messages.any {
                it.senderId == peerId && ChatLogic.isUnreadIncoming(it, myProfile.id)
            }
        ) {
            app.chat.markRead(peerId)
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
    val draftKey = remember(peerId) {
        com.tuxunchat.android.data.DraftLogic.peerKey(peerId)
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
            if (!app.chat.sendText(peerId, text, quote = quote)) reportSendFailure()
        }
    }

    // ---- quote / forward / favorite (§12) ----

    fun forwardSourceOf(message: LocalMessage) =
        com.tuxunchat.android.data.ForwardSource.Peer(
            message = message,
            peerId = peerId,
            peerName = peerDisplay?.shownName ?: "好友",
            senderName = if (message.isMine(myProfile.id)) {
                myProfile.shownName
            } else {
                peerDisplay?.shownName ?: "对方"
            }
        )

    fun forwardMessage(message: LocalMessage) {
        val source = forwardSourceOf(message)
        com.tuxunchat.android.data.ForwardBus.source = source
        com.tuxunchat.android.data.ForwardBus.sources = listOf(source)
        app.haptics.perform(HapticLevel.L1)
        onOpenForward()
    }

    suspend fun favoriteOne(message: LocalMessage): FavOutcome {
        if (message.isVideo()) return FavOutcome.SKIPPED
        val key = peerKey
        val favId = java.util.UUID.randomUUID().toString()
        val base = com.tuxunchat.android.data.FavoriteEntry(
            id = favId,
            kind = com.tuxunchat.android.data.FavoriteEntry.KIND_TEXT,
            sourceKind = com.tuxunchat.android.data.FavoriteEntry.SOURCE_PEER,
            sourceId = peerId,
            sourceName = peerDisplay?.shownName ?: "好友",
            senderName = if (message.isMine(myProfile.id)) {
                myProfile.shownName
            } else {
                peerDisplay?.shownName ?: "对方"
            },
            originalMessageId = message.id,
            originalCreatedMs = message.createdMs,
            savedMs = System.currentTimeMillis()
        )
        val prepared: Pair<com.tuxunchat.android.data.FavoriteEntry, ByteArray?>? =
            when {
                message.isVoice() -> {
                    val bytes = if (key != null) {
                        app.chat.voicePlainBytes(message, key)
                    } else {
                        null
                    }
                    val duration = app.messageCrypto
                        .parseVoicePayload(message.ciphertext)?.durationSec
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
                    val bytes = if (key != null) {
                        app.chat.imagePlainBytes(message, key)
                    } else {
                        null
                    }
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
                    val body = if (key != null) {
                        app.chat.decryptEnvelope(message, key)?.body
                    } else {
                        null
                    }
                    if (body == null) {
                        null
                    } else {
                        base.copy(body = body) to null
                    }
                }
            }
        if (prepared == null) return FavOutcome.FAILED
        return if (app.favorites.add(prepared.first, prepared.second)) {
            FavOutcome.ADDED
        } else {
            FavOutcome.DUPLICATE
        }
    }

    fun favoriteMessage(message: LocalMessage) {
        scope.launch {
            when (favoriteOne(message)) {
                FavOutcome.ADDED -> {
                    app.haptics.perform(HapticLevel.L2)
                    snackbar.showSnackbar("已收藏")
                }
                FavOutcome.DUPLICATE -> snackbar.showSnackbar("已经收藏过了")
                FavOutcome.FAILED, FavOutcome.SKIPPED -> {
                    app.haptics.perform(HapticLevel.L4)
                    snackbar.showSnackbar("这条消息现在收藏不了")
                }
            }
        }
    }

    fun sendImageBytes(bytes: ByteArray) {
        app.haptics.perform(HapticLevel.L2)
        scope.launch {
            if (!app.chat.sendImage(peerId, bytes)) reportSendFailure()
        }
    }

    fun sendVoiceBytes(bytes: ByteArray, durationSec: Int) {
        app.haptics.perform(HapticLevel.L2)
        scope.launch {
            if (!app.chat.sendVoice(peerId, bytes, durationSec)) reportSendFailure()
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
            if (!app.chat.sendVideo(peerId, bytes, thumbBytes, durationSec)) {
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

    fun enterMultiSelect(message: LocalMessage) {
        multiSelect = true
        selectedIds = setOf(message.id)
        app.haptics.perform(HapticLevel.L1)
    }

    fun toggleSelect(message: LocalMessage) {
        selectedIds = com.tuxunchat.android.data.MultiSelectLogic.toggle(
            selectedIds, message.id
        )
        app.haptics.perform(HapticLevel.L1)
    }

    fun selectedMessages(): List<LocalMessage> =
        messages.filter { it.id in selectedIds }
            .sortedWith(compareBy<LocalMessage> { it.createdMs }.thenBy { it.id })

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
                    FavOutcome.ADDED -> added++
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
                app.chatStore.deleteLocal(message.id)
            }
            exitMultiSelect()
            app.haptics.perform(HapticLevel.L2)
            snackbar.showSnackbar("已在这台手机上删除，对方那边还在")
        }
    }

    androidx.activity.compose.BackHandler(enabled = multiSelect) {
        exitMultiSelect()
    }

    val isFriend = relation == RelationState.FRIEND
    val inputBlockedReason = when {
        relation == null -> null
        !isFriend -> when (relation) {
            // Deleted-friend wording (§13.3): records stay, sending is blocked.
            RelationState.NONE -> "你们已不是好友，发不出新消息；想聊天先重新加好友"
            else -> "你们还不是好友，暂时不能发消息"
        }
        peerKey == null && headerLoaded -> "对方还没有加密密钥，暂时不能发消息"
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
                        Text(peerDisplay?.shownName ?: "聊天")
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
                                "消息已端到端加密",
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
                        onOpenPeerProfile()
                    }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "对方资料")
                    }
                }
            )
            }
        },
        bottomBar = {
            if (multiSelect) {
                MultiSelectBar(
                    count = selectedIds.size,
                    onForward = { multiForward() },
                    onFavorite = { multiFavorite() },
                    onDelete = { confirmMultiDelete = true }
                )
            } else {
            ChatInputBar(
                input = input,
                onInputChange = { input = it },
                blockedReason = if (Backend.isReady) inputBlockedReason else "服务器还没配置好",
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
            ChatBackgroundLayer(app)
            when {
                !Backend.isReady -> EmptyState(
                    icon = Icons.Filled.WifiOff,
                    title = "服务器还没配置好",
                    subtitle = "填好服务器钥匙后，加密聊天就能用了"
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
                                if (isFriend) {
                                    "你们已是好友，发第一条消息吧"
                                } else {
                                    "成为好友后就能开始加密聊天"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                "这段对话里的消息只有你们两台手机能解开",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
                else -> MessageList(
                    app = app,
                    myId = myProfile.id,
                    myName = myProfile.shownName,
                    peer = peerDisplay,
                    peerKey = peerKey,
                    messages = messages,
                    multiSelect = multiSelect,
                    selectedIds = selectedIds,
                    onToggleSelect = { message -> toggleSelect(message) },
                    onMultiSelect = { message -> enterMultiSelect(message) },
                    onOpenVideo = onOpenVideo,
                    onRetry = { message ->
                        scope.launch {
                            if (!app.chat.retrySend(message)) reportSendFailure()
                        }
                    },
                    onDelete = { message ->
                        scope.launch {
                            app.chatStore.deleteLocal(message.id)
                            snackbar.showSnackbar("已在这台手机上删除，对方那边还在")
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
                Text("删掉选中的 ${selectedIds.size} 条？只删这台手机上的，对方那边还在。")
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

/** Outcome of one favorite attempt, shared by single and multi-select (§13.5). */
enum class FavOutcome { ADDED, DUPLICATE, FAILED, SKIPPED }

@Composable
private fun MessageList(
    app: TuxunChatApp,
    myId: String,
    myName: String,
    peer: Profile?,
    peerKey: ByteArray?,
    messages: List<LocalMessage>,
    multiSelect: Boolean,
    selectedIds: Set<String>,
    onToggleSelect: (LocalMessage) -> Unit,
    onMultiSelect: (LocalMessage) -> Unit,
    onOpenVideo: () -> Unit,
    onRetry: (LocalMessage) -> Unit,
    onDelete: (LocalMessage) -> Unit,
    onOpenImage: () -> Unit,
    onQuote: (com.tuxunchat.android.data.QuoteData) -> Unit,
    onForward: (LocalMessage) -> Unit,
    onFavorite: (LocalMessage) -> Unit,
    onQuoteMissing: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val timeline = remember(messages) {
        ChatLogic.buildTimeline(messages, ZoneId.systemDefault(), System.currentTimeMillis())
    }
    // Ids present at first composition must not pop in; only later arrivals do.
    val initialIds = remember { mutableStateOf<Set<String>?>(null) }
    LaunchedEffect(messages) {
        if (initialIds.value == null) {
            initialIds.value = messages.map { it.id }.toSet()
        }
    }
    val seen = initialIds.value
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    var highlightId by remember { mutableStateOf<String?>(null) }

    // Tap on a quote block: scroll to the original and pulse it, or
    // say plainly that it is not on this device (§12.2).
    fun locateQuote(quotedId: String) {
        val reversed = timeline.asReversed()
        val index = reversed.indexOfFirst {
            it is ChatLogic.TimelineItem.Entry && it.message.id == quotedId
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
                is ChatLogic.TimelineItem.Separator -> Box(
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
                is ChatLogic.TimelineItem.Entry -> SelectableRow(
                    active = multiSelect,
                    selected = item.message.id in selectedIds,
                    onToggle = { onToggleSelect(item.message) }
                ) {
                    MessageBubble(
                        app = app,
                        message = item.message,
                        mine = item.message.isMine(myId),
                        peer = peer,
                        peerKey = peerKey,
                        fresh = seen != null && item.message.isMine(myId) &&
                            item.message.id !in seen,
                        myName = myName,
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
