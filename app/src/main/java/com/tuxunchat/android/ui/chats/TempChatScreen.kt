package com.tuxunchat.android.ui.chats

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.Backend
import com.tuxunchat.android.data.ChatLogic
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.util.HapticLevel
import com.tuxunchat.android.util.ImageShrink
import kotlinx.coroutines.launch
import java.io.File
import java.time.ZoneId

/**
 * The screenshot-blocked temporary conversation (§59.17).
 *
 * Rules of the room, enforced here and stated on its first card:
 * screenshot protection while the room is on screen (no
 * screenshots, no recents preview), everything expires 30 days
 * after the room opened (server cleanup + the local store hides
 * expired rooms), and the other side's images cannot be saved
 * to the gallery unless that side switches "allow save" on in
 * this room.
 *
 * §74.8: the composer is no longer a reduced home-grown bar —
 * the room uses the same ChatInputBar as the ordinary chat
 * (voice, emoji, stickers, quote, spoiler typing, the burn
 * stopwatch, the full attach grid) with the room's own wiring:
 * every send carries the room id, and the room's burn choice
 * rides as the sends' burn override. Three lines are NOT
 * crossed, and this screen keeps them: room text is never
 * copyable (the bubble menu offers no copy item in a room and
 * nothing here adds a selection surface), nothing forwards out
 * of the room (the menu's forward/favorite/multi-select items
 * stay gated off by MessageBubble's tempRoom flag, and the
 * attach grid drops the contact-card and location items — a
 * card is a third person's identity, a location a keepable
 * record), and the peer's images stay unsaveable unless the
 * peer's own allow-save switch says otherwise (imageSaveAllowed
 * below, unchanged).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TempChatScreen(
    app: TuxunChatApp,
    myProfile: Profile,
    roomId: String,
    onOpenImage: () -> Unit,
    onOpenVideo: () -> Unit = {},
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    // Screenshot protection for exactly the room's lifetime on
    // screen — held through SecureWindowFlag (§60 F3):
    // MainActivity is the window flag's only writer, so leaving
    // the room can never clear the user's own "hide in recents"
    // protection by accident.
    DisposableEffect(Unit) {
        com.tuxunchat.android.util.SecureWindowFlag.acquire("temp-room")
        onDispose {
            com.tuxunchat.android.util.SecureWindowFlag.release("temp-room")
        }
    }

    val rooms by app.tempConvs.rooms.collectAsState()
    var roomLoaded by remember { mutableStateOf(false) }
    LaunchedEffect(roomId) {
        app.tempConvs.refresh()
        roomLoaded = true
    }
    val room = rooms.firstOrNull { it.id == roomId }
    val peerId = room?.peerId(myProfile.id)

    var peer by remember { mutableStateOf<Profile?>(null) }
    var peerKey by remember { mutableStateOf<ByteArray?>(null) }
    val remarks by app.remarks.remarks.collectAsState()
    val peerDisplay = remember(peer, remarks) { peer?.let { app.displayProfile(it) } }
    LaunchedEffect(peerId) {
        val pid = peerId ?: return@LaunchedEffect
        val outcome = app.friends.profileById(pid)
        if (outcome is RepoOutcome.Ok) peer = outcome.value
        peerKey = app.chat.peerPublicKey(pid)
    }

    val allMessages by app.chatStore.messages.collectAsState()
    val messages = remember(allMessages, roomId) {
        allMessages.filter { it.tempId == roomId }
            .sortedWith(compareBy<com.tuxunchat.android.data.LocalMessage> { it.createdMs }.thenBy { it.id })
    }

    // §62 F1: the room stamps its own rows read while it is on
    // screen — on entry and whenever a new room row lands. (The
    // ordinary conversation's markRead deliberately never touches
    // room rows, so without this the peer would never see a room
    // message as read, and the rows would sit "unread" forever.)
    val unreadRoomRows = messages.count {
        it.recipientId == myProfile.id && it.readAt == null &&
            !it.id.startsWith(com.tuxunchat.android.data.LocalChatStore.LOCAL_ID_PREFIX)
    }
    LaunchedEffect(roomId, peerId, unreadRoomRows) {
        val pid = peerId ?: return@LaunchedEffect
        if (unreadRoomRows > 0) {
            runCatching { app.chat.markTempRoomRead(roomId, pid) }
        }
    }

    // §74.13: the room gets the same decrypt-failure probe as
    // the ordinary chat (it previously loaded the peer key once
    // and never re-checked): when the peer's newest room text
    // rows all fail to open, re-fetch their current key before
    // anything is declared undecryptable. Gated on the probe
    // set's newest row id, like ChatScreen.
    var lastProbedTopId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(messages, peerKey) {
        val pid = peerId ?: return@LaunchedEffect
        val key = peerKey ?: return@LaunchedEffect
        val probe = com.tuxunchat.android.data.KeyProbeLogic
            .probeSlice(messages, pid)
        if (probe.isEmpty()) return@LaunchedEffect
        val topId = probe.last().id
        if (topId == lastProbedTopId) return@LaunchedEffect
        val anyOpens = probe.any { app.chat.decryptText(it, key) != null }
        if (!anyOpens) {
            lastProbedTopId = topId
            app.chat.peerPublicKey(pid, forceRefresh = true)
                ?.let { peerKey = it }
        }
    }

    // §74.7: own-bubble colour, collected once by the host.
    val bubbleColorId by app.settings.ownBubbleColor.collectAsState(
        initial = com.tuxunchat.android.util.OwnBubbleColors.THEME_ID
    )
    val ownBubblePaint =
        com.tuxunchat.android.util.rememberOwnBubblePaint(bubbleColorId)

    val sendFailedText = stringResource(R.string.chat_send_failed_snack)
    val sendRejectedText = stringResource(R.string.chat_send_failed_server)
    val sendKeyFailedText = stringResource(R.string.chat_send_failed_key)
    val tooLongText = stringResource(
        R.string.input_too_long,
        com.tuxunchat.android.util.TextLimits.MESSAGE_MAX
    )
    val tooShortText = stringResource(R.string.chat_too_short)
    val openFailedText = stringResource(R.string.ext_open_failed)
    val cameraDeniedText = stringResource(R.string.chat_camera_denied)
    val stickerAddedText = stringResource(R.string.chat_sticker_added)
    val stickerFailedText = stringResource(R.string.chat_sticker_failed)
    val allowSaveFailedText = stringResource(R.string.temp_allow_save_failed)
    val mediaBlockedText = stringResource(R.string.media_blocked_notice)

    fun reportSendFailure() {
        val text = when (app.chat.lastSendFailure) {
            com.tuxunchat.android.data.SendFailureKind.SERVER_REJECTED ->
                sendRejectedText
            com.tuxunchat.android.data.SendFailureKind.KEY ->
                sendKeyFailedText
            else -> sendFailedText
        }
        scope.launch { snackbar.showSnackbar(text) }
    }

    // ---- composer state (§74.8: same machinery as ChatScreen) ----
    var input by remember { mutableStateOf(TextFieldValue("")) }
    var attachOpen by remember { mutableStateOf(false) }
    var emojiOpen by remember { mutableStateOf(false) }
    var originalImage by remember { mutableStateOf(false) }
    var quoteTarget by remember {
        mutableStateOf<com.tuxunchat.android.data.QuoteData?>(null)
    }

    // ---- draft (§96.3): same restore / debounce-save / clear-on-send as ChatScreen ----
    val draftKey = remember(roomId) {
        com.tuxunchat.android.data.DraftLogic.tempKey(roomId)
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

    // ---- spoiler typing (§59.18 machinery, same as ChatScreen) ----
    var spoilerOn by remember { mutableStateOf(false) }
    var spoilerSegs by remember { mutableStateOf<List<IntRange>>(emptyList()) }
    var spoilerFrom by remember { mutableStateOf<Int?>(null) }

    fun toggleSpoiler() {
        app.haptics.perform(HapticLevel.L1)
        if (spoilerOn) {
            val from = spoilerFrom
            if (from != null && input.text.length > from) {
                spoilerSegs = spoilerSegs + listOf(from until input.text.length)
            }
            spoilerFrom = null
            spoilerOn = false
        } else {
            spoilerFrom = input.text.length
            spoilerOn = true
        }
    }

    /** Final spoiler ranges for the current input, clamped to its length. */
    fun currentSpoilerRanges(): List<IntRange> {
        val len = input.text.length
        val open = if (spoilerOn) {
            spoilerFrom?.let { from ->
                if (len > from) listOf(from until len) else emptyList()
            } ?: emptyList()
        } else {
            emptyList()
        }
        return (spoilerSegs + open)
            .map { it.first.coerceAtLeast(0)..it.last.coerceAtMost(len - 1) }
            .filter { it.first <= it.last && len > 0 }
    }

    /** The input value with spoiler segments shown in the accent style (§59.18). */
    @Composable
    fun styledInput(): TextFieldValue {
        val ranges = currentSpoilerRanges()
        if (ranges.isEmpty()) return input
        val styled = androidx.compose.ui.text.buildAnnotatedString {
            append(input.text)
            for (range in ranges) {
                addStyle(
                    androidx.compose.ui.text.SpanStyle(
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                    ),
                    range.first, (range.last + 1).coerceAtMost(input.text.length)
                )
            }
        }
        return input.copy(annotatedString = styled)
    }

    // ---- room burn choice (§74.8) ----
    // Held by the room screen and stamped onto every send as
    // the burn override; 0 = off. The room's own 30-day expiry
    // is the outer bound and is unaffected.
    var roomBurnSecs by remember(roomId) { mutableStateOf(0) }
    var burnSheetOpen by remember { mutableStateOf(false) }

    // ---- media gates (§59.19, same as ChatScreen) ----
    var pendingBigSend by remember { mutableStateOf<(() -> Unit)?>(null) }
    var pendingBigSize by remember { mutableStateOf(0) }

    /** Quota block first, then the >10 MB warning (§59.19). True = proceed now. */
    fun mediaGate(sizeBytes: Int, proceed: () -> Unit): Boolean {
        if (!app.mediaPolicy.mediaSendAllowed()) {
            app.haptics.perform(HapticLevel.L4)
            scope.launch { snackbar.showSnackbar(mediaBlockedText) }
            return false
        }
        if (sizeBytes > com.tuxunchat.android.data.MediaPolicyRepository.BIG_FILE_BYTES) {
            pendingBigSize = sizeBytes
            pendingBigSend = proceed
            return false
        }
        return true
    }

    // ---- sends (declared before every launcher that uses them) ----

    fun sendText() {
        val text = input.text.trim()
        if (com.tuxunchat.android.util.TextLimits.isEffectivelyBlank(text)) return
        if (com.tuxunchat.android.util.TextLimits.overLimit(
                text, com.tuxunchat.android.util.TextLimits.MESSAGE_MAX
            )
        ) {
            app.haptics.perform(HapticLevel.L4)
            scope.launch { snackbar.showSnackbar(tooLongText) }
            return
        }
        val pid = peerId ?: return
        val spoilerRanges = com.tuxunchat.android.util.SpoilerRanges
            .shiftForTrimmedText(input.text, currentSpoilerRanges())
        input = TextFieldValue("")
        // §96.3: sent — the draft is done.
        app.drafts.setDraft(draftKey, "")
        spoilerSegs = emptyList()
        spoilerFrom = null
        spoilerOn = false
        attachOpen = false
        emojiOpen = false
        // A quote whose target was recalled after being picked
        // is dropped, not re-published (same rule as §55.3 F3).
        val quote = com.tuxunchat.android.data.TextEnvelope.liveQuote(
            quoteTarget,
            quoteTarget?.let { q ->
                messages.any { it.id == q.messageId && it.isRecalled }
            } ?: false
        )
        quoteTarget = null
        app.haptics.perform(HapticLevel.L2)
        scope.launch {
            if (!app.chat.sendText(
                    pid, text,
                    quote = quote,
                    spoilerRanges = spoilerRanges,
                    tempId = roomId,
                    burnOverride = roomBurnSecs.takeIf { it > 0 }
                )
            ) {
                reportSendFailure()
            }
        }
    }

    fun sendImageBytesDirect(bytes: ByteArray) {
        val pid = peerId ?: return
        app.haptics.perform(HapticLevel.L2)
        scope.launch {
            if (!app.chat.sendImage(
                    pid, bytes,
                    roomTempId = roomId,
                    burnOverride = roomBurnSecs.takeIf { it > 0 }
                )
            ) {
                reportSendFailure()
            }
        }
    }

    fun sendImageBytes(bytes: ByteArray) {
        if (!mediaGate(bytes.size) { sendImageBytesDirect(bytes) }) return
        sendImageBytesDirect(bytes)
    }

    fun sendVoiceBytesDirect(bytes: ByteArray, durationSec: Int) {
        val pid = peerId ?: return
        app.haptics.perform(HapticLevel.L2)
        scope.launch {
            if (!app.chat.sendVoice(
                    pid, bytes, durationSec,
                    roomTempId = roomId,
                    burnOverride = roomBurnSecs.takeIf { it > 0 }
                )
            ) {
                reportSendFailure()
            }
        }
    }

    fun sendVoiceBytes(bytes: ByteArray, durationSec: Int) {
        // §127.2: voice is server media too — the quota block
        // gates it like images (a 60s clip is ~480 KB, never
        // >10 MB, so in practice only the BLOCKED door is added).
        if (peerId == null) return
        if (!mediaGate(bytes.size) { sendVoiceBytesDirect(bytes, durationSec) }) return
        sendVoiceBytesDirect(bytes, durationSec)
    }

    fun sendStickerBytesDirect(bytes: ByteArray) {
        val pid = peerId ?: return
        app.haptics.perform(HapticLevel.L2)
        scope.launch {
            if (!app.chat.sendSticker(
                    pid, bytes,
                    roomTempId = roomId,
                    burnOverride = roomBurnSecs.takeIf { it > 0 }
                )
            ) {
                reportSendFailure()
            }
        }
    }

    fun sendStickerBytes(bytes: ByteArray) {
        // §127.2: stickers are server media too — the quota block
        // gates them like images (never >10 MB, so in practice
        // only the BLOCKED door is added here).
        if (peerId == null) return
        if (!mediaGate(bytes.size) { sendStickerBytesDirect(bytes) }) return
        sendStickerBytesDirect(bytes)
    }

    fun sendVideoBytesDirect(bytes: ByteArray, thumbBytes: ByteArray, durationSec: Int) {
        val pid = peerId ?: return
        app.haptics.perform(HapticLevel.L2)
        scope.launch {
            if (!app.chat.sendVideo(
                    pid, bytes, thumbBytes, durationSec,
                    roomTempId = roomId,
                    burnOverride = roomBurnSecs.takeIf { it > 0 }
                )
            ) {
                reportSendFailure()
            }
        }
    }

    fun sendVideoBytes(bytes: ByteArray, thumbBytes: ByteArray, durationSec: Int) {
        if (!mediaGate(bytes.size) {
                sendVideoBytesDirect(bytes, thumbBytes, durationSec)
            }
        ) {
            return
        }
        sendVideoBytesDirect(bytes, thumbBytes, durationSec)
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
                    // §163 F3: an unreadable video is unreadable,
                    // not a failed send — the 1:1 and group pages
                    // already say so with this exact string.
                    snackbar.showSnackbar(
                        com.tuxunchat.android.util.Str.get(R.string.chat_video_unreadable)
                    )
                }
            }
            deleteAfter?.let { runCatching { it.delete() } }
        }
    }

    // ---- launchers ----

    val pickMedia = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        attachOpen = false
        if (uri != null) {
            scope.launch {
                if (originalImage) {
                    val raw = kotlinx.coroutines.withContext(
                        kotlinx.coroutines.Dispatchers.IO
                    ) {
                        runCatching {
                            context.contentResolver.openInputStream(uri)
                                ?.use { it.readBytes() }
                        }.getOrNull()
                    }
                    val bytes = when {
                        raw == null -> null
                        com.tuxunchat.android.util.ExifStrip.supported(raw) ->
                            com.tuxunchat.android.util.ExifStrip.strip(raw)
                        else -> ImageShrink.shrinkToJpeg(raw)
                    }
                    if (bytes != null) {
                        sendImageBytes(bytes)
                    } else {
                        reportSendFailure()
                    }
                } else {
                    val bytes = ImageShrink.readAndShrink(context, uri)
                    if (bytes != null) {
                        sendImageBytes(bytes)
                    } else {
                        reportSendFailure()
                    }
                }
            }
        }
    }

    val pickSticker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val bytes = com.tuxunchat.android.util.StickerIntake
                    .readAndPrepare(context, uri)
                if (bytes != null && app.stickers.add(bytes) != null) {
                    app.haptics.perform(HapticLevel.L2)
                    snackbar.showSnackbar(stickerAddedText)
                } else {
                    app.haptics.perform(HapticLevel.L4)
                    snackbar.showSnackbar(stickerFailedText)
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
        if (!ok) {
            file?.let { runCatching { it.delete() } }
        }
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
        if (!ok) {
            file?.let { runCatching { it.delete() } }
        }
        if (ok && uri != null && file != null && file.exists()) {
            handleVideoUri(uri, deleteAfter = file)
        }
    }

    // ---- camera permission gate (§22.3, same as ChatScreen) ----
    var pendingCapture by remember { mutableStateOf<(() -> Unit)?>(null) }
    val cameraPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val action = pendingCapture
        pendingCapture = null
        if (granted) {
            action?.invoke()
        } else {
            scope.launch { snackbar.showSnackbar(cameraDeniedText) }
        }
    }

    fun withCameraPermission(action: () -> Unit) {
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(
            context, android.Manifest.permission.CAMERA
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (granted) {
            action()
        } else {
            pendingCapture = action
            com.tuxunchat.android.util.SafeLaunch.launch(
                cameraPermission, android.Manifest.permission.CAMERA
            ) { pendingCapture = null }
        }
    }

    fun launchCamera() {
        withCameraPermission {
            val uri = runCatching {
                val dir = File(context.cacheDir, "images").apply { mkdirs() }
                val file = File(dir, "capture-${System.currentTimeMillis()}.jpg")
                captureFile = file
                FileProvider.getUriForFile(
                    context, "${context.packageName}.fileprovider", file
                )
            }.getOrNull()
            if (uri == null) {
                scope.launch { snackbar.showSnackbar(openFailedText) }
            } else {
                com.tuxunchat.android.util.SafeLaunch.launch(takePicture, uri) {
                    scope.launch { snackbar.showSnackbar(openFailedText) }
                }
            }
        }
    }

    fun launchRecordVideo() {
        withCameraPermission {
            val uri = runCatching {
                val dir = File(context.cacheDir, "videos").apply { mkdirs() }
                val file = File(dir, "record-${System.currentTimeMillis()}.mp4")
                recordFile = file
                val created = FileProvider.getUriForFile(
                    context, "${context.packageName}.fileprovider", file
                )
                recordUri = created
                created
            }.getOrNull()
            if (uri == null) {
                scope.launch { snackbar.showSnackbar(openFailedText) }
            } else {
                com.tuxunchat.android.util.SafeLaunch.launch(recordVideo, uri) {
                    scope.launch { snackbar.showSnackbar(openFailedText) }
                }
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            peerDisplay?.shownName
                                ?: stringResource(R.string.temp_title),
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Filled.Lock,
                                contentDescription = null,
                                modifier = Modifier.size(12.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                stringResource(R.string.temp_title),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.common_back)
                        )
                    }
                }
            )
        },
        bottomBar = {
            if (room != null && peerId != null) {
                Column {
                    // The sender-side save permission (§59.17).
                    Surface(tonalElevation = 2.dp) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 2.dp)
                        ) {
                            Text(
                                stringResource(R.string.temp_allow_save),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                            Switch(
                                checked = room.myAllowSave(myProfile.id),
                                onCheckedChange = { on ->
                                    app.haptics.perform(HapticLevel.L2)
                                    scope.launch {
                                        // §74.1 F2: the Boolean used
                                        // to be discarded — a failed
                                        // flip looked done. The
                                        // switch state itself is
                                        // room-driven (the repo only
                                        // applies on success), so
                                        // what was missing is the
                                        // word: toast it.
                                        val ok = app.tempConvs
                                            .setMyAllowSave(room, on)
                                        if (!ok) {
                                            android.widget.Toast.makeText(
                                                context,
                                                allowSaveFailedText,
                                                android.widget.Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                }
                            )
                        }
                    }
                    ChatInputBar(
                        input = styledInput(),
                        onInputChange = { input = it },
                        blockedReason = if (Backend.isReady) {
                            null
                        } else {
                            stringResource(R.string.chat_server_not_ready)
                        },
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
                            com.tuxunchat.android.util.SafeLaunch.launch(
                                pickMedia,
                                PickVisualMediaRequest(
                                    ActivityResultContracts.PickVisualMedia.ImageOnly
                                )
                            ) { scope.launch { snackbar.showSnackbar(openFailedText) } }
                        },
                        onTakePhoto = { launchCamera() },
                        onPickVideo = {
                            com.tuxunchat.android.util.SafeLaunch.launch(
                                pickVideo,
                                PickVisualMediaRequest(
                                    ActivityResultContracts.PickVisualMedia.VideoOnly
                                )
                            ) { scope.launch { snackbar.showSnackbar(openFailedText) } }
                        },
                        onRecordVideo = { launchRecordVideo() },
                        onSendSticker = { bytes -> sendStickerBytes(bytes) },
                        onAddStickerFromAlbum = {
                            com.tuxunchat.android.util.SafeLaunch.launch(
                                pickSticker,
                                PickVisualMediaRequest(
                                    ActivityResultContracts.PickVisualMedia.ImageOnly
                                )
                            ) { scope.launch { snackbar.showSnackbar(openFailedText) } }
                        },
                        app = app,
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
                        onSendVoice = { bytes, durationSec ->
                            sendVoiceBytes(bytes, durationSec)
                        },
                        onTooShortVoice = {
                            scope.launch { snackbar.showSnackbar(tooShortText) }
                        },
                        haptics = app.haptics,
                        quoteSender = quoteTarget?.senderName,
                        quoteSummary = quoteTarget?.summary,
                        onClearQuote = {
                            quoteTarget = null
                            app.haptics.perform(HapticLevel.L1)
                        },
                        burnSeconds = roomBurnSecs,
                        onPickBurn = { burnSheetOpen = true },
                        spoilerOn = spoilerOn,
                        onToggleSpoiler = { toggleSpoiler() },
                        roomRestricted = true,
                        originalImage = originalImage,
                        onToggleOriginal = { originalImage = it }
                    )
                }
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
                !roomLoaded -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) { CircularProgressIndicator() }
                room == null -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        stringResource(R.string.temp_expired),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                else -> {
                    val timeLabels =
                        com.tuxunchat.android.ui.common.rememberTimeLabels()
                    val timeline = remember(messages, timeLabels) {
                        ChatLogic.buildTimeline(
                            messages, ZoneId.systemDefault(),
                            System.currentTimeMillis(),
                            timeLabels
                        )
                    }
                    LazyColumn(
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
                                        color = MaterialTheme.colorScheme
                                            .surfaceContainerHighest
                                    ) {
                                        Text(
                                            item.label,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme
                                                .onSurfaceVariant,
                                            modifier = Modifier.padding(
                                                horizontal = 10.dp, vertical = 4.dp
                                            )
                                        )
                                    }
                                }
                                is ChatLogic.TimelineItem.Entry -> MessageBubble(
                                    app = app,
                                    message = item.message,
                                    mine = item.message.isMine(myProfile.id),
                                    ownBubblePaint = ownBubblePaint,
                                    peer = peerDisplay,
                                    peerKey = peerKey,
                                    fresh = false,
                                    myName = myProfile.shownName,
                                    myId = myProfile.id,
                                    self = myProfile,
                                    // §74.8: a real retry, like the
                                    // ordinary chat (was a no-op).
                                    onRetry = {
                                        scope.launch {
                                            if (!app.chat.retrySend(item.message)) {
                                                reportSendFailure()
                                            }
                                        }
                                    },
                                    onDelete = {
                                        scope.launch {
                                            app.chatStore.deleteLocal(item.message.id)
                                        }
                                    },
                                    onOpenImage = onOpenImage,
                                    onOpenVideo = onOpenVideo,
                                    // §74.8: quoting inside the
                                    // room (§74.8 gate in
                                    // MessageBubble); every other
                                    // menu action stays off there.
                                    onQuote = { quote ->
                                        quoteTarget = quote
                                        app.haptics.perform(HapticLevel.L1)
                                    },
                                    tempRoom = true,
                                    imageSaveAllowed = if (
                                        item.message.isMine(myProfile.id)
                                    ) {
                                        true
                                    } else {
                                        room.peerAllowsSave(myProfile.id)
                                    }
                                )
                            }
                        }
                        // The rules card rides at the timeline's
                        // start (the oldest end in reverse layout =
                        // last item) — the room's first notice.
                        item(key = "temp-rules") {
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp)
                            ) {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            Icons.Filled.Lock,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            stringResource(R.string.temp_title),
                                            style = MaterialTheme.typography.titleSmall
                                        )
                                    }
                                    Text(
                                        stringResource(
                                            R.string.temp_rules,
                                            room.expiresAt?.take(10).orEmpty()
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme
                                            .onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (burnSheetOpen) {
        // §74.8: the room's burn presets — the same ladder as
        // the ordinary chat (§59.16), applied locally to the
        // sends that follow; the explain line says exactly that.
        val presets = listOf(0, 5, 10, 30, 60, 3600, 86400, 604800, 2592000)
        AlertDialog(
            onDismissRequest = { burnSheetOpen = false },
            title = { Text(stringResource(R.string.burn_title)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState())
                ) {
                    Text(
                        stringResource(R.string.temp_burn_explain),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                    for (seconds in presets) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    roomBurnSecs = seconds
                                    burnSheetOpen = false
                                    app.haptics.perform(HapticLevel.L1)
                                }
                                .padding(vertical = 10.dp)
                        ) {
                            Text(
                                if (seconds == 0) {
                                    stringResource(R.string.burn_off)
                                } else {
                                    burnDurationLabel(seconds)
                                },
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.weight(1f)
                            )
                            if (roomBurnSecs == seconds) {
                                Icon(
                                    Icons.Filled.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { burnSheetOpen = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }

    if (pendingBigSend != null) {
        // §59.19②: the >10 MB warning, same as the ordinary chat.
        val sizeLabel = com.tuxunchat.android.util.ByteSize
            .label(pendingBigSize.toLong())
        AlertDialog(
            onDismissRequest = { pendingBigSend = null },
            title = { Text(stringResource(R.string.media_big_title)) },
            text = {
                Text(stringResource(R.string.media_big_body, sizeLabel))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val action = pendingBigSend
                        pendingBigSend = null
                        action?.invoke()
                    }
                ) {
                    Text(stringResource(R.string.media_big_send))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingBigSend = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
}
