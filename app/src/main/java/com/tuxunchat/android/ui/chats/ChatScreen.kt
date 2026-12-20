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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowUp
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
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.ui.res.stringResource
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
    onOpenChatInfo: () -> Unit,
    onOpenCardProfile: (String) -> Unit,
    onStartCall: (peerId: String, video: Boolean) -> Unit,
    onOpenImage: () -> Unit,
    onOpenVideo: () -> Unit,
    onOpenForward: () -> Unit,
    onBack: () -> Unit,
    // §112.1: tapping a merged-forward card opens its record detail.
    onOpenMergedRecord: () -> Unit = {},
    // §59.17: opens the screenshot-blocked temp room by id.
    onOpenTempRoom: (String) -> Unit = {},
    // §76.6: the map picker (send) and map viewer (tap a bubble).
    onOpenLocationPicker: () -> Unit = {},
    onOpenLocationView: () -> Unit = {},
    // §79: the share card's Agree opens the risk-confirmation page.
    onOpenShareRisk: (peerId: String, requestId: String) -> Unit = { _, _ -> },
    // §85.2/§85.3: the transfer page entry (attach tile) and the
    // wallet entry (tap a transfer card).
    onStartTransfer: () -> Unit = {},
    onOpenWallet: () -> Unit = {},
    // §86.2/§86.3: the packet page and gift page entries (attach
    // tiles) and the packet detail page (claim sheet link).
    onStartPacket: () -> Unit = {},
    onStartGift: () -> Unit = {},
    onOpenPacketDetail: (String) -> Unit = {}
) {
    // Self-chat (§17.6): the peer is myself — the conversation runs
    // through the same encrypted pipeline with my own key.
    val isSelfChat = peerId == myProfile.id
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
    val convStates by app.chatStore.convStates.collectAsState()
    // §29.2: pending jump from the chat-history pages, if it is
    // aimed at this conversation.
    val jumpTarget by com.tuxunchat.android.data.ChatJumpBus.pending.collectAsState()
    val messages = remember(allMessages, peerId, convStates) {
        // §59.17: temp-room messages never leak into the ordinary
        // conversation — they render only inside the temp screen.
        val stored = allMessages.filter {
            it.peerId(myProfile.id) == peerId && it.tempId == null
        }
            .sortedWith(compareBy<LocalMessage> { it.createdMs }.thenBy { it.id })
        // §28.8: the local friend-establishment notice rides the
        // timeline as a synthetic row at its establishment moment —
        // unless the conversation was deleted after it (the hide
        // stamp wins) or this is the self-chat.
        val state = convStates[peerId]
        var rows = stored
        if (state != null && peerId != myProfile.id &&
            state.friendNoticeMs > state.hiddenUntilMs
        ) {
            rows = rows + ChatLogic.friendNoticeMessage(
                peerId, myProfile.id, state.friendNoticeMs
            )
        }
        // §59.14: the two-way-delete notice, same synthetic-row
        // pattern — one line at the wipe moment, nothing before it.
        if (state != null && peerId != myProfile.id &&
            state.wipeNoticeMs > state.hiddenUntilMs && state.wipeNoticeMs > 0
        ) {
            rows = rows + ChatLogic.wipeNoticeMessage(
                peerId, myProfile.id, state.wipeNoticeMs, state.wipeNoticeByMe
            )
        }
        // §74.13: the peer-key-rotation line, same pattern — one
        // line at the moment this device observed the change.
        if (state != null && peerId != myProfile.id &&
            state.keyRotationMs > state.hiddenUntilMs && state.keyRotationMs > 0
        ) {
            rows = rows + ChatLogic.keyRotationMessage(
                peerId, myProfile.id, state.keyRotationMs
            )
        }
        // §75.6: the key-gate authorization cards — one synthetic
        // row per stamped card moment (first sighting, then one
        // per five further held messages).
        if (state != null && peerId != myProfile.id) {
            for (cardMs in state.keyGateCardMs) {
                if (cardMs > state.hiddenUntilMs && cardMs > 0) {
                    rows = rows + ChatLogic.keyGateMessage(
                        peerId, myProfile.id, cardMs
                    )
                }
            }
        }
        rows.sortedWith(compareBy<LocalMessage> { it.createdMs }.thenBy { it.id })
    }

    LaunchedEffect(peerId) {
        if (isSelfChat) {
            peer = myProfile
            relation = RelationState.FRIEND
            peerKey = myProfile.publicKey.takeIf { it.isNotBlank() }?.let {
                runCatching { java.util.Base64.getDecoder().decode(it) }.getOrNull()
            }
            headerLoaded = true
            app.chat.openConversation(peerId)
            return@LaunchedEffect
        }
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
    // §120: a background profile refresh for this peer re-reads
    // the header (a pure cache hit now, zero network), so a
    // changed name or avatar appears without leaving the chat.
    LaunchedEffect(Unit) {
        app.profileCache.updates.collect { ids ->
            if (peerId in ids && !isSelfChat) {
                val outcome = app.friends.profileById(peerId)
                if (outcome is RepoOutcome.Ok) peer = outcome.value
            }
        }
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
    // §46 F2: the probe set is the peer's NEWEST text rows only
    // (KeyProbeLogic) — old rows still open with the old key, so
    // scanning from the oldest could never detect a mid-history
    // rotation, and a failing scan used to decrypt the whole
    // conversation on the main thread.
    // §74.13: the refresh used to be a one-shot Boolean — a
    // SECOND rotation while this screen lived was never probed
    // again. The gate is now the probe set's newest row id: a
    // new incoming row that also fails re-arms the probe, so
    // "undecryptable" is never declared before a fresh server
    // key has had its chance.
    var lastProbedTopId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(messages, peerKey) {
        val key = peerKey ?: return@LaunchedEffect
        val probe = com.tuxunchat.android.data.KeyProbeLogic.probeSlice(messages, peerId)
        if (probe.isEmpty()) return@LaunchedEffect
        val topId = probe.last().id
        if (topId == lastProbedTopId) return@LaunchedEffect
        val anyOpens = probe.any { app.chat.decryptText(it, key) != null }
        if (!anyOpens) {
            lastProbedTopId = topId
            app.chat.peerPublicKey(peerId, forceRefresh = true)?.let { peerKey = it }
        }
    }
    // §75.6: while the key gate is open, count the peer's frozen
    // rows (newest window only — classification costs a trial
    // open per row) and feed the count into the card cadence:
    // every five further held messages stamp one more card.
    LaunchedEffect(messages, peerKey) {
        val key = peerKey ?: return@LaunchedEffect
        if (isSelfChat || !app.chat.gatePending(peerId)) return@LaunchedEffect
        val held = kotlinx.coroutines.withContext(
            kotlinx.coroutines.Dispatchers.Default
        ) {
            app.chat.countFrozen(peerId, messages.takeLast(120), key)
        }
        app.chat.noteGateHeld(peerId, held)
    }

    // §75.6: the gate card's authorize action — adopt the new
    // key, unfreeze, and re-share this conversation's history;
    // the report is read back to the user exactly as it came out.
    fun authorizeKeyGate() {
        scope.launch {
            val report = app.chat.authorizePeerKey(peerId)
            app.chat.peerPublicKey(peerId, forceRefresh = true)?.let { peerKey = it }
            val message = when {
                report.rpcMissing -> com.tuxunchat.android.util.Str.get(
                    com.tuxunchat.android.R.string.gate_done_rpc_missing
                )
                report.failed > 0 -> com.tuxunchat.android.util.Str.get(
                    com.tuxunchat.android.R.string.gate_done_partial, report.failed
                )
                else -> com.tuxunchat.android.util.Str.get(
                    com.tuxunchat.android.R.string.gate_done, report.updated
                )
            }
            snackbar.showSnackbar(message)
        }
    }

    // §75.8: when rows in this conversation fail because MY key
    // is missing (the determinable MY_KEY_CHANGED cause), offer
    // the code restore once — at most once per conversation per
    // 24 hours, stamped when shown.
    var showRecoveryPrompt by remember { mutableStateOf(false) }
    var showRecoveryRestore by remember { mutableStateOf(false) }
    var recoveryPromptChecked by remember { mutableStateOf(false) }
    var recoveryScanning by remember { mutableStateOf(false) }
    LaunchedEffect(messages, peerKey) {
        if (recoveryPromptChecked || isSelfChat) return@LaunchedEffect
        val key = peerKey ?: return@LaunchedEffect
        val state = convStates[peerId] ?: return@LaunchedEffect
        val now = System.currentTimeMillis()
        if (now - state.recoveryPromptMs <= 24L * 60 * 60 * 1000) {
            recoveryPromptChecked = true
            return@LaunchedEffect
        }
        val bornMs = app.chat.myKeyBornMs()
        val hasMine = kotlinx.coroutines.withContext(
            kotlinx.coroutines.Dispatchers.Default
        ) {
            messages.any { row ->
                row.ciphertext.isNotBlank() && !row.isRecalled &&
                    app.chat.decryptText(row, key) == null &&
                    com.tuxunchat.android.data.UndecryptableLogic.cause(
                        mine = row.isMine(myProfile.id),
                        messageCreatedMs = row.createdMs,
                        myKeyBornMs = bornMs
                    ) == com.tuxunchat.android.data.UndecryptableLogic
                        .Cause.MY_KEY_CHANGED
            }
        }
        recoveryPromptChecked = true
        if (hasMine) {
            app.chatStore.updateConvState(peerId) {
                it.copy(recoveryPromptMs = now)
            }
            showRecoveryPrompt = true
        }
    }

    // Anything arriving while this page is open counts as read.
    // §99.1: a marked-unread flag counts too — with no genuinely
    // unread rows the first condition is false, and the badge
    // would otherwise stay up after the chat was opened and read.
    LaunchedEffect(messages, convStates[peerId]?.markedUnread) {
        // §174.4: background page must not stamp read receipts;
        // MainActivity ON_START stamps on foreground return.
        if (!app.chat.foregroundNow()) return@LaunchedEffect
        if (messages.any {
                it.senderId == peerId && ChatLogic.isUnreadIncoming(it, myProfile.id)
            } || convStates[peerId]?.markedUnread == true
        ) {
            app.chat.markRead(peerId)
        }
    }

    // ---- sending ----
    var input by remember { mutableStateOf(TextFieldValue("")) }
    var attachOpen by remember { mutableStateOf(false) }
    var emojiOpen by remember { mutableStateOf(false) }

    // ---- §113 message editing: the row being edited (null = not
    // editing), the input's content from before edit mode (so
    // cancelling restores the draft exactly), and the bar label
    // (the target's display text at entry time).
    var editingTarget by remember { mutableStateOf<LocalMessage?>(null) }
    var editDraftBefore by remember { mutableStateOf("") }
    var editingLabel by remember { mutableStateOf<String?>(null) }

    // ---- §59.18 spoiler typing: closed segments + the open one ----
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
                        color = androidx.compose.material3.MaterialTheme.colorScheme.primary,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                    ),
                    range.first, (range.last + 1).coerceAtMost(input.text.length)
                )
            }
        }
        return input.copy(annotatedString = styled)
    }

    // ---- §59.16 burn timer ----
    var burnKnown by remember { mutableStateOf(false) }
    var burnSecs by remember { mutableStateOf(0) }
    var burnSheetOpen by remember { mutableStateOf(false) }
    // §160 F1: burn-set rows this screen has already seen —
    // null until the first decrypt pass seeds it, so the rows
    // already on screen at entry (history) never trigger a
    // re-read; only a row arriving after entry does.
    var seenBurnSetIds by remember(peerId) { mutableStateOf<Set<String>?>(null) }
    LaunchedEffect(peerId) {
        app.chat.refreshConvBurn(peerId)
        burnSecs = app.chat.cachedConvBurn(peerId)
        burnKnown = app.chat.burnCapable
        app.tempConvs.refresh()
    }

    // ---- §59.10 reminders ----
    var remindTarget by remember { mutableStateOf<LocalMessage?>(null) }

    // ---- §59.19 media gates ----
    var pendingBigSend by remember { mutableStateOf<(() -> Unit)?>(null) }
    var pendingBigSize by remember { mutableStateOf(0) }
    val mediaBlockedText =
        androidx.compose.ui.res.stringResource(
            com.tuxunchat.android.R.string.media_blocked_notice
        )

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

    // ---- §59.3 original image ----
    var originalImage by remember { mutableStateOf(false) }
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

    val favMultiAllText =
        androidx.compose.ui.res.stringResource(
            com.tuxunchat.android.R.string.chat_fav_multi_all
        )
    val favMultiNoneText =
        androidx.compose.ui.res.stringResource(
            com.tuxunchat.android.R.string.chat_fav_multi_none
        )
    val favMultiPartialText =
        androidx.compose.ui.res.stringResource(
            com.tuxunchat.android.R.string.chat_fav_multi_partial
        )
    val stickerAddedText =
        androidx.compose.ui.res.stringResource(
            com.tuxunchat.android.R.string.chat_sticker_added
        )
    val stickerFailedText =
        androidx.compose.ui.res.stringResource(
            com.tuxunchat.android.R.string.chat_sticker_failed
        )
    val locationFailedText =
        androidx.compose.ui.res.stringResource(
            com.tuxunchat.android.R.string.chat_location_failed
        )
    val cameraDeniedText =
        androidx.compose.ui.res.stringResource(
            com.tuxunchat.android.R.string.chat_camera_denied
        )
    val openFailedText =
        androidx.compose.ui.res.stringResource(
            com.tuxunchat.android.R.string.ext_open_failed
        )

    val tooLongSnackText = androidx.compose.ui.res.stringResource(
        com.tuxunchat.android.R.string.input_too_long,
        com.tuxunchat.android.util.TextLimits.MESSAGE_MAX
    )
    // §74.1 F1: the 1:1 burn sheet reports its own failure.
    val burnSetFailedText = androidx.compose.ui.res.stringResource(
        com.tuxunchat.android.R.string.burn_set_failed
    )
    val sendFailedSnackText = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_send_failed_snack)
    val sendRejectedSnackText = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_send_failed_server)
    val sendKeyFailedSnackText = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_send_failed_key)
    val favAddedSnackText = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_fav_added)
    val favDuplicateSnackText = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_fav_duplicate)
    val favFailedSnackText = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_fav_failed)
    val videoUnreadableSnackText = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_video_unreadable)
    val deletedLocalSnackText = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_deleted_local)
    val tooShortSnackText = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_too_short)
    val operationFailedSnackText = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.common_operation_failed)
    val quoteMissingSnackText = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_quote_missing)
    // §85.3: every selected row was a transfer card — nothing
    // forwardable, so the forward is refused out loud, here.
    val transferForwardSkippedAllText = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.tcpay_forward_skipped_all)
    val packetForwardSkippedAllText = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.tcpay_packet_forward_skipped_all)
    // §146 F1: the all-blocked branch names the kind — a merged
    // record is neither a packet nor a transfer, and a mixed
    // selection names no kind at all.
    val mergeRecordSingleForwardBlockedText = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.merge_record_single_forward_blocked)
    val forwardSkippedAllGenericText = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.forward_skipped_all_generic)
    val mergeForwardAllBlockedText = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.merge_forward_all_blocked)
    // §113: the edit expired while the user was typing it.
    val editExpiredSnackText = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_edit_expired)

    fun reportSendFailure() {
        app.haptics.perform(HapticLevel.L4)
        // §19.2: the wording follows WHY the send failed — a server
        // rejection must not be reported as a network problem.
        val text = when (app.chat.lastSendFailure) {
            com.tuxunchat.android.data.SendFailureKind.SERVER_REJECTED ->
                sendRejectedSnackText
            com.tuxunchat.android.data.SendFailureKind.KEY ->
                sendKeyFailedSnackText
            else -> sendFailedSnackText
        }
        scope.launch { snackbar.showSnackbar(text) }
    }

    // ---- §113 message editing ----
    // The folded edit map (target id -> replacement text) and the
    // edit rows' own ids. Declared HERE, before sendText /
    // forwardSourceOf / favoriteOne — Kotlin local functions must
    // be declared before anything that references them, and a
    // delegated `var ... by remember` cannot be forward-referenced
    // from an earlier local fun (CI round 1: "Unresolved reference
    // 'editMap'" at the forward/favorite sites). The LaunchedEffect
    // that fills the map stays below with the systemTextIds pass.
    var editMap by remember {
        mutableStateOf<Map<String, com.tuxunchat.android.data.MessageEditLogic.EditedBody>>(emptyMap())
    }
    var editRowIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    /**
     * Enters edit mode for [message]: the input is filled with the
     * message's current display text (the folded edit, when one
     * exists), the quote is dropped (edit and quote are mutually
     * exclusive), and the panels close. The pre-edit draft is kept
     * so cancelling restores it exactly.
     */
    fun startEdit(message: LocalMessage) {
        val current = editMap[message.id]?.body
            ?: peerKey?.let { app.chat.decryptEnvelope(message, it)?.body }
            ?: return
        editDraftBefore = input.text
        editingTarget = message
        editingLabel = current
        quoteTarget = null
        attachOpen = false
        emojiOpen = false
        input = TextFieldValue(current, TextRange(current.length))
    }

    /** Leaves edit mode and restores the draft from before it. */
    fun cancelEdit() {
        input = TextFieldValue(editDraftBefore)
        editingTarget = null
        editingLabel = null
    }

    /**
     * §116: fills the input with a recalled message's snapshot so
     * it can be edited and resent. This is NOT edit mode — no
     * editingTarget, no "editing" bar, the send key sends a brand
     * new message through the normal path. If an edit is in
     * progress it is cancelled first (its pre-edit draft comes
     * back, then the snapshot replaces the input) so the two
     * states never stack. A snapshot that is gone (or was never
     * captured, for example a recall from before this version)
     * does nothing. Declared here, next to startEdit — Kotlin
     * local functions must be declared before anything that
     * references them.
     */
    fun reeditMessage(message: LocalMessage) {
        val text = app.recalledTexts.texts.value[message.id]
            ?.takeIf { it.isNotBlank() } ?: return
        if (editingTarget != null) cancelEdit()
        attachOpen = false
        emojiOpen = false
        input = TextFieldValue(text, TextRange(text.length))
        app.haptics.perform(HapticLevel.L1)
    }

    /**
     * Sends the edited text for [target]. Blank edits do nothing;
     * over-limit edits refuse with the same snackbar as a new
     * message and stay in edit mode. The 5-minute window is
     * re-checked at send time — typing past it expires the edit,
     * restores the draft and says so. No failure dialog: a failed
     * edit row is excluded by the fold, so the original text
     * comes back honestly.
     */
    fun confirmEdit(target: LocalMessage) {
        val text = input.text.trim()
        if (com.tuxunchat.android.util.TextLimits.isEffectivelyBlank(text)) return
        if (com.tuxunchat.android.util.TextLimits.overLimit(
                text, com.tuxunchat.android.util.TextLimits.MESSAGE_MAX
            )
        ) {
            app.haptics.perform(HapticLevel.L4)
            scope.launch { snackbar.showSnackbar(tooLongSnackText) }
            return
        }
        val stillEditable = com.tuxunchat.android.data.MessageEditLogic.canEdit(
            true,
            target.msgType == com.tuxunchat.android.data.MessageRow.TYPE_TEXT,
            peerKey?.let { app.chat.decryptEnvelope(target, it) },
            target.createdMs,
            target.recalledAt,
            target.burnSeconds,
            false,
            target.pending,
            target.failed,
            System.currentTimeMillis()
        )
        if (!stillEditable) {
            input = TextFieldValue(editDraftBefore)
            editingTarget = null
            editingLabel = null
            app.haptics.perform(HapticLevel.L4)
            scope.launch { snackbar.showSnackbar(editExpiredSnackText) }
            return
        }
        input = TextFieldValue("")
        app.drafts.setDraft(draftKey, "")
        attachOpen = false
        emojiOpen = false
        editingTarget = null
        editingLabel = null
        app.haptics.perform(HapticLevel.L2)
        scope.launch {
            app.chat.sendMsgEdit(peerId, target.id, text)
        }
    }

    fun sendText() {
        // §113: in edit mode the send button confirms the edit
        // instead of sending a new message.
        if (editingTarget != null) {
            confirmEdit(editingTarget!!)
            return
        }
        val text = input.text.trim()
        // §55.3 F7: zero-width-only text is blank too — never send
        // an invisible message.
        if (com.tuxunchat.android.util.TextLimits.isEffectivelyBlank(text)) return
        // §55.3 F6: over the cap the send is refused with plain
        // words; the text and its draft stay exactly as they are.
        if (com.tuxunchat.android.util.TextLimits.overLimit(
                text, com.tuxunchat.android.util.TextLimits.MESSAGE_MAX
            )
        ) {
            app.haptics.perform(HapticLevel.L4)
            scope.launch { snackbar.showSnackbar(tooLongSnackText) }
            return
        }
        // §59.18: snapshot the spoiler ranges before the box
        // clears, re-based onto the trimmed text being sent.
        val spoilerRanges = com.tuxunchat.android.util.SpoilerRanges
            .shiftForTrimmedText(input.text, currentSpoilerRanges())
        input = TextFieldValue("")
        spoilerSegs = emptyList()
        spoilerFrom = null
        spoilerOn = false
        app.drafts.setDraft(draftKey, "")
        attachOpen = false
        emojiOpen = false
        // §55.3 F3: a quote whose target was recalled after being
        // picked is dropped here, not re-published.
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
                    peerId, text, quote = quote, spoilerRanges = spoilerRanges
                )
            ) {
                // §173.4: a KEY failure queued nothing — give the
                // typed text (and quote) back instead of losing
                // it, unless the user already typed something new.
                if (app.chat.lastSendFailure ==
                    com.tuxunchat.android.data.SendFailureKind.KEY &&
                    input.text.isEmpty()
                ) {
                    input = TextFieldValue(
                        text,
                        selection = androidx.compose.ui.text.TextRange(text.length)
                    )
                    app.drafts.setDraft(draftKey, text)
                    if (quoteTarget == null) quoteTarget = quote
                }
                reportSendFailure()
            }
        }
    }

    // ---- quote / forward / favorite (§12) ----

    fun forwardSourceOf(message: LocalMessage) =
        com.tuxunchat.android.data.ForwardSource.Peer(
            message = message,
            peerId = peerId,
            peerName = peerDisplay?.shownName ?: com.tuxunchat.android.data.DisplayNames.UNKNOWN,
            senderName = if (message.isMine(myProfile.id)) {
                myProfile.shownName
            } else {
                peerDisplay?.shownName ?: com.tuxunchat.android.data.DisplayNames.UNKNOWN
            },
            // §113: forwarding takes the edited text.
            editedBody = editMap[message.id]?.body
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
        // §126.2: a burning row must never be favorited — the
        // favorites copy would outlive the burn.
        if (com.tuxunchat.android.data.BurnGates.isBurnRow(message.burnSeconds)) return FavOutcome.SKIPPED
        val key = peerKey
        val favId = java.util.UUID.randomUUID().toString()
        val base = com.tuxunchat.android.data.FavoriteEntry(
            id = favId,
            kind = com.tuxunchat.android.data.FavoriteEntry.KIND_TEXT,
            sourceKind = com.tuxunchat.android.data.FavoriteEntry.SOURCE_PEER,
            sourceId = peerId,
            sourceName = peerDisplay?.shownName ?: com.tuxunchat.android.data.DisplayNames.UNKNOWN,
            senderName = if (message.isMine(myProfile.id)) {
                myProfile.shownName
            } else {
                peerDisplay?.shownName ?: com.tuxunchat.android.data.DisplayNames.UNKNOWN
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
                    val decoded = if (key != null) {
                        app.chat.decryptEnvelope(message, key)
                    } else {
                        null
                    }
                    if (decoded == null ||
                        decoded.isTransfer || decoded.isPacket ||
                        decoded.isMergeForward
                    ) {
                        // §85.3/§86.1: a transfer or packet card is
                        // a claim credential, never a keepsake.
                        // §112.1: a merged record's media pointers
                        // are sealed under this conversation's keys —
                        // the favorites page could not open them.
                        null
                    } else {
                        // §67 F3: a spoiler favorite keeps its
                        // ranges, so the favorites page can hold
                        // the cover instead of the plaintext.
                        // §113: a favorite keeps the edited text.
                        base.copy(
                            body = editMap[message.id]?.body ?: decoded.body,
                            spoiler = com.tuxunchat.android.data.TextEnvelope
                                .encodeRangeList(decoded.spoilerRanges)
                        ) to null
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
                    snackbar.showSnackbar(favAddedSnackText)
                }
                FavOutcome.DUPLICATE -> snackbar.showSnackbar(favDuplicateSnackText)
                FavOutcome.FAILED, FavOutcome.SKIPPED -> {
                    app.haptics.perform(HapticLevel.L4)
                    snackbar.showSnackbar(favFailedSnackText)
                }
            }
        }
    }

    fun sendImageBytesDirect(bytes: ByteArray) {
        app.haptics.perform(HapticLevel.L2)
        scope.launch {
            if (!app.chat.sendImage(peerId, bytes)) reportSendFailure()
        }
    }

    fun sendImageBytes(bytes: ByteArray) {
        // §59.19: quota block + the >10 MB warning gate every send.
        if (!mediaGate(bytes.size) { sendImageBytesDirect(bytes) }) return
        sendImageBytesDirect(bytes)
    }

    // ---- stickers (§17.6) ----

    fun sendStickerBytesDirect(bytes: ByteArray) {
        app.haptics.perform(HapticLevel.L2)
        scope.launch {
            if (!app.chat.sendSticker(peerId, bytes)) reportSendFailure()
        }
    }

    fun sendStickerBytes(bytes: ByteArray) {
        // §127.2: stickers are server media too — the quota block
        // gates them like images (never >10 MB, so in practice
        // only the BLOCKED door is added here).
        if (!mediaGate(bytes.size) { sendStickerBytesDirect(bytes) }) return
        sendStickerBytesDirect(bytes)
    }

    val pickSticker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                // §54 F1: stickers keep their original PNG/GIF/WebP
                // bytes (transparency, animation) via StickerIntake;
                // only photos and oversized files take the JPEG path.
                val bytes = com.tuxunchat.android.util.StickerIntake.readAndPrepare(context, uri)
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

    // ---- contact card (§17.6) ----

    var cardPickerOpen by remember { mutableStateOf(false) }
    var cardFriends by remember { mutableStateOf<List<Profile>>(emptyList()) }
    LaunchedEffect(cardPickerOpen) {
        if (cardPickerOpen) {
            val rel = app.friends.loadFriendships()
            if (rel is RepoOutcome.Ok) {
                val ids = com.tuxunchat.android.data.Relations
                    .friendIds(myProfile.id, rel.value)
                val loaded = app.friends.loadProfiles(ids)
                if (loaded is RepoOutcome.Ok) {
                    // §117.1: resolve remarks at load, then sort by
                    // the resolved name — the rows show what the
                    // sort promises.
                    cardFriends = loaded.value.values.map { app.displayProfile(it) }
                        .sortedBy { it.shownName }
                }
            }
        }
    }

    fun sendContactCard(target: Profile) {
        val shown = app.displayProfile(target)
        app.haptics.perform(HapticLevel.L2)
        scope.launch {
            val ok = app.chat.sendContactCard(
                peerId,
                com.tuxunchat.android.data.ContactCard(
                    userId = target.id,
                    name = shown.shownName,
                    // §67 F9: the card's handle line shows the
                    // TChatID like every other surface — the
                    // envelope field is a display snapshot, and
                    // it used to snapshot the internal username.
                    username = target.shownTChatId,
                    avatarPath = target.avatarPath
                )
            )
            if (!ok) reportSendFailure()
        }
    }

    // ---- location (§18.11) ----

    // §76.6: sending a location now opens the map picker — the
    // point is chosen on the map, not taken from wherever the
    // phone happens to be. The permission ask stays here; the
    // picker itself only reads the fix for its opening centre.
    fun fetchAndSendLocation() {
        com.tuxunchat.android.data.LocationPickBus.set(
            com.tuxunchat.android.data.LocationPickBus.Target.Peer(peerId)
        )
        onOpenLocationPicker()
    }

    val locationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            fetchAndSendLocation()
        } else {
            scope.launch { snackbar.showSnackbar(locationFailedText) }
        }
    }

    fun pickLocation() {
        attachOpen = false
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(
            context, android.Manifest.permission.ACCESS_COARSE_LOCATION
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED ||
            androidx.core.content.ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.ACCESS_FINE_LOCATION
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (granted) {
            fetchAndSendLocation()
        } else {
            com.tuxunchat.android.util.SafeLaunch.launch(
                locationPermission,
                android.Manifest.permission.ACCESS_COARSE_LOCATION
            )
        }
    }

    fun sendVoiceBytesDirect(bytes: ByteArray, durationSec: Int) {
        app.haptics.perform(HapticLevel.L2)
        scope.launch {
            if (!app.chat.sendVoice(peerId, bytes, durationSec)) reportSendFailure()
        }
    }

    fun sendVoiceBytes(bytes: ByteArray, durationSec: Int) {
        // §127.2: voice is server media too — the quota block
        // gates it like images (a 60s clip is ~480 KB, never
        // >10 MB, so in practice only the BLOCKED door is added).
        if (!mediaGate(bytes.size) { sendVoiceBytesDirect(bytes, durationSec) }) return
        sendVoiceBytesDirect(bytes, durationSec)
    }

    val pickMedia = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        attachOpen = false
        if (uri != null) {
            scope.launch {
                if (originalImage) {
                    // §59.3: original path — the pixels travel
                    // untouched; only the metadata block is cleaned
                    // (ExifStrip removes the GPS-bearing segments
                    // byte-wise; formats it does not know fall back
                    // to the decode-re-encode pipeline).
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

    var captureFile by remember { mutableStateOf<File?>(null) }
    val takePicture = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { ok ->
        attachOpen = false
        val file = captureFile
        if (!ok) {
            // Audit P8: a cancelled capture used to leave its temp
            // file in the cache forever.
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

    // ---- camera permission gate (§22.3) ----
    // Meizu's camera refuses the capture intents when the CALLER
    // holds no CAMERA permission (v2.0.2 field crash), so both
    // capture entries check first, ask when missing, and only then
    // launch — a refusal becomes a snackbar, never a crash.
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

    // ---- video (§13.1): pick from album or record with the system camera ----

    fun sendVideoBytesDirect(
        bytes: ByteArray, thumbBytes: ByteArray, durationSec: Int
    ) {
        app.haptics.perform(HapticLevel.L2)
        scope.launch {
            if (!app.chat.sendVideo(peerId, bytes, thumbBytes, durationSec)) {
                reportSendFailure()
            }
        }
    }

    fun sendVideoBytes(bytes: ByteArray, thumbBytes: ByteArray, durationSec: Int) {
        // §59.19: the same media gates as images.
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
                    snackbar.showSnackbar(videoUnreadableSnackText)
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
        if (!ok) {
            // Audit P8: same cancelled-capture cleanup as photos.
            file?.let { runCatching { it.delete() } }
        }
        if (ok && uri != null && file != null && file.exists()) {
            handleVideoUri(uri, deleteAfter = file)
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

    // ---- multi-select (§13.5) ----

    var multiSelect by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirmMultiDelete by remember { mutableStateOf(false) }

    // §58.1: text rows whose envelope marks them as system lines
    // (pat / call log) — or that this device cannot decrypt — are
    // classified off the main thread whenever the message set or
    // the peer key changes; they never join a selection. Row-level
    // exclusions (recalled, friend notice, pending, failed) are
    // applied on top in selectableIds.
    var systemTextIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    // §113: the folded edit map and edit-row ids are declared
    // above sendText (forward-reference rule — see there); this
    // effect only fills them, in the same decrypt pass as
    // systemTextIds — one pass, three outputs.
    LaunchedEffect(messages, peerKey) {
        val key = peerKey
        val computed = kotlinx.coroutines.withContext(
            kotlinx.coroutines.Dispatchers.Default
        ) {
            val targets = messages.associate { message ->
                message.id to com.tuxunchat.android.data.MessageEditLogic.Target(
                    messageId = message.id,
                    senderId = message.senderId,
                    createdMs = message.createdMs,
                    isText = message.msgType == com.tuxunchat.android.data.MessageRow.TYPE_TEXT,
                    burnSeconds = message.burnSeconds,
                    recalledAt = message.recalledAt
                )
            }
            val systemIds = mutableSetOf<String>()
            val edits = mutableListOf<com.tuxunchat.android.data.MessageEditLogic.EditRow>()
            for (message in messages) {
                if (message.msgType != com.tuxunchat.android.data.MessageRow.TYPE_TEXT ||
                    message.isFriendNotice()
                ) continue
                val decoded = key?.let { app.chat.decryptEnvelope(message, it) }
                if (decoded == null || decoded.isPat || decoded.isCallLog ||
                    decoded.isBurnSet || decoded.isTempInvite ||
                    // §79: share cards and their outcome lines
                    // are system rows too — never selectable.
                    decoded.isShareRow
                ) {
                    systemIds += message.id
                }
                if (decoded?.isMsgEdit == true && decoded.editTargetId != null) {
                    edits += com.tuxunchat.android.data.MessageEditLogic.EditRow(
                        messageId = message.id,
                        senderId = message.senderId,
                        createdMs = message.createdMs,
                        failed = message.failed,
                        targetId = decoded.editTargetId,
                        newBody = decoded.body
                    )
                }
            }
            Triple(
                systemIds.toSet(),
                com.tuxunchat.android.data.MessageEditLogic.editsFor(targets, edits),
                edits.map { it.messageId }.toSet()
            )
        }
        systemTextIds = computed.first
        editMap = computed.second
        editRowIds = computed.third
    }
    // §79: share-card states, derived off the main thread from the
    // same rows both sides hold (ShareLogic) — plus a slow ticker
    // so a pending card flips to EXPIRED while the page sits open.
    var shareStates by remember {
        mutableStateOf<Map<String, com.tuxunchat.android.data.ShareLogic.State>>(emptyMap())
    }
    // §118.1: ids that render as a centred system line (recall,
    // pat, call log, burn-set, share lines, friend / key / wipe
    // notices, temp invite) — the separator-compaction rule reads
    // this set. Computed in the same decrypt pass as the share
    // states, so it costs no extra crypto.
    var centeredIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    // §109: request ids this device already tapped Agree on —
    // no outcome row exists until sharebegin, so without this
    // the card would keep offering Agree/Refuse after Agree.
    var agreedShareIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var shareTick by remember { mutableStateOf(0) }
    LaunchedEffect(peerId) {
        while (true) {
            kotlinx.coroutines.delay(30_000)
            shareTick++
        }
    }
    LaunchedEffect(messages, peerKey, shareTick) {
        val key = peerKey
        val computed = kotlinx.coroutines.withContext(
            kotlinx.coroutines.Dispatchers.Default
        ) {
            val rows = mutableListOf<com.tuxunchat.android.data.ShareLogic.Row>()
            val centered = mutableSetOf<String>()
            val burnSets = mutableSetOf<String>()
            for (message in messages) {
                // Local flags need no decrypt.
                if (message.isFriendNotice() || message.isKeyRotationNotice() ||
                    message.isWipeNotice() || message.isRecalled
                ) {
                    centered += message.id
                }
                val decoded = key?.let { app.chat.decryptEnvelope(message, it) }
                    ?: continue
                if (decoded.isShareRow) {
                    rows += com.tuxunchat.android.data.ShareLogic.Row(
                        message.id, message.senderId, message.createdMs, decoded
                    )
                }
                // §160 F1: collect the burn-set rows so a row
                // arriving after entry can re-sync the timer.
                if (decoded.isBurnSet) burnSets += message.id
                if (decoded.isTempInvite || decoded.isBurnSet ||
                    decoded.isShareRej || decoded.isShareBegin ||
                    decoded.isShareEnd || decoded.isPat || decoded.isCallLog
                ) {
                    centered += message.id
                }
            }
            val states = if (rows.isEmpty()) {
                emptyMap()
            } else {
                val now = System.currentTimeMillis()
                rows.filter { it.decoded.isShareReq }
                    .associate { request ->
                        request.messageId to
                            com.tuxunchat.android.data.ShareLogic.stateOf(
                                request, rows, now
                            )
                    }
            }
            Triple(states, centered.toSet(), burnSets.toSet())
        }
        shareStates = computed.first
        centeredIds = computed.second
        // §160 F1: a burn-set row this screen never saw means
        // the peer changed the timer while the chat sat open —
        // re-read the timer from the server (the value never
        // comes from the row). First run only seeds: the entry
        // refresh already synced, history rows are not news.
        val freshBurnSets = com.tuxunchat.android.data.BurnSyncLogic
            .newBurnSetIds(seenBurnSetIds, computed.third)
        seenBurnSetIds = (seenBurnSetIds ?: emptySet()) + computed.third
        if (freshBurnSets.isNotEmpty()) {
            app.chat.refreshConvBurn(peerId)
            burnSecs = app.chat.cachedConvBurn(peerId)
            burnKnown = true
        }
    }
    // §85.3: transfer-card states live in the TCPay cache (server
    // reads). On entry and on new messages, re-read every
    // still-pending transfer in this conversation; settled ones
    // are never re-read.
    val transferStates by app.tcpay.statusCache.collectAsState()
    var claimingTransferIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var claimErrorByTransfer by remember {
        mutableStateOf<Map<String, com.tuxunchat.android.data.TcpayRepository.Failure>>(emptyMap())
    }
    // §118.1: message id -> (transfer id, created ms) for every
    // transfer in this conversation — the ^ button jumps to the
    // newest still-pending one, and the store is fed from this
    // same pass (history / catch-up rows the realtime path never
    // saw).
    var transferIdByMessage by remember {
        mutableStateOf<Map<String, Pair<String, Long>>>(emptyMap())
    }
    LaunchedEffect(messages, peerKey) {
        val key = peerKey ?: return@LaunchedEffect
        val found = kotlinx.coroutines.withContext(
            kotlinx.coroutines.Dispatchers.Default
        ) {
            messages.mapNotNull { message ->
                val decoded = app.chat.decryptEnvelope(message, key)
                    ?: return@mapNotNull null
                if (decoded.isTransfer && decoded.transferId != null) {
                    message.id to (decoded.transferId to message.createdMs)
                } else {
                    null
                }
            }.toMap()
        }
        transferIdByMessage = found
        if (found.isNotEmpty()) {
            app.pendingTransfers.noteTransfers(
                peerId, found.values.toMap()
            )
            app.tcpay.refreshPendingStatuses(
                found.values.map { it.first }.toSet()
            )
        }
    }
    // §118.1: the ^ button's target — the newest still-pending
    // transfer in this conversation, or null when there is none.
    val pendingTransferMessageId = remember(transferIdByMessage, transferStates) {
        com.tuxunchat.android.data.TransferPendingLogic.latestPendingMessageId(
            transferIdByMessage, transferStates, System.currentTimeMillis()
        )
    }

    fun claimTransfer(transferId: String) {
        if (transferId in claimingTransferIds) return
        scope.launch {
            claimingTransferIds += transferId
            when (val result = app.tcpay.claimTransfer(transferId)) {
                is com.tuxunchat.android.data.TcpayRepository.Outcome.Ok -> {
                    claimErrorByTransfer -= transferId
                    // §118.1: claimed — the list flag ends with it.
                    app.pendingTransfers.dropTransfer(peerId, transferId)
                }
                is com.tuxunchat.android.data.TcpayRepository.Outcome.Failed ->
                    claimErrorByTransfer += transferId to result.failure
                com.tuxunchat.android.data.TcpayRepository.Outcome.NotConfigured ->
                    claimErrorByTransfer += transferId to
                        com.tuxunchat.android.data.TcpayRepository.Failure.UNKNOWN
            }
            claimingTransferIds -= transferId
        }
    }

    fun retryTransferStatus(transferId: String) {
        scope.launch { app.tcpay.refreshTransferStatus(transferId) }
    }

    // §121.12: recall my own pending transfer — the card's button
    // only opens the dialog; the confirm below does the RPC, then
    // the card flips to "refunded" on the next status read.
    var recallTransferId by remember { mutableStateOf<String?>(null) }
    var recalling by remember { mutableStateOf(false) }
    var recallError by remember {
        mutableStateOf<com.tuxunchat.android.data.TcpayRepository.Failure?>(null)
    }
    // The amount for the confirm dialog, read from the decoded
    // card (null when the key is not here yet — the dialog then
    // shows the plain body only).
    val recallTransferAmount = remember(recallTransferId) {
        val id = recallTransferId ?: return@remember null
        val key = peerKey ?: return@remember null
        messages.firstNotNullOfOrNull { message ->
            val decoded = app.chat.decryptEnvelope(message, key)
            if (decoded?.isTransfer == true && decoded.transferId == id) {
                decoded.transferAmount
            } else {
                null
            }
        }
    }

    fun recallTransfer(transferId: String) {
        scope.launch {
            recalling = true
            recallError = null
            when (val result = app.tcpay.recallTransfer(transferId)) {
                is com.tuxunchat.android.data.TcpayRepository.Outcome.Ok -> {
                    recallTransferId = null
                    app.tcpay.refreshTransferStatus(transferId)
                    android.widget.Toast.makeText(
                        context,
                        context.getString(
                            com.tuxunchat.android.R.string.tcpay_recall_done
                        ),
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                }
                is com.tuxunchat.android.data.TcpayRepository.Outcome.Failed ->
                    recallError = result.failure
                com.tuxunchat.android.data.TcpayRepository.Outcome.NotConfigured ->
                    recallError =
                        com.tuxunchat.android.data.TcpayRepository.Failure.UNKNOWN
            }
            recalling = false
        }
    }

    // §86.4: packet-card states live in the TCPay cache (server
    // reads). On entry and on new messages, re-read every
    // still-active packet in this conversation; settled ones are
    // never re-read. Tapping a card opens its claim sheet.
    val packetStates by app.tcpay.packetCache.collectAsState()
    var openPacketId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(messages, peerKey) {
        val key = peerKey ?: return@LaunchedEffect
        val ids = kotlinx.coroutines.withContext(
            kotlinx.coroutines.Dispatchers.Default
        ) {
            messages.mapNotNull { message ->
                val decoded = app.chat.decryptEnvelope(message, key)
                    ?: return@mapNotNull null
                if (decoded.isPacket) decoded.packetId else null
            }.toSet()
        }
        if (ids.isNotEmpty()) {
            app.tcpay.refreshPendingPackets(ids)
        }
    }
    val selectableIds = remember(messages, systemTextIds, editRowIds) {
        messages.filter { message ->
            !message.isRecalled && !message.isFriendNotice() &&
                !message.isWipeNotice() && !message.isKeyGateCard() &&
                !message.isKeyRotationNotice() &&
                !message.pending && !message.failed &&
                // §126.1: a row that is still burning is never
                // selectable — not even after the timer was
                // switched off (it burns until its own expiry).
                !com.tuxunchat.android.data.BurnGates.isBurnRow(message.burnSeconds) &&
                message.id !in systemTextIds && message.id !in editRowIds
        }.map { it.id }.toSet()
    }

    // §58.3 F2: a selected row that stops being selectable (the
    // sender recalled it, it was deleted locally) leaves the
    // selection on its own; the top-bar count is the feedback.
    LaunchedEffect(selectableIds) {
        if (multiSelect) {
            val pruned = com.tuxunchat.android.data.MultiSelectLogic.prune(
                selectedIds, selectableIds
            )
            if (pruned != selectedIds) selectedIds = pruned
        }
    }

    fun exitMultiSelect() {
        multiSelect = false
        selectedIds = emptySet()
    }

    fun enterMultiSelect(message: LocalMessage) {
        // §126.1: belt-and-braces — the menu hides the entry, but
        // a stale call must not open multi-select in a burning
        // session or for a row that is itself still burning.
        if (!com.tuxunchat.android.data.BurnGates.canMultiSelect(burnSecs > 0, message.burnSeconds)) return
        multiSelect = true
        selectedIds = setOf(message.id)
        // §58.3 F4: the attach/emoji panels close on entry, or they
        // would pop back open when the input bar returns on exit.
        attachOpen = false
        emojiOpen = false
        app.haptics.perform(HapticLevel.L1)
    }

    val multiLimitText = androidx.compose.ui.res.stringResource(
        com.tuxunchat.android.R.string.chat_multi_limit,
        com.tuxunchat.android.data.MultiSelectLogic.MAX_SELECT
    )

    fun toggleSelect(message: LocalMessage) {
        // §58.2: at the cap, adding is refused with words; removing
        // a tick always passes.
        if (message.id !in selectedIds &&
            com.tuxunchat.android.data.MultiSelectLogic.atCap(selectedIds)
        ) {
            app.haptics.perform(HapticLevel.L4)
            scope.launch { snackbar.showSnackbar(multiLimitText) }
            return
        }
        selectedIds = com.tuxunchat.android.data.MultiSelectLogic.toggle(
            selectedIds, message.id
        )
        app.haptics.perform(HapticLevel.L1)
    }

    fun selectedMessages(): List<LocalMessage> =
        messages.filter { it.id in selectedIds && it.id in selectableIds }
            .sortedWith(compareBy<LocalMessage> { it.createdMs }.thenBy { it.id })

    fun multiForward() {
        val picked = selectedMessages()
        if (picked.isEmpty()) return
        // §85.3: a transfer card is the claim credential — it never
        // leaves this conversation. Filter it out here and say so
        // once on the picker (ForwardBus.skippedTransferCount).
        // §86.1: a packet card is the same kind of credential.
        val key = peerKey
        val decodedByMessage = picked.associateWith { message ->
            key?.let { app.chat.decryptEnvelope(message, it) }
        }
        val (forwardable, skipped) = picked.partition { message ->
            val decoded = decodedByMessage[message]
            decoded?.isTransfer != true && decoded?.isPacket != true &&
                // §112.1: a merged record forwarded one-by-one would
                // arrive as its bare "[聊天记录]" title — the record
                // itself is lost. Count it as a merge skip instead.
                decoded?.isMergeForward != true
        }
        val skippedPackets = skipped.count { message ->
            decodedByMessage[message]?.isPacket == true
        }
        val skippedMerged = skipped.count { message ->
            decodedByMessage[message]?.isMergeForward == true
        }
        if (forwardable.isEmpty()) {
            // Nothing left to forward: stay here and say so, instead
            // of opening the picker with no source at all.
            // §146 F1: the reason names the blocked kind — a
            // merged-only selection used to be announced as
            // "transfer cards can't be forwarded" (it holds no
            // transfer card at all), and a mixed selection named
            // a kind that was only part of it.
            exitMultiSelect()
            scope.launch {
                val transfers = skipped.size - skippedPackets - skippedMerged
                val reason = com.tuxunchat.android.data.MultiForwardSkippedLogic.pickAllBlocked(
                    packets = skippedPackets,
                    merged = skippedMerged,
                    transfers = transfers,
                    total = skipped.size
                )
                snackbar.showSnackbar(
                    when (reason) {
                        com.tuxunchat.android.data.MultiForwardSkippedLogic.AllBlocked.MERGED ->
                            mergeRecordSingleForwardBlockedText
                        com.tuxunchat.android.data.MultiForwardSkippedLogic.AllBlocked.PACKET ->
                            packetForwardSkippedAllText
                        com.tuxunchat.android.data.MultiForwardSkippedLogic.AllBlocked.TRANSFER ->
                            transferForwardSkippedAllText
                        com.tuxunchat.android.data.MultiForwardSkippedLogic.AllBlocked.GENERIC ->
                            forwardSkippedAllGenericText
                    }
                )
            }
            return
        }
        val sources = forwardable.map { forwardSourceOf(it) }
        com.tuxunchat.android.data.ForwardBus.skippedTransferCount = skipped.size - skippedPackets - skippedMerged
        com.tuxunchat.android.data.ForwardBus.skippedPacketCount = skippedPackets
        com.tuxunchat.android.data.ForwardBus.skippedMergeCount = skippedMerged
        com.tuxunchat.android.data.ForwardBus.sources = sources
        com.tuxunchat.android.data.ForwardBus.source = sources.first()
        exitMultiSelect()
        app.haptics.perform(HapticLevel.L1)
        onOpenForward()
    }

    /**
     * Merged forwarding (§112.1): builds one record draft from the
     * selection and opens the picker in merged mode. Blocked rows
     * are counted, never silently dropped; when nothing is
     * mergeable the picker never opens.
     */
    fun multiMergeForward() {
        val picked = selectedMessages()
        if (picked.isEmpty()) return
        val key = peerKey
        val classified = picked.map { message ->
            val decoded = key?.let { app.chat.decryptEnvelope(message, it) }
            message to com.tuxunchat.android.data.MergeForwardLogic.classify(
                isText = message.msgType == com.tuxunchat.android.data.MessageRow.TYPE_TEXT,
                isImage = message.isImage(),
                isVoice = message.isVoice(),
                isVideo = message.isVideo(),
                isSticker = message.isSticker(),
                decoded = decoded,
                burnSeconds = message.burnSeconds,
                tempId = message.tempId
            )
        }
        val mergeable = classified.filter { it.second == null }.map { it.first }
        val blocked = classified.size - mergeable.size
        if (mergeable.isEmpty()) {
            exitMultiSelect()
            scope.launch { snackbar.showSnackbar(mergeForwardAllBlockedText) }
            return
        }
        val draft = com.tuxunchat.android.data.MergedDraft(
            id = java.util.UUID.randomUUID().toString(),
            items = mergeable.map { message ->
                com.tuxunchat.android.data.MergedDraftItem(
                    source = forwardSourceOf(message),
                    senderName = if (message.isMine(myProfile.id)) {
                        myProfile.shownName
                    } else {
                        peerDisplay?.shownName
                            ?: com.tuxunchat.android.data.DisplayNames.UNKNOWN
                    }
                )
            },
            sourceName = peerDisplay?.shownName
                ?: com.tuxunchat.android.data.DisplayNames.UNKNOWN
        )
        com.tuxunchat.android.data.ForwardBus.mergedDraft = draft
        com.tuxunchat.android.data.ForwardBus.skippedMergeCount = blocked
        com.tuxunchat.android.data.ForwardBus.sources = emptyList()
        com.tuxunchat.android.data.ForwardBus.source = null
        exitMultiSelect()
        app.haptics.perform(HapticLevel.L1)
        onOpenForward()
    }

    /**
     * Opens a merged-forward record (§112.1): decrypts the header
     * row and hands the record plus a pointer loader to the detail
     * screen, then navigates. The loader closes over this
     * conversation's peer key.
     */
    fun openMergedRecord(message: LocalMessage) {
        val key = peerKey ?: return
        val decoded = app.chat.decryptEnvelope(message, key) ?: return
        if (!decoded.isMergeForward) return
        val loader = object : com.tuxunchat.android.data.MergedMediaLoader {
            override suspend fun imageBytes(pointer: String): ByteArray? =
                app.chat.imageBytesFromPointer(pointer, peerId, key)

            override suspend fun voiceBytes(pointer: String): ByteArray? =
                app.chat.voiceBytesFromPointer(pointer, peerId, key)

            override suspend fun videoBytes(pointer: String): ByteArray? =
                app.chat.videoBytesFromPointer(pointer, peerId, key)

            override suspend fun videoThumbBytes(pointer: String): ByteArray? =
                app.chat.videoThumbBytesFromPointer(pointer, peerId, key)
        }
        com.tuxunchat.android.ui.chats.MergedRecordState.open(
            com.tuxunchat.android.data.MergedRecord(
                messageId = message.id,
                sourceName = decoded.mergeSourceName,
                items = decoded.mergeItems
            ),
            loader
        )
        onOpenMergedRecord()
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
                    skipped == 0 -> favMultiAllText.format(added)
                    added == 0 -> favMultiNoneText
                    else -> favMultiPartialText.format(added, skipped)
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
            snackbar.showSnackbar(deletedLocalSnackText)
        }
    }

    androidx.activity.compose.BackHandler(enabled = multiSelect) {
        exitMultiSelect()
    }

    val isFriend = relation == RelationState.FRIEND
    val notFriendBlockedText =
        androidx.compose.ui.res.stringResource(
            com.tuxunchat.android.R.string.chat_not_friend_blocked
        )
    val notFriendYetText =
        androidx.compose.ui.res.stringResource(
            com.tuxunchat.android.R.string.chat_not_friend_yet
        )
    val noKeyBlockedText =
        androidx.compose.ui.res.stringResource(
            com.tuxunchat.android.R.string.chat_no_key_blocked
        )
    val inputBlockedReason = when {
        isSelfChat -> null
        relation == null -> null
        !isFriend -> when (relation) {
            // Deleted-friend wording (§13.3): records stay, sending is blocked.
            RelationState.NONE -> notFriendBlockedText
            else -> notFriendYetText
        }
        peerKey == null && headerLoaded -> noKeyBlockedText
        else -> null
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            if (multiSelect) {
                TopAppBar(
                    title = { Text(androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_selected_count, selectedIds.size)) },
                    navigationIcon = {
                        IconButton(onClick = { exitMultiSelect() }) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_exit_multi)
                            )
                        }
                    }
                )
            } else {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            if (isSelfChat) {
                                androidx.compose.ui.res.stringResource(
                                    com.tuxunchat.android.R.string.chat_self_title
                                )
                            } else {
                                peerDisplay?.shownName
                                    ?: androidx.compose.ui.res.stringResource(
                                        com.tuxunchat.android.R.string.chat_title_default
                                    )
                            },
                            // Audit U16: a long name must ellipsis,
                            // never push the actions off the bar.
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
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
                                androidx.compose.ui.res.stringResource(
                                    com.tuxunchat.android.R.string.chat_encrypted_note
                                ),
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
                            contentDescription = androidx.compose.ui.res.stringResource(
                                com.tuxunchat.android.R.string.common_back
                            )
                        )
                    }
                },
                actions = {
                    // §30.6: the site-wide calls flag hides the call
                    // entry entirely (MainActivity backstops the
                    // start itself as well).
                    val siteConfig by app.siteConfig.state.collectAsState()
                    if (!isSelfChat && siteConfig.callsEnabled) {
                        // Call (§18.16): voice / video from one menu.
                        var callMenuOpen by remember { mutableStateOf(false) }
                        IconButton(onClick = {
                            app.haptics.perform(HapticLevel.L1)
                            callMenuOpen = true
                        }) {
                            Icon(
                                Icons.Filled.Call,
                                contentDescription = androidx.compose.ui.res
                                    .stringResource(
                                        com.tuxunchat.android.R.string.chat_call_voice
                                    )
                            )
                        }
                        DropdownMenu(
                            expanded = callMenuOpen,
                            onDismissRequest = { callMenuOpen = false }
                        ) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        androidx.compose.ui.res.stringResource(
                                            com.tuxunchat.android.R
                                                .string.chat_call_voice
                                        )
                                    )
                                },
                                onClick = {
                                    callMenuOpen = false
                                    onStartCall(peerId, false)
                                }
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        androidx.compose.ui.res.stringResource(
                                            com.tuxunchat.android.R
                                                .string.chat_call_video
                                        )
                                    )
                                },
                                onClick = {
                                    callMenuOpen = false
                                    onStartCall(peerId, true)
                                }
                            )
                        }
                    }
                    IconButton(onClick = {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenChatInfo()
                    }) {
                        Icon(
                            Icons.Filled.MoreVert,
                            contentDescription = androidx.compose.ui.res.stringResource(
                                com.tuxunchat.android.R.string.chat_info_title
                            )
                        )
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
                    onMergeForward = { multiMergeForward() },
                    onFavorite = { multiFavorite() },
                    onDelete = { confirmMultiDelete = true }
                )
            } else {
            ChatInputBar(
                input = styledInput(),
                onInputChange = { input = it },
                blockedReason = if (Backend.isReady) inputBlockedReason else androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_server_not_ready),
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
                // §113: in edit mode the bar shows the editing
                // strip and the send button confirms the edit.
                editLabel = editingLabel,
                onClearEdit = { cancelEdit() },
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
                onPickContactCard = {
                    attachOpen = false
                    cardPickerOpen = true
                },
                onPickLocation = { pickLocation() },
                onShareScreen = if (isSelfChat) {
                    null
                } else {
                    {
                        // §79: the entry only files the request
                        // card — agreement, the risk gate and the
                        // system consent all stand between here and
                        // any frame leaving the device.
                        attachOpen = false
                        scope.launch { app.chat.sendShareReq(peerId) }
                    }
                },
                // §85.2: the transfer tile — 1:1 only, never the
                // self chat (you cannot pay yourself).
                onStartTransfer = if (isSelfChat) {
                    null
                } else {
                    {
                        attachOpen = false
                        onStartTransfer()
                    }
                },
                // §86.2/§86.3: packet and gift tiles — 1:1 only,
                // never the self chat.
                onStartPacket = if (isSelfChat) {
                    null
                } else {
                    {
                        attachOpen = false
                        onStartPacket()
                    }
                },
                onStartGift = if (isSelfChat) {
                    null
                } else {
                    {
                        attachOpen = false
                        onStartGift()
                    }
                },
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
                onSendVoice = { bytes, durationSec -> sendVoiceBytes(bytes, durationSec) },
                onTooShortVoice = {
                    scope.launch { snackbar.showSnackbar(tooShortSnackText) }
                },
                haptics = app.haptics,
                quoteSender = quoteTarget?.senderName,
                quoteSummary = quoteTarget?.summary,
                onClearQuote = {
                    quoteTarget = null
                    app.haptics.perform(HapticLevel.L1)
                },
                burnSeconds = if (burnKnown) burnSecs else null,
                onPickBurn = { burnSheetOpen = true },
                spoilerOn = spoilerOn,
                onToggleSpoiler = { toggleSpoiler() },
                tempCapable = !isSelfChat,
                onPickTempSession = {
                    attachOpen = false
                    scope.launch {
                        val room = app.tempConvs.openRoom(peerId)
                        if (room != null) {
                            app.chat.sendTempInvite(peerId, room.id)
                            onOpenTempRoom(room.id)
                        } else {
                            snackbar.showSnackbar(operationFailedSnackText)
                        }
                    }
                },
                originalImage = originalImage,
                onToggleOriginal = { originalImage = it }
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
                    title = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_server_not_ready),
                    subtitle = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_server_not_ready_sub)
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
                                    androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_empty_friend)
                                } else {
                                    androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_empty_not_friend)
                                },
                                style = MaterialTheme.typography.titleMedium,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_empty_note),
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
                    selectableIds = selectableIds,
                    // §126.1: the session timer state threads
                    // through to the bubble's multi-select gate.
                    burnSessionActive = burnSecs > 0,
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
                            // §116: the row is gone, its re-edit
                            // snapshot goes with it (absent ids
                            // are a no-op).
                            app.recalledTexts.remove(message.id)
                            snackbar.showSnackbar(deletedLocalSnackText)
                        }
                    },
                    onOpenImage = onOpenImage,
                    onQuote = { quote ->
                        quoteTarget = quote
                        app.haptics.perform(HapticLevel.L1)
                    },
                    onForward = { message -> forwardMessage(message) },
                    onFavorite = { message -> favoriteMessage(message) },
                    onOpenMergedRecord = { message -> openMergedRecord(message) },
                    onRecall = { message ->
                        scope.launch {
                            if (!app.chat.recall(message)) {
                                app.haptics.perform(HapticLevel.L4)
                                snackbar.showSnackbar(
                                    operationFailedSnackText
                                )
                            } else {
                                // §116: recall succeeded — snapshot
                                // the text being recalled, right now:
                                // once the row is a system line the
                                // timeline no longer decodes it, and
                                // the repository never sees plaintext.
                                // The folded edit wins over the raw
                                // decrypt, like startEdit (§113).
                                val decoded = peerKey?.let {
                                    app.chat.decryptEnvelope(message, it)
                                }
                                val body = editMap[message.id]?.body
                                    ?: decoded?.body
                                if (body != null && com.tuxunchat.android.data.RecalledTextsLogic.canCapture(
                                        message.msgType == com.tuxunchat.android.data.MessageRow.TYPE_TEXT,
                                        decoded,
                                        message.burnSeconds,
                                        false
                                    )
                                ) {
                                    app.recalledTexts.save(message.id, body)
                                }
                                app.haptics.perform(HapticLevel.L2)
                            }
                        }
                    },
                    onPatAvatar = { targetId, targetName ->
                        app.haptics.perform(HapticLevel.L2)
                        scope.launch {
                            // §29.3: snapshot the target's current
                            // suffix into the pat envelope.
                            val suffix = if (targetId == myProfile.id) {
                                myProfile.shownPatSuffix
                            } else {
                                peer?.shownPatSuffix
                            }
                            // §76.5: the target's verb rides along
                            // with the suffix snapshot.
                            val verb = if (targetId == myProfile.id) {
                                myProfile.shownPatVerb
                            } else {
                                peer?.shownPatVerb
                            }
                            app.chat.sendPat(
                                peerId,
                                myProfile.shownName,
                                targetName,
                                targetId,
                                suffix,
                                verb
                            )
                        }
                    },
                    onAddSticker = { message ->
                        scope.launch {
                            val key = peerKey
                            val bytes = if (key != null) {
                                app.chat.imagePlainBytes(message, key)
                            } else {
                                null
                            }
                            if (bytes != null && app.stickers.add(bytes) != null) {
                                app.haptics.perform(HapticLevel.L2)
                                snackbar.showSnackbar(stickerAddedText)
                            } else {
                                app.haptics.perform(HapticLevel.L4)
                                snackbar.showSnackbar(stickerFailedText)
                            }
                        }
                    },
                    onOpenCardProfile = onOpenCardProfile,
                    onRemind = { message -> remindTarget = message },
                    onOpenTemp = { roomId -> onOpenTempRoom(roomId) },
                    onAuthorizeKeyGate = { authorizeKeyGate() },
                    selfProfile = myProfile,
                    onQuoteMissing = {
                        app.haptics.perform(HapticLevel.L4)
                        scope.launch { snackbar.showSnackbar(quoteMissingSnackText) }
                    },
                    jumpMessageId = jumpTarget
                        ?.takeIf { !it.isGroup && it.conversationId == peerId }
                        ?.messageId,
                    onJumpHandled = {
                        jumpTarget?.let {
                            com.tuxunchat.android.data.ChatJumpBus.consume(it)
                        }
                    },
                    onOpenLocationView = onOpenLocationView,
                    shareStates = shareStates,
                    agreedShareIds = agreedShareIds,
                    onAgreeShare = { requestId ->
                        agreedShareIds = agreedShareIds + requestId
                        onOpenShareRisk(peerId, requestId)
                    },
                    onResendShare = {
                        scope.launch { app.chat.sendShareReq(peerId) }
                    },
                    onRefuseShare = { requestId ->
                        scope.launch { app.chat.sendShareRej(peerId, requestId) }
                    },
                    transferStates = transferStates,
                    claimingTransferIds = claimingTransferIds,
                    claimErrorByTransfer = claimErrorByTransfer,
                    onClaimTransfer = { transferId ->
                        claimTransfer(transferId)
                    },
                    onRetryTransferStatus = { transferId ->
                        retryTransferStatus(transferId)
                    },
                    onRecallTransfer = { transferId ->
                        recallError = null
                        recallTransferId = transferId
                    },
                    onOpenWallet = onOpenWallet,
                    packetStates = packetStates,
                    onOpenPacket = { packetId ->
                        openPacketId = packetId
                    },
                    // §110: message pinning — the key is DraftLogic's
                    // peer: shape, shared with drafts.
                    convKey = com.tuxunchat.android.data.DraftLogic.peerKey(peerId),
                    pins = app.pinnedMessages.pins.collectAsState().value[
                        com.tuxunchat.android.data.DraftLogic.peerKey(peerId)
                    ] ?: emptyList(),
                    onPinEntry = { entry ->
                        app.pinnedMessages.pin(
                            com.tuxunchat.android.data.DraftLogic.peerKey(peerId), entry
                        )
                    },
                    onUnpinEntry = { id ->
                        app.pinnedMessages.unpin(
                            com.tuxunchat.android.data.DraftLogic.peerKey(peerId), id
                        )
                    },
                    onPruneRecalled = { recalledIds ->
                        app.pinnedMessages.prune(
                            com.tuxunchat.android.data.DraftLogic.peerKey(peerId), recalledIds
                        )
                    },
                    // §113: message editing — the folded edit map
                    // and edit-row ids from the decrypt pass, and
                    // the action that opens edit mode.
                    editMap = editMap,
                    editRowIds = editRowIds,
                    onEdit = { message -> startEdit(message) },
                    // §116: recalled-text snapshots by message id,
                    // and the action that fills the input with one.
                    reeditTexts = app.recalledTexts.texts.collectAsState().value,
                    onReedit = { message -> reeditMessage(message) },
                    // §118.1: the unclaimed-transfer jump target +
                    // the centred-row ids for separator compaction.
                    pendingTransferMessageId = pendingTransferMessageId,
                    centeredIds = centeredIds
                )
            }
        }
    }

    // §121.12: the recall confirm — restates the amount and the
    // counterparty, so a stray tap never pulls money back.
    recallTransferId?.let { transferId ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { if (!recalling) recallTransferId = null },
            title = {
                Text(
                    stringResource(
                        com.tuxunchat.android.R.string.tcpay_recall_title
                    )
                )
            },
            text = {
                Column {
                    Text(
                        stringResource(
                            com.tuxunchat.android.R.string.tcpay_recall_body
                        )
                    )
                    val amount = recallTransferAmount
                    if (amount != null) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            stringResource(
                                com.tuxunchat.android.R.string.tcpay_card_coins,
                                amount
                            ),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            stringResource(
                                com.tuxunchat.android.R.string.tcpay_card_to,
                                peer?.shownName ?: ""
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (recallError != null) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            stringResource(
                                com.tuxunchat.android.ui.tcpay.tcpayFailureText(
                                    recallError!!
                                )
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = { recallTransfer(transferId) },
                    enabled = !recalling
                ) {
                    Text(
                        stringResource(
                            com.tuxunchat.android.R.string.tcpay_recall_button
                        )
                    )
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = { recallTransferId = null },
                    enabled = !recalling
                ) {
                    Text(
                        stringResource(
                            com.tuxunchat.android.R.string.common_cancel
                        )
                    )
                }
            }
        )
    }

    // §86.4: the packet claim sheet — the sender is my chat peer,
    // so the sheet resolves the name itself from the server state.
    // §121.10: the password flag comes from the decoded card
    // (envelope `ppw`) — the server detail does not carry it.
    val openPacketHasPassword = remember(openPacketId) {
        val id = openPacketId ?: return@remember false
        val key = peerKey ?: return@remember false
        messages.firstNotNullOfOrNull { message ->
            val decoded = app.chat.decryptEnvelope(message, key)
            if (decoded?.isPacket == true && decoded.packetId == id) {
                decoded.packetPassword == true
            } else {
                null
            }
        } ?: false
    }
    openPacketId?.let { packetId ->
        com.tuxunchat.android.ui.tcpay.PacketSheet(
            app = app,
            packetId = packetId,
            senderName = null,
            senderAvatarPath = null,
            senderUsername = null,
            hasPassword = openPacketHasPassword,
            onDismiss = { openPacketId = null },
            onOpenDetail = onOpenPacketDetail
        )
    }

    // §75.8: the missing-my-key recovery prompt — first the
    // explanation with its three entries, then the shared
    // restore dialog (type/paste) or the scanner (scan/album).
    if (showRecoveryPrompt) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showRecoveryPrompt = false },
            title = {
                Text(stringResource(
                    com.tuxunchat.android.R.string.recover_prompt_title
                ))
            },
            text = {
                Text(stringResource(
                    com.tuxunchat.android.R.string.recover_prompt_body
                ))
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    showRecoveryPrompt = false
                    showRecoveryRestore = true
                }) {
                    Text(stringResource(
                        com.tuxunchat.android.R.string.restore_submit
                    ))
                }
            },
            dismissButton = {
                Row {
                    androidx.compose.material3.TextButton(onClick = {
                        showRecoveryPrompt = false
                        recoveryScanning = true
                    }) {
                        Text(stringResource(
                            com.tuxunchat.android.R.string.recover_prompt_scan
                        ))
                    }
                    androidx.compose.material3.TextButton(
                        onClick = { showRecoveryPrompt = false }
                    ) {
                        Text(stringResource(
                            com.tuxunchat.android.R.string.recover_prompt_later
                        ))
                    }
                }
            }
        )
    }
    if (showRecoveryRestore) {
        com.tuxunchat.android.ui.me.CodeRestoreDialog(
            app = app,
            profile = myProfile,
            onDismiss = { showRecoveryRestore = false },
            onScanRequest = {
                showRecoveryRestore = false
                recoveryScanning = true
            },
            onResult = { result ->
                showRecoveryRestore = false
                val message = when (result) {
                    com.tuxunchat.android.data.AuthRepository
                        .CodeRestoreResult.RestoredCurrent ->
                        com.tuxunchat.android.R.string.restore_done_current
                    com.tuxunchat.android.data.AuthRepository
                        .CodeRestoreResult.RestoredArchived ->
                        com.tuxunchat.android.R.string.restore_done_archived
                    com.tuxunchat.android.data.AuthRepository
                        .CodeRestoreResult.AlreadyHeld ->
                        com.tuxunchat.android.R.string.restore_done_held
                    com.tuxunchat.android.data.AuthRepository
                        .CodeRestoreResult.WrongCode ->
                        com.tuxunchat.android.R.string.restore_wrong
                }
                scope.launch {
                    snackbar.showSnackbar(
                        com.tuxunchat.android.util.Str.get(message)
                    )
                }
            }
        )
    }
    if (recoveryScanning) {
        com.tuxunchat.android.ui.common.CodeScannerScreen(
            app = app,
            title = stringResource(
                com.tuxunchat.android.R.string.restore_title
            ),
            onBack = { recoveryScanning = false },
            onDecoded = { content ->
                recoveryScanning = false
                val scanned =
                    com.tuxunchat.android.util.KeyQrContent.parseCode(content)
                scope.launch {
                    val message = if (scanned == null) {
                        com.tuxunchat.android.R.string.auth_login_qr_not_key
                    } else {
                        when (app.auth.restoreWithCode(myProfile, scanned)) {
                            com.tuxunchat.android.data.AuthRepository
                                .CodeRestoreResult.RestoredCurrent ->
                                com.tuxunchat.android.R.string
                                    .restore_done_current
                            com.tuxunchat.android.data.AuthRepository
                                .CodeRestoreResult.RestoredArchived ->
                                com.tuxunchat.android.R.string
                                    .restore_done_archived
                            com.tuxunchat.android.data.AuthRepository
                                .CodeRestoreResult.AlreadyHeld ->
                                com.tuxunchat.android.R.string.restore_done_held
                            com.tuxunchat.android.data.AuthRepository
                                .CodeRestoreResult.WrongCode ->
                                com.tuxunchat.android.R.string.restore_wrong
                        }
                    }
                    snackbar.showSnackbar(
                        com.tuxunchat.android.util.Str.get(message)
                    )
                }
            }
        )
    }

    if (cardPickerOpen) {
        // Contact-card picker (§17.6): tap a friend to send their card.
        // §59.9: searchable, pinyin-aware like every other picker.
        var cardQuery by remember { mutableStateOf("") }
        val shownCardFriends = remember(cardFriends, cardQuery) {
            if (cardQuery.isBlank()) {
                cardFriends
            } else {
                cardFriends.filter { friend ->
                    com.tuxunchat.android.util.Pinyin.matches(
                        cardQuery, app.displayProfile(friend).shownName
                    ) || friend.username.contains(cardQuery.trim(), ignoreCase = true) ||
                        friend.shownTChatId.contains(cardQuery.trim(), ignoreCase = true)
                }
            }
        }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { cardPickerOpen = false },
            title = {
                Text(
                    androidx.compose.ui.res.stringResource(
                        com.tuxunchat.android.R.string.chat_card_picker_title
                    )
                )
            },
            text = {
                Column {
                androidx.compose.material3.OutlinedTextField(
                    value = cardQuery,
                    onValueChange = { cardQuery = it },
                    label = {
                        Text(
                            androidx.compose.ui.res.stringResource(
                                com.tuxunchat.android.R.string.picker_search_hint
                            )
                        )
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                )
                androidx.compose.foundation.lazy.LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 400.dp)
                ) {
                    // Audit U9: an empty friend list showed a blank
                    // dialog; say so in words.
                    if (shownCardFriends.isEmpty()) {
                        item {
                            Text(
                                androidx.compose.ui.res.stringResource(
                                    com.tuxunchat.android.R.string.picker_no_friends
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 12.dp)
                            )
                        }
                    }
                    items(shownCardFriends, key = { it.id }) { friend ->
                        androidx.compose.material3.ListItem(
                            headlineContent = {
                                Text(app.displayProfile(friend).shownName)
                            },
                            supportingContent = { Text(friend.username) },
                            leadingContent = {
                                AvatarBlock(
                                    displayName = friend.shownName,
                                    username = friend.username,
                                    size = 40,
                                    avatarPath = friend.avatarPath
                                )
                            },
                            modifier = Modifier.combinedClickable(
                                onClick = {
                                    cardPickerOpen = false
                                    sendContactCard(friend)
                                }
                            )
                        )
                    }
                }
                }
            },
            confirmButton = {},
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = { cardPickerOpen = false }
                ) {
                    Text(
                        androidx.compose.ui.res.stringResource(
                            com.tuxunchat.android.R.string.common_cancel
                        )
                    )
                }
            }
        )
    }

    if (pendingBigSend != null) {
        // §59.19②: the >10 MB warning — size + the 7-day rule,
        // continue or cancel, nothing sent yet.
        val sizeLabel = com.tuxunchat.android.util.ByteSize.label(pendingBigSize.toLong())
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pendingBigSend = null },
            title = {
                Text(
                    androidx.compose.ui.res.stringResource(
                        com.tuxunchat.android.R.string.media_big_title
                    )
                )
            },
            text = {
                Text(
                    androidx.compose.ui.res.stringResource(
                        com.tuxunchat.android.R.string.media_big_body, sizeLabel
                    )
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        val action = pendingBigSend
                        pendingBigSend = null
                        action?.invoke()
                    }
                ) {
                    Text(
                        androidx.compose.ui.res.stringResource(
                            com.tuxunchat.android.R.string.media_big_send
                        )
                    )
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = { pendingBigSend = null }
                ) {
                    Text(
                        androidx.compose.ui.res.stringResource(
                            com.tuxunchat.android.R.string.common_cancel
                        )
                    )
                }
            }
        )
    }

    if (burnSheetOpen) {
        // §59.16: the burn-timer presets (off … 30 days).
        val presets = listOf(0, 5, 10, 30, 60, 3600, 86400, 604800, 2592000)
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { burnSheetOpen = false },
            title = {
                Text(
                    androidx.compose.ui.res.stringResource(
                        com.tuxunchat.android.R.string.burn_title
                    )
                )
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState())
                ) {
                    Text(
                        androidx.compose.ui.res.stringResource(
                            com.tuxunchat.android.R.string.burn_explain
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                    for (seconds in presets) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .combinedClickable(
                                    onClick = {
                                        burnSheetOpen = false
                                        scope.launch {
                                            // §74.1 F1 (closes §72 留帳②）:
                                            // the optimistic assignment
                                            // used to discard this
                                            // Boolean — a failed burn
                                            // change looked applied.
                                            // Same shape as the group
                                            // side (§72 F8): apply only
                                            // on success, say so on
                                            // failure.
                                            val ok = app.chat.setConvBurn(
                                                peerId, seconds, myProfile.shownName
                                            )
                                            if (ok) {
                                                burnSecs = seconds
                                            } else {
                                                snackbar.showSnackbar(
                                                    burnSetFailedText
                                                )
                                            }
                                        }
                                    }
                                )
                                .padding(vertical = 10.dp)
                        ) {
                            Text(
                                if (seconds == 0) {
                                    androidx.compose.ui.res.stringResource(
                                        com.tuxunchat.android.R.string.burn_off
                                    )
                                } else {
                                    burnDurationLabel(seconds)
                                },
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.weight(1f)
                            )
                            if (burnSecs == seconds) {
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
                androidx.compose.material3.TextButton(
                    onClick = { burnSheetOpen = false }
                ) {
                    Text(
                        androidx.compose.ui.res.stringResource(
                            com.tuxunchat.android.R.string.common_cancel
                        )
                    )
                }
            }
        )
    }

    if (remindTarget != null) {
        // §59.10: when should this message call me back?
        val target = remindTarget!!
        var customOpen by remember { mutableStateOf(false) }
        fun scheduleReminder(dueMs: Long) {
            val reminder = com.tuxunchat.android.data.MessageReminder(
                id = java.util.UUID.randomUUID().toString(),
                peerId = peerId,
                groupId = null,
                messageId = target.id,
                senderName = if (target.isMine(myProfile.id)) {
                    myProfile.shownName
                } else {
                    peerDisplay?.shownName
                        ?: com.tuxunchat.android.data.DisplayNames.UNKNOWN
                },
                fireAtMs = dueMs,
                createdMs = System.currentTimeMillis(),
                ownerId = myProfile.id
            )
            app.reminders.add(reminder)
            com.tuxunchat.android.data.ReminderScheduler.schedule(context, reminder)
            remindTarget = null
            app.haptics.perform(HapticLevel.L2)
            scope.launch {
                snackbar.showSnackbar(
                    context.getString(
                        com.tuxunchat.android.R.string.reminder_set
                    )
                )
            }
        }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { remindTarget = null },
            title = {
                Text(
                    androidx.compose.ui.res.stringResource(
                        com.tuxunchat.android.R.string.reminder_title
                    )
                )
            },
            text = {
                Column {
                    Text(
                        androidx.compose.ui.res.stringResource(
                            com.tuxunchat.android.R.string.reminder_about_time
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                    for ((label, due) in listOf(
                        androidx.compose.ui.res.stringResource(
                            com.tuxunchat.android.R.string.reminder_in_hour
                        ) to System.currentTimeMillis() +
                            com.tuxunchat.android.data.ReminderLogic.ONE_HOUR_MS,
                        androidx.compose.ui.res.stringResource(
                            com.tuxunchat.android.R.string.reminder_tomorrow
                        ) to com.tuxunchat.android.data.ReminderLogic.tomorrowMs(
                            System.currentTimeMillis()
                        )
                    )) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .combinedClickable(
                                    onClick = { scheduleReminder(due) }
                                )
                                .padding(vertical = 12.dp)
                        ) {
                            Text(label, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .combinedClickable(onClick = { customOpen = true })
                            .padding(vertical = 12.dp)
                    ) {
                        Text(
                            androidx.compose.ui.res.stringResource(
                                com.tuxunchat.android.R.string.reminder_custom
                            ),
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = { remindTarget = null }
                ) {
                    Text(
                        androidx.compose.ui.res.stringResource(
                            com.tuxunchat.android.R.string.common_cancel
                        )
                    )
                }
            }
        )
        if (customOpen) {
            val dateState = androidx.compose.material3.rememberDatePickerState(
                initialSelectedDateMillis = System.currentTimeMillis() +
                    com.tuxunchat.android.data.ReminderLogic.ONE_HOUR_MS
            )
            androidx.compose.material3.DatePickerDialog(
                onDismissRequest = { customOpen = false },
                confirmButton = {
                    androidx.compose.material3.TextButton(
                        onClick = {
                            val dayMs = dateState.selectedDateMillis
                            customOpen = false
                            if (dayMs != null) {
                                // Custom = that day at the current
                                // time of day (kept simple, stated
                                // in the picker copy).
                                val now = System.currentTimeMillis()
                                val timeOfDay = now % 86_400_000L
                                val due = dayMs + timeOfDay
                                scheduleReminder(
                                    if (due <= now) {
                                        now +
                                            com.tuxunchat.android.data.ReminderLogic
                                                .ONE_HOUR_MS
                                    } else {
                                        due
                                    }
                                )
                            }
                        }
                    ) {
                        Text(
                            androidx.compose.ui.res.stringResource(
                                com.tuxunchat.android.R.string.common_confirm
                            )
                        )
                    }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(
                        onClick = { customOpen = false }
                    ) {
                        Text(
                            androidx.compose.ui.res.stringResource(
                                com.tuxunchat.android.R.string.common_cancel
                            )
                        )
                    }
                }
            ) {
                androidx.compose.material3.DatePicker(state = dateState)
            }
        }
    }

    if (confirmMultiDelete) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmMultiDelete = false },
            title = { Text(androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_delete_selected_title)) },
            text = {
                Text(androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_delete_selected_body, selectedIds.size))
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
                ) {
                    Text(
                        androidx.compose.ui.res.stringResource(
                            com.tuxunchat.android.R.string.common_delete
                        )
                    )
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = { confirmMultiDelete = false }
                ) {
                    Text(
                        androidx.compose.ui.res.stringResource(
                            com.tuxunchat.android.R.string.common_cancel
                        )
                    )
                }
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
    selectableIds: Set<String>,
    onToggleSelect: (LocalMessage) -> Unit,
    onMultiSelect: (LocalMessage) -> Unit,
    onOpenVideo: () -> Unit,
    onRetry: (LocalMessage) -> Unit,
    onDelete: (LocalMessage) -> Unit,
    onOpenImage: () -> Unit,
    onQuote: (com.tuxunchat.android.data.QuoteData) -> Unit,
    onForward: (LocalMessage) -> Unit,
    onFavorite: (LocalMessage) -> Unit,
    onRecall: (LocalMessage) -> Unit,
    onPatAvatar: (targetId: String, targetName: String) -> Unit,
    onAddSticker: (LocalMessage) -> Unit,
    onOpenCardProfile: (String) -> Unit,
    onRemind: (LocalMessage) -> Unit = {},
    onOpenTemp: (String) -> Unit = {},
    onAuthorizeKeyGate: () -> Unit = {},
    selfProfile: Profile? = null,
    onQuoteMissing: () -> Unit,
    jumpMessageId: String? = null,
    onJumpHandled: () -> Unit = {},
    // §76.6: tap on a location bubble opens the in-app map page.
    onOpenLocationView: () -> Unit = {},
    // §79: share-card states + the card's two actions.
    shareStates: Map<String, com.tuxunchat.android.data.ShareLogic.State> = emptyMap(),
    // §109: ids this device already agreed to + the resend
    // action (new params before the lambda params —
    // trailing-lambda rule).
    agreedShareIds: Set<String> = emptySet(),
    onResendShare: (String) -> Unit = {},
    onAgreeShare: (String) -> Unit = {},
    onRefuseShare: (String) -> Unit = {},
    // §85.3: transfer-card states by transfer id + the card's actions.
    transferStates: Map<String, com.tuxunchat.android.data.TcpayRepository.TransferState> = emptyMap(),
    claimingTransferIds: Set<String> = emptySet(),
    claimErrorByTransfer: Map<String, com.tuxunchat.android.data.TcpayRepository.Failure> = emptyMap(),
    onClaimTransfer: (String) -> Unit = {},
    onRetryTransferStatus: (String) -> Unit = {},
    // §121.12: recall my own pending transfer.
    onRecallTransfer: (String) -> Unit = {},
    onOpenWallet: () -> Unit = {},
    // §86.4: packet-card states by packet id + tap opens the sheet.
    packetStates: Map<String, com.tuxunchat.android.data.TcpayRepository.PacketState> = emptyMap(),
    onOpenPacket: (String) -> Unit = {},
    // §112.1: tapping a merged-forward card opens its record
    // detail (the host screen owns the decrypt + loader).
    onOpenMergedRecord: (LocalMessage) -> Unit = {},
    // §110: message pinning — the conversation key (from the host
    // screen, never re-derived here), the pins for this conversation,
    // and the store actions. All call sites use named arguments, so
    // appending here cannot rebind a trailing lambda.
    convKey: String = "",
    pins: List<com.tuxunchat.android.data.PinnedEntry> = emptyList(),
    onPinEntry: (com.tuxunchat.android.data.PinnedEntry) -> Unit = {},
    onUnpinEntry: (String) -> Unit = {},
    onPruneRecalled: (Set<String>) -> Unit = {},
    // §113: message editing — the host screen's folded edit map
    // (target id -> replacement text) and edit-row ids, plus the
    // action that opens edit mode for a row. New params before the
    // lambda params (trailing-lambda rule).
    editMap: Map<String, com.tuxunchat.android.data.MessageEditLogic.EditedBody> = emptyMap(),
    editRowIds: Set<String> = emptySet(),
    onEdit: (LocalMessage) -> Unit = {},
    // §116: re-editing after a recall — the host screen's
    // recalled-text snapshots by message id, plus the action that
    // fills the input with one. New params before the lambda
    // params (trailing-lambda rule).
    reeditTexts: Map<String, String> = emptyMap(),
    // §118.1: the ^ button's target (the newest unclaimed
    // transfer, null when there is none) and the centred-row ids
    // for separator compaction — both before the last lambda.
    pendingTransferMessageId: String? = null,
    centeredIds: Set<String> = emptySet(),
    // §126.1: whether the conversation's burn timer is on — the
    // session has no multi-select entry while it is (§112.5⑥).
    // A value param before the last lambda (trailing-lambda rule).
    burnSessionActive: Boolean = false,
    onReedit: (LocalMessage) -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    // §108: text selection state — at most one message selecting
    // at a time; null means no selection anywhere. Driven by the
    // bubbles' onTextSelectionChange; a collapsed range clears it.
    var textSelection by remember {
        mutableStateOf<com.tuxunchat.android.ui.chats.MessageTextSelection?>(null)
    }
    fun dismissTextSelection() {
        textSelection = null
    }
    // §108: the Back key exits selection (multi-select has its own
    // BackHandler in the host screen; the two modes are mutually
    // exclusive, so they never fight over the key).
    androidx.activity.compose.BackHandler(enabled = textSelection != null) {
        textSelection = null
    }
    // §74.7: the host collects the own-bubble colour once and
    // hands the resolved paint down — bubbles never subscribe
    // individually.
    val bubbleColorId by app.settings.ownBubbleColor.collectAsState(
        initial = com.tuxunchat.android.util.OwnBubbleColors.THEME_ID
    )
    val ownBubblePaint =
        com.tuxunchat.android.util.rememberOwnBubblePaint(bubbleColorId)
    val timeLabels = com.tuxunchat.android.ui.common.rememberTimeLabels()
    // §113: edit rows never enter the timeline — the fold shows
    // the new text on the target row itself.
    val timeline = remember(messages, editRowIds) {
        ChatLogic.buildTimeline(
            messages.filter { it.id !in editRowIds },
            ZoneId.systemDefault(), System.currentTimeMillis(), timeLabels
        )
    }
    // §118.1: the display order (newest first) — the separator
    // rule and the jump target both index into this list.
    val reversedTimeline = timeline.asReversed()
    // §118.1: centred rows stacked next to another centred row
    // render their system lines compact (the blank-band fix).
    val compactCenteredIds = remember(reversedTimeline, centeredIds) {
        fun isCentered(other: ChatLogic.TimelineItem?): Boolean = when (other) {
            is ChatLogic.TimelineItem.Separator -> true
            is ChatLogic.TimelineItem.Entry -> other.message.id in centeredIds
            else -> false
        }
        reversedTimeline.mapIndexedNotNull { index, item ->
            val entry = item as? ChatLogic.TimelineItem.Entry
                ?: return@mapIndexedNotNull null
            if (entry.message.id !in centeredIds) return@mapIndexedNotNull null
            if (isCentered(reversedTimeline.getOrNull(index - 1)) ||
                isCentered(reversedTimeline.getOrNull(index + 1))
            ) {
                entry.message.id
            } else {
                null
            }
        }.toSet()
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

    // §110: pinned bar + list sheet state.
    var showPinList by remember { mutableStateOf(false) }
    val pinnedIds = remember(pins) { pins.map { it.messageId }.toSet() }
    // §110: a recalled pin unpins itself — the only prune path
    // (recall success and peer recalls both land here through the
    // messages flow; absence from the timeline never prunes).
    LaunchedEffect(messages) {
        val recalled = messages.filter { it.isRecalled }.map { it.id }.toSet()
        if (recalled.isNotEmpty()) onPruneRecalled(recalled)
    }
    // §110: the sheet closes itself once its last pin is gone.
    LaunchedEffect(pins.isEmpty()) {
        if (pins.isEmpty()) showPinList = false
    }

    // §55.3 F8: my own newest message always lands in view — even
    // when I hit send while scrolled up reading history. The first
    // composition only records the id (the list opens at the bottom
    // anyway, and a history jump must not be fought); arrivals from
    // the peer never yank the list.
    val newestEntry = timeline
        .filterIsInstance<ChatLogic.TimelineItem.Entry>().lastOrNull()
    var lastNewestId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(newestEntry?.message?.id) {
        val entry = newestEntry ?: return@LaunchedEffect
        val previous = lastNewestId
        lastNewestId = entry.message.id
        if (previous != null && previous != entry.message.id &&
            entry.message.senderId == myId
        ) {
            listState.scrollToItem(0)
        }
    }

    /** Scrolls to [messageId] and pulses it; false when absent. */
    fun locateMessage(messageId: String): Boolean {
        val reversed = timeline.asReversed()
        val index = reversed.indexOfFirst {
            it is ChatLogic.TimelineItem.Entry && it.message.id == messageId
        }
        if (index < 0) return false
        scope.launch {
            listState.animateScrollToItem(index)
            highlightId = messageId
            kotlinx.coroutines.delay(1200)
            if (highlightId == messageId) highlightId = null
        }
        return true
    }

    // Tap on a quote block: scroll to the original and pulse it, or
    // say plainly that it is not on this device (§12.2).
    fun locateQuote(quotedId: String) {
        if (!locateMessage(quotedId)) onQuoteMissing()
    }

    // §29.2: a jump handed over from the chat-history pages. Try as
    // soon as the timeline can contain the target; if it never
    // shows up (deleted on this device), say so once and settle.
    var jumpSettled by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(jumpMessageId, timeline) {
        val target = jumpMessageId ?: return@LaunchedEffect
        if (jumpSettled == target) return@LaunchedEffect
        if (timeline.isNotEmpty() && locateMessage(target)) {
            jumpSettled = target
            onJumpHandled()
        }
    }
    // §115: a settled jump must not block a repeat jump to the
    // same message — a reminder fired while this chat is already
    // open re-sends the same id through the bus (the group list
    // got this reset in §110; the 1:1 list was missed).
    LaunchedEffect(jumpMessageId) {
        if (jumpMessageId == null) jumpSettled = null
    }
    LaunchedEffect(jumpMessageId) {
        val target = jumpMessageId ?: return@LaunchedEffect
        kotlinx.coroutines.delay(2000)
        if (jumpSettled != target) {
            jumpSettled = target
            onQuoteMissing()
            onJumpHandled()
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // §110: the pinned bar sits above the list, never inside it.
        if (pins.isNotEmpty()) {
            PinnedBar(
                pins = pins,
                onJump = { id ->
                    if (!locateMessage(id)) onQuoteMissing()
                },
                onOpenList = { showPinList = true },
                // §113: a pin taken before an edit shows the new
                // text (the bar's preview is a live override).
                editedPreviews = editMap.mapValues {
                    com.tuxunchat.android.data.TextEnvelope.summarizeText(it.value.body)
                }
            )
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
        LazyColumn(
            state = listState,
            reverseLayout = true,
            // §108: selection locks the scroll (WeChat), and a tap on
            // the list's empty area dismisses the selection — bubbles
            // eat their own taps first, so only empty space reaches here.
            userScrollEnabled = textSelection == null,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp)
            .clickable(
                enabled = textSelection != null,
                indication = null,
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
            ) { textSelection = null },
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        itemsIndexed(reversedTimeline, key = { _, item -> item.key }) { index, item ->
            when (item) {
                is ChatLogic.TimelineItem.Separator -> {
                    // §118.1: a separator next to another centred
                    // row (separator or system line) goes compact
                    // — three stacked pills no longer leave a
                    // ~100dp empty band between two cards.
                    fun isCentered(other: ChatLogic.TimelineItem?): Boolean =
                        when (other) {
                            is ChatLogic.TimelineItem.Separator -> true
                            is ChatLogic.TimelineItem.Entry ->
                                other.message.id in centeredIds
                            else -> false
                        }
                    val compact = isCentered(reversedTimeline.getOrNull(index - 1)) ||
                        isCentered(reversedTimeline.getOrNull(index + 1))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = if (compact) 2.dp else 8.dp),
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
                }
                // §58.1: only selectable rows grow a checkbox in
                // multi-select — system lines (recall placeholder,
                // pat, call log, friend notice), unsettled rows and
                // undecryptable text rows stay plain, so their ids
                // can never reach the batch actions.
                is ChatLogic.TimelineItem.Entry -> SelectableRow(
                    active = multiSelect && item.message.id in selectableIds,
                    selected = item.message.id in selectedIds,
                    onToggle = { onToggleSelect(item.message) }
                ) {
                    MessageBubble(
                        app = app,
                        message = item.message,
                        mine = item.message.isMine(myId),
                        ownBubblePaint = ownBubblePaint,
                        peer = peer,
                        peerKey = peerKey,
                        fresh = seen != null && item.message.isMine(myId) &&
                            item.message.id !in seen,
                        myName = myName,
                        myId = myId,
                        self = selfProfile,
                        highlighted = item.message.id == highlightId,
                        // §118.1: compact system lines when this
                        // row is stacked on another centred row.
                        compactSystemLine = item.message.id in compactCenteredIds,
                        // §126.1: the session timer state threads
                        // through to the bubble's multi-select gate.
                        burnSessionActive = burnSessionActive,
                        // §108: text selection wiring (one active
                        // selection per list, keyed by message id).
                        textSelection = textSelection?.takeIf {
                            it.messageId == item.message.id
                        }?.selection,
                        selectionActive = textSelection != null,
                        // §118.1: the menu-open arbitration reads
                        // the live selection, not a snapshot.
                        isTextSelectionActive = { textSelection != null },
                        multiSelect = multiSelect,
                        onTextSelectionChange = { range ->
                            textSelection = if (range.collapsed) {
                                null
                            } else {
                                com.tuxunchat.android.ui.chats.MessageTextSelection(
                                    item.message.id, range
                                )
                            }
                        },
                        onDismissTextSelection = { dismissTextSelection() },
                        onRetry = { onRetry(item.message) },
                        onDelete = { onDelete(item.message) },
                        onOpenImage = onOpenImage,
                        onQuote = onQuote,
                        onLocateQuote = { quotedId -> locateQuote(quotedId) },
                        onForward = onForward,
                        onFavorite = onFavorite,
                        onOpenVideo = onOpenVideo,
                        onOpenMergedRecord = onOpenMergedRecord,
                        onMultiSelect = onMultiSelect,
                        onRecall = onRecall,
                        // §110: message pinning.
                        isPinned = item.message.id in pinnedIds,
                        onPin = { entry -> onPinEntry(entry) },
                        onUnpin = { msg -> onUnpinEntry(msg.id) },
                        // §113: the folded edit for this row +
                        // the action that opens edit mode.
                        editedBody = editMap[item.message.id]?.body,
                        onEdit = onEdit,
                        // §116: this row's recalled-text snapshot
                        // + the action that fills the input with it.
                        reeditText = reeditTexts[item.message.id],
                        onReedit = { onReedit(item.message) },
                        onPatAvatar = onPatAvatar,
                        onAddSticker = onAddSticker,
                        onRemind = onRemind,
                        onOpenTemp = onOpenTemp,
                        onAuthorizeKeyGate = onAuthorizeKeyGate,
                        shareState = shareStates[item.message.id],
                        agreedByMe = agreedShareIds.contains(item.message.id),
                        onAgreeShare = onAgreeShare,
                        onResendShare = onResendShare,
                        onRefuseShare = onRefuseShare,
                        transferStates = transferStates,
                        claimingTransferIds = claimingTransferIds,
                        claimErrorByTransfer = claimErrorByTransfer,
                        onClaimTransfer = onClaimTransfer,
                        onRetryTransferStatus = onRetryTransferStatus,
                        onRecallTransfer = onRecallTransfer,
                        onOpenWallet = onOpenWallet,
                        packetStates = packetStates,
                        onOpenPacket = onOpenPacket,
                        onOpenCard = { card ->
                            onOpenCardProfile(card.userId)
                        },
                        onOpenLocation = { location ->
                            // §76.6: the in-app map page (this used
                            // to fire an external geo: intent at
                            // whatever app answered it).
                            com.tuxunchat.android.data.LocationViewBus.set(location)
                            onOpenLocationView()
                        }
                    )
                }
            }
        }
    }
    // §118.1: jump to the newest unclaimed transfer — a small
    // pill at the top-end of the list, reusing locateMessage
    // (smooth scroll + 1200 ms highlight, like the pinned bar).
    if (pendingTransferMessageId != null) {
        FilledTonalButton(
            onClick = { locateMessage(pendingTransferMessageId) },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 8.dp, end = 8.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Icon(
                Icons.Filled.KeyboardArrowUp,
                contentDescription = null,
                modifier = Modifier.size(16.dp)
            )
            Text(
                stringResource(com.tuxunchat.android.R.string.jump_transfer),
                style = MaterialTheme.typography.labelLarge
            )
        }
    }
    }
    // §110: the pinned-messages list sheet.
    if (showPinList) {
        PinnedListSheet(
            pins = pins,
            onDismiss = { showPinList = false },
            onJump = { id ->
                showPinList = false
                if (!locateMessage(id)) onQuoteMissing()
            },
            onUnpin = { id -> onUnpinEntry(id) },
            // §113: same live edited previews as the bar.
            editedPreviews = editMap.mapValues {
                com.tuxunchat.android.data.TextEnvelope.summarizeText(it.value.body)
            }
        )
    }
    }
}
