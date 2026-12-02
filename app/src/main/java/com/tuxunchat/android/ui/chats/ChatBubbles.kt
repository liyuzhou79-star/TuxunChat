package com.tuxunchat.android.ui.chats

import com.tuxunchat.android.util.ImageShrink
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material.icons.filled.BlurOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Timer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.HowToVote
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Mood
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.ScreenShare
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Redeem
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.BubbleState
import com.tuxunchat.android.data.ChatLogic
import com.tuxunchat.android.data.LocalMessage
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.ui.common.AvatarBlock
import kotlinx.coroutines.launch

/** Spring pop-in for freshly sent bubbles (design card §0/§3). */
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

/**
 * The quoted-message block inside a bubble (design card §12.2):
 * sender name plus a one-line summary on a deeper container; tapping
 * it asks the list to scroll to the original message.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun QuoteBlock(
    quote: com.tuxunchat.android.data.QuoteData,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = modifier.combinedClickable(onClick = onClick)
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            Text(
                quote.senderName,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                quote.summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
        }
    }
}

/** The honest little "转发" caption on forwarded messages (§12.3). */
@Composable
fun ForwardedCaption(modifier: Modifier = Modifier) {
    Text(
        androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_forwarded),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
    )
}

/** Human label for a burn duration (§59.16): seconds / minutes / hours / days. */
@Composable
fun burnDurationLabel(seconds: Int): String = when {
    seconds < 60 -> androidx.compose.ui.res.stringResource(
        com.tuxunchat.android.R.string.burn_label_seconds, seconds
    )
    seconds < 3600 -> androidx.compose.ui.res.stringResource(
        com.tuxunchat.android.R.string.burn_label_minutes, seconds / 60
    )
    seconds < 86400 -> androidx.compose.ui.res.stringResource(
        com.tuxunchat.android.R.string.burn_label_hours, seconds / 3600
    )
    else -> androidx.compose.ui.res.stringResource(
        com.tuxunchat.android.R.string.burn_label_days, seconds / 86400
    )
}

/** Which of the three pat-line shapes applies (§17.6); each call site decides with its own conditions. */
enum class PatVariant { SELF, YOU, OTHER }

/** The display text for a pat verb key (§76.5); unknown keys fall back to the default verb. */
@Composable
fun patVerbDisplay(key: String?): String =
    androidx.compose.ui.res.stringResource(
        when (com.tuxunchat.android.util.PatVerbLogic.normalize(key)) {
            "hug" -> com.tuxunchat.android.R.string.pat_verb_hug
            "poke" -> com.tuxunchat.android.R.string.pat_verb_poke
            "pinch" -> com.tuxunchat.android.R.string.pat_verb_pinch
            "look" -> com.tuxunchat.android.R.string.pat_verb_look
            else -> com.tuxunchat.android.R.string.pat_verb_pat
        }
    )

/**
 * The full pat line (§17.6/§29.3/§76.5). When the envelope carries
 * a verb snapshot (pv, 2.3.19+) the line is composed from the
 * generic formats with the snapshotted verb; without one the
 * historic strings render byte-for-byte as before. Older builds
 * receiving a pv envelope ignore the key and render their built-in
 * verb with the suffix intact — the documented fallback (§76.5).
 */
@Composable
fun patLineText(
    decoded: com.tuxunchat.android.data.TextEnvelope.Decoded,
    variant: PatVariant
): String {
    val from = decoded.patFrom ?: ""
    val to = decoded.patTo ?: ""
    val suffix = decoded.patSuffix?.trim()?.takeIf { it.isNotEmpty() }
    val verb = decoded.patVerb
    return if (verb != null) {
        val verbText = patVerbDisplay(verb)
        when (variant) {
            PatVariant.SELF ->
                if (suffix != null) {
                    androidx.compose.ui.res.stringResource(
                        com.tuxunchat.android.R.string.chat_pat2_self_suffix,
                        verbText, to, suffix
                    )
                } else {
                    androidx.compose.ui.res.stringResource(
                        com.tuxunchat.android.R.string.chat_pat2_self, verbText, to
                    )
                }
            PatVariant.YOU ->
                if (suffix != null) {
                    androidx.compose.ui.res.stringResource(
                        com.tuxunchat.android.R.string.chat_pat2_you_suffix,
                        from, verbText, suffix
                    )
                } else {
                    androidx.compose.ui.res.stringResource(
                        com.tuxunchat.android.R.string.chat_pat2_you, from, verbText
                    )
                }
            PatVariant.OTHER ->
                if (suffix != null) {
                    androidx.compose.ui.res.stringResource(
                        com.tuxunchat.android.R.string.chat_pat2_other_suffix,
                        from, verbText, to, suffix
                    )
                } else {
                    androidx.compose.ui.res.stringResource(
                        com.tuxunchat.android.R.string.chat_pat2_other,
                        from, verbText, to
                    )
                }
        }
    } else {
        when (variant) {
            PatVariant.SELF ->
                if (suffix != null) {
                    androidx.compose.ui.res.stringResource(
                        com.tuxunchat.android.R.string.chat_pat_self_suffix, to, suffix
                    )
                } else {
                    androidx.compose.ui.res.stringResource(
                        com.tuxunchat.android.R.string.chat_pat_self, to
                    )
                }
            PatVariant.YOU ->
                if (suffix != null) {
                    androidx.compose.ui.res.stringResource(
                        com.tuxunchat.android.R.string.chat_pat_you_suffix, from, suffix
                    )
                } else {
                    androidx.compose.ui.res.stringResource(
                        com.tuxunchat.android.R.string.chat_pat_you, from
                    )
                }
            PatVariant.OTHER ->
                if (suffix != null) {
                    androidx.compose.ui.res.stringResource(
                        com.tuxunchat.android.R.string.chat_pat_other_suffix,
                        from, to, suffix
                    )
                } else {
                    androidx.compose.ui.res.stringResource(
                        com.tuxunchat.android.R.string.chat_pat_other, from, to
                    )
                }
        }
    }
}

/** A centred system line in the message list: recalls, pats, call logs (§17.6/§18.16). */
@Composable
fun SystemLine(text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHighest
        ) {
            Text(
                text,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }
    }
}

/**
 * The screen-share request card (§79): renders the state
 * [com.tuxunchat.android.data.ShareLogic] derived for this
 * request. The peer's side, while PENDING, carries the Agree /
 * Refuse pair — Agree only opens the risk page; nothing is
 * captured from this card.
 */
@Composable
fun ShareRequestCard(
    mine: Boolean,
    state: com.tuxunchat.android.data.ShareLogic.State?,
    onAgree: () -> Unit,
    onRefuse: () -> Unit
) {
    val pending = state == com.tuxunchat.android.data.ShareLogic.State.PENDING
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        androidx.compose.material3.Card(
            colors = androidx.compose.material3.CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
            ),
            modifier = Modifier.fillMaxWidth(0.86f)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Filled.ScreenShare,
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        androidx.compose.ui.res.stringResource(
                            com.tuxunchat.android.R.string.share_card_title
                        ),
                        style = MaterialTheme.typography.titleSmall
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    androidx.compose.ui.res.stringResource(
                        if (mine) {
                            com.tuxunchat.android.R.string.share_card_ask_mine
                        } else {
                            com.tuxunchat.android.R.string.share_card_ask_other
                        }
                    ),
                    style = MaterialTheme.typography.bodyMedium
                )
                if (!mine && pending) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        androidx.compose.ui.res.stringResource(
                            com.tuxunchat.android.R.string.share_card_hint
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        androidx.compose.material3.Button(onClick = onAgree) {
                            Text(
                                androidx.compose.ui.res.stringResource(
                                    com.tuxunchat.android.R.string.share_card_agree
                                )
                            )
                        }
                        androidx.compose.material3.OutlinedButton(onClick = onRefuse) {
                            Text(
                                androidx.compose.ui.res.stringResource(
                                    com.tuxunchat.android.R.string.share_card_refuse
                                )
                            )
                        }
                    }
                } else {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        androidx.compose.ui.res.stringResource(
                            when (state) {
                                com.tuxunchat.android.data.ShareLogic.State.PENDING ->
                                    com.tuxunchat.android.R.string.share_card_waiting
                                com.tuxunchat.android.data.ShareLogic.State.REJECTED ->
                                    com.tuxunchat.android.R.string.share_state_rejected
                                com.tuxunchat.android.data.ShareLogic.State.EXPIRED ->
                                    com.tuxunchat.android.R.string.share_state_expired
                                com.tuxunchat.android.data.ShareLogic.State.SHARING ->
                                    com.tuxunchat.android.R.string.share_state_sharing
                                com.tuxunchat.android.data.ShareLogic.State.ENDED ->
                                    com.tuxunchat.android.R.string.share_state_ended
                                null -> com.tuxunchat.android.R.string.share_card_waiting
                            }
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/**
 * The key-gate authorization card (§75.6): sits in the timeline
 * where the peer's key change was observed. The button runs the
 * host's authorize flow (adopt the new key + re-share history);
 * while it runs, the card shows progress and cannot double-fire.
 */
@Composable
fun KeyGateCard(app: TuxunChatApp, onAuthorize: () -> Unit) {
    var working by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp, horizontal = 24.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(shape = RoundedCornerShape(24.dp)) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = androidx.compose.ui.res.stringResource(
                        com.tuxunchat.android.R.string.gate_card_title
                    ),
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    text = androidx.compose.ui.res.stringResource(
                        com.tuxunchat.android.R.string.gate_card_body
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = {
                        if (!working) {
                            working = true
                            app.haptics.perform(
                                com.tuxunchat.android.util.HapticLevel.L2
                            )
                            onAuthorize()
                        }
                    },
                    enabled = !working
                ) {
                    if (working) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                        Text(
                            text = androidx.compose.ui.res.stringResource(
                                com.tuxunchat.android.R.string.gate_working
                            ),
                            modifier = Modifier.padding(start = 8.dp)
                        )
                    } else {
                        Text(
                            androidx.compose.ui.res.stringResource(
                                com.tuxunchat.android.R.string.gate_authorize
                            )
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MessageBubble(
    app: TuxunChatApp,
    message: LocalMessage,
    mine: Boolean,
    peer: Profile?,
    peerKey: ByteArray?,
    /** §94.2: the voice-speed memory key for this conversation ("dm:<peerId>"). */
    conversationKey: String = "",
    fresh: Boolean,
    myName: String,
    myId: String = "",
    self: Profile? = null,
    highlighted: Boolean = false,
    onRetry: () -> Unit,
    onDelete: () -> Unit,
    onOpenImage: () -> Unit,
    onQuote: (com.tuxunchat.android.data.QuoteData) -> Unit = {},
    onLocateQuote: (String) -> Unit = {},
    onForward: (LocalMessage) -> Unit = {},
    onFavorite: (LocalMessage) -> Unit = {},
    onOpenVideo: () -> Unit = {},
    onMultiSelect: (LocalMessage) -> Unit = {},
    onRecall: (LocalMessage) -> Unit = {},
    onPatAvatar: (targetId: String, targetName: String) -> Unit = { _, _ -> },
    onAddSticker: (LocalMessage) -> Unit = {},
    onOpenCard: (com.tuxunchat.android.data.ContactCard) -> Unit = {},
    onOpenLocation: (com.tuxunchat.android.data.LocationData) -> Unit = {},
    onRemind: (LocalMessage) -> Unit = {},
    /** Temp rooms (§59.17): may the viewer's save button appear for this message's images. */
    imageSaveAllowed: Boolean = true,
    /**
     * Temp rooms (§59.17, §60 F6): the room is for things that
     * must not be kept — its long-press menu keeps local delete
     * and, since §74.8, quote (an in-room act that never leaves).
     * Copy (a real clipboard write), forward, favorite, recall,
     * remind and multi-select stay suppressed, whether or not
     * the host screen wired those callbacks.
     */
    tempRoom: Boolean = false,
    /** Temp-session invite capsule (§59.17): opens the room by id. */
    onOpenTemp: (String) -> Unit = {},
    /** §75.6: the key-gate card's authorize button (1:1 chats only). */
    onAuthorizeKeyGate: () -> Unit = {},
    /** §79: this row's share-card state when it is a share request (null otherwise). */
    shareState: com.tuxunchat.android.data.ShareLogic.State? = null,
    /** §79: the share card's Agree (opens the risk page) / Refuse actions. */
    onAgreeShare: (String) -> Unit = {},
    onRefuseShare: (String) -> Unit = {},
    /** §85.3: transfer-card states by transfer id (the TCPay cache — server reads). */
    transferStates: Map<String, com.tuxunchat.android.data.TcpayRepository.TransferState> = emptyMap(),
    /** §85.3: transfer ids whose claim RPC is in flight right now. */
    claimingTransferIds: Set<String> = emptySet(),
    /** §85.3: the last claim failure per transfer id, in plain-language classes. */
    claimErrorByTransfer: Map<String, com.tuxunchat.android.data.TcpayRepository.Failure> = emptyMap(),
    /** §85.3: claim this card's transfer / re-read its status / open the wallet. */
    onClaimTransfer: (String) -> Unit = {},
    onRetryTransferStatus: (String) -> Unit = {},
    onOpenWallet: () -> Unit = {},
    /** §86.4: packet-card states by packet id (the TCPay cache — server reads). */
    packetStates: Map<String, com.tuxunchat.android.data.TcpayRepository.PacketState> = emptyMap(),
    /** §86.4: tapping a packet card opens its claim sheet. */
    onOpenPacket: (String) -> Unit = {},
    /**
     * §74.7: the user's own-bubble colour paint, resolved by the
     * host screen from the setting + the theme in force. Null =
     * follow the theme (the pre-§74 look). Only ever applies to
     * my own bubbles; the peer's side is untouched.
     */
    ownBubblePaint: com.tuxunchat.android.util.OwnBubbleColors.Paint? = null
) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val bubbleScope = rememberCoroutineScope()
    var menuOpen by remember { mutableStateOf(false) }
    // Voice transcription (§18.3): the result lives only in memory.
    var transcript by remember(message.id) { mutableStateOf<String?>(null) }
    var transcribing by remember(message.id) { mutableStateOf(false) }
    // §94.4: only a real transcription result is copyable — the
    // "this phone can't transcribe" line is not.
    var transcriptCopyable by remember(message.id) { mutableStateOf(false) }
    // Translation (§59.6): same in-memory-only pattern.
    var translation by remember(message.id) { mutableStateOf<String?>(null) }
    var translating by remember(message.id) { mutableStateOf(false) }
    var translationShown by remember(message.id) { mutableStateOf(true) }
    val transcribeUnavailableText =
        androidx.compose.ui.res.stringResource(
            com.tuxunchat.android.R.string.chat_transcribe_unavailable
        )
    val transcribingText =
        androidx.compose.ui.res.stringResource(
            com.tuxunchat.android.R.string.chat_transcribing
        )
    val decoded: com.tuxunchat.android.data.TextEnvelope.Decoded? =
        if (!message.isImage() && !message.isVoice() && !message.isVideo() && peerKey != null) {
            remember(message.id, message.ciphertext, peerKey) {
                app.chat.decryptEnvelope(message, peerKey)
            }
        } else {
            null
        }
    val plain: String? = decoded?.body
    // Audit P11: the payload parses below used to re-run on every
    // recomposition of every visible bubble; they only depend on
    // the ciphertext (and the already-remembered decode).
    val forwarded = remember(message.id, message.ciphertext, decoded) {
        when {
            message.isVideo() ->
                app.messageCrypto.parseVideoPayload(message.ciphertext)?.forwarded == true
            message.isVoice() ->
                app.messageCrypto.parseVoicePayload(message.ciphertext)?.forwarded == true
            message.isImage() ->
                app.messageCrypto.parseImagePayload(message.ciphertext)?.forwarded == true
            else -> decoded?.forwarded == true
        }
    }
    // Quote/forward need a settled message whose content is readable;
    // media quote by fixed summaries, text needs a successful decode.
    // Favorites have no video kind (§13.1), so video is forward-only.
    // §60 F6: in a temp room nothing is actionable — see the
    // tempRoom parameter. Local delete below is not gated by this.
    // §74.8: quoting is the one action a room DOES allow — it is
    // an in-room act (the quote rides a room message to the same
    // peer and never leaves), so it gets its own gate; copy,
    // forward, favorite, recall and multi-select stay off.
    val actionable = !message.pending && !message.failed && !tempRoom
    val canQuote = actionable &&
        (message.isImage() || message.isVoice() || message.isVideo() || decoded != null)
    val canQuoteInRoom = tempRoom && !message.pending && !message.failed &&
        (message.isImage() || message.isVoice() || message.isVideo() || decoded != null)
    val canForward = actionable &&
        (message.isImage() || message.isVoice() || message.isVideo() || decoded != null) &&
        // §85.3: a transfer card is the claim credential — it never
        // leaves this conversation (the receiver check would refuse
        // a stranger anyway, but the sender side must not offer it).
        // §86.1: a packet card is the same kind of credential.
        decoded?.isTransfer != true &&
        decoded?.isPacket != true
    val canFavorite = actionable &&
        (message.isImage() || message.isVoice() || decoded != null) &&
        decoded?.isTransfer != true &&
        decoded?.isPacket != true

    val peerFallback = androidx.compose.ui.res.stringResource(
        com.tuxunchat.android.R.string.chat_peer_fallback
    )

    fun quoteData(): com.tuxunchat.android.data.QuoteData =
        com.tuxunchat.android.data.QuoteData(
            messageId = message.id,
            senderName = if (mine) myName else peer?.shownName ?: peerFallback,
            summary = com.tuxunchat.android.data.TextEnvelope.summarize(
                isVoice = message.isVoice(),
                isImage = message.isImage(),
                textBody = decoded?.body,
                isVideo = message.isVideo(),
                hasSpoiler = decoded?.hasSpoiler == true,
                // §85.3: quoting a transfer card quotes its kind
                // label, never the note.
                kind = decoded?.kind
            )
        )

    // ---- system lines (§17.6/§18.16): recall / pat / call log ----
    // §28.8: the friend-establishment notice is a local synthetic
    // row; it renders as a system line and never reaches the
    // decrypt/bubble paths below.
    if (message.isFriendNotice()) {
        SystemLine(
            androidx.compose.ui.res.stringResource(
                com.tuxunchat.android.R.string.chat_friend_notice
            )
        )
        return
    }
    if (message.isKeyGateCard()) {
        // §75.6: the authorization gate card — the peer appeared
        // under a never-seen key; their new-era rows stay frozen
        // until the user authorizes, which also re-shares this
        // conversation's history to the new key.
        KeyGateCard(app = app, onAuthorize = onAuthorizeKeyGate)
        return
    }
    if (message.isKeyRotationNotice()) {
        // §74.13: this device observed the peer's public key
        // change — one quiet line, so a stretch of undecryptable
        // history has a visible explanation in the timeline.
        SystemLine(
            androidx.compose.ui.res.stringResource(
                com.tuxunchat.android.R.string.chat_peer_key_changed
            )
        )
        return
    }
    if (message.isWipeNotice()) {
        // §59.14: the two-way-delete line. The peer's side carries
        // the owner's exact mandated wording; my own side mirrors
        // it in first person.
        SystemLine(
            if (mine) {
                androidx.compose.ui.res.stringResource(
                    com.tuxunchat.android.R.string.chat_wiped_by_me
                )
            } else {
                androidx.compose.ui.res.stringResource(
                    com.tuxunchat.android.R.string.chat_wiped_by_peer
                )
            }
        )
        return
    }
    if (decoded?.isTempInvite == true) {
        // §59.17: the invite is a notice line plus a capsule
        // button that jumps into the screenshot-blocked room.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SystemLine(
                androidx.compose.ui.res.stringResource(
                    com.tuxunchat.android.R.string.chat_temp_invite_line,
                    if (mine) myName else peer?.shownName ?: peerFallback
                )
            )
            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.primaryContainer,
                onClick = { onOpenTemp(decoded.body) }
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Icon(
                        Icons.Filled.Lock,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        androidx.compose.ui.res.stringResource(
                            com.tuxunchat.android.R.string.chat_temp_enter
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        }
        return
    }
    if (message.isRecalled) {
        // §59.15: the recaller's decoration parts (stored at
        // recall time) wrap the fact segment, which always
        // renders — in the viewer's language, from the viewer's
        // perspective. A legacy full-text note renders as-is;
        // no note at all keeps the historic strings.
        val noteParts = message.recallNote?.let {
            com.tuxunchat.android.data.RecallNoteLogic.splitStored(it)
        }
        when {
            noteParts != null -> SystemLine(
                (if (mine) {
                    androidx.compose.ui.res.stringResource(
                        com.tuxunchat.android.R.string.chat_recall_you
                    )
                } else {
                    peer?.shownName ?: peerFallback
                }) + " " + com.tuxunchat.android.data.RecallNoteLogic.render(
                    noteParts.first,
                    androidx.compose.ui.res.stringResource(
                        com.tuxunchat.android.R.string.chat_recall_fact
                    ),
                    noteParts.second
                )
            )
            message.recallNote != null -> SystemLine(message.recallNote)
            else -> SystemLine(
                if (mine) {
                    androidx.compose.ui.res.stringResource(
                        com.tuxunchat.android.R.string.chat_recalled_self
                    )
                } else {
                    androidx.compose.ui.res.stringResource(
                        com.tuxunchat.android.R.string.chat_recalled_other,
                        peer?.shownName ?: peerFallback
                    )
                }
            )
        }
        return
    }
    if (decoded?.isBurnSet == true) {
        val seconds = decoded.burnSeconds ?: 0
        SystemLine(
            if (seconds > 0) {
                androidx.compose.ui.res.stringResource(
                    com.tuxunchat.android.R.string.chat_burn_set_by,
                    decoded.burnFrom ?: "",
                    burnDurationLabel(seconds)
                )
            } else {
                androidx.compose.ui.res.stringResource(
                    com.tuxunchat.android.R.string.chat_burn_off_by,
                    decoded.burnFrom ?: ""
                )
            }
        )
        return
    }
    if (decoded?.isShareReq == true) {
        // §79: the screen-share request card. Its state comes from
        // ShareLogic over the whole conversation (the host screen
        // computes it); the card itself only renders and reports.
        ShareRequestCard(
            mine = mine,
            state = shareState,
            onAgree = { onAgreeShare(message.id) },
            onRefuse = { onRefuseShare(message.id) }
        )
        return
    }
    if (decoded?.isShareRej == true) {
        SystemLine(
            androidx.compose.ui.res.stringResource(
                if (mine) {
                    com.tuxunchat.android.R.string.share_line_rejected_mine
                } else {
                    com.tuxunchat.android.R.string.share_line_rejected_other
                }
            )
        )
        return
    }
    if (decoded?.isShareBegin == true) {
        SystemLine(
            androidx.compose.ui.res.stringResource(
                com.tuxunchat.android.R.string.share_line_begin
            )
        )
        return
    }
    if (decoded?.isShareEnd == true) {
        SystemLine(
            androidx.compose.ui.res.stringResource(
                com.tuxunchat.android.R.string.share_line_end
            )
        )
        return
    }
    if (decoded?.isTransfer == true) {
        // §85.3: the TCPay transfer card. Its state comes from the
        // host screen's server reads (the card itself only renders
        // and reports); the amount and note are envelope snapshots.
        val transferId = decoded.transferId
        TransferCard(
            mine = mine,
            senderName = if (mine) myName else peer?.shownName ?: peerFallback,
            receiverName = if (mine) peer?.shownName ?: peerFallback else myName,
            amount = decoded.transferAmount ?: 0L,
            note = decoded.transferNote,
            state = transferId?.let { transferStates[it] },
            claiming = transferId in claimingTransferIds,
            claimError = transferId?.let { claimErrorByTransfer[it] }?.let {
                androidx.compose.ui.res.stringResource(
                    com.tuxunchat.android.ui.tcpay.tcpayFailureText(it)
                )
            },
            onClaim = { transferId?.let { onClaimTransfer(it) } },
            onRetryStatus = { transferId?.let { onRetryTransferStatus(it) } },
            onOpenWallet = onOpenWallet
        )
        return
    }
    if (decoded?.isPacket == true) {
        // §86.4: the TCPay packet card. Its state comes from the
        // host screen's server reads; the kind, skin and blessing
        // are envelope snapshots. Tapping opens the claim sheet
        // (or the detail page for my own packet) — the card itself
        // never claims.
        val packetId = decoded.packetId
        PacketCard(
            mine = mine,
            senderName = if (mine) myName else peer?.shownName ?: peerFallback,
            kind = com.tuxunchat.android.data.TcpayLogic.packetKindOf(
                decoded.packetKind
            ),
            skin = if (decoded.isGift) {
                com.tuxunchat.android.data.TcpayLogic.GiftSkin.ofKey(
                    decoded.packetSkin
                )
            } else {
                null
            },
            blessing = decoded.packetBlessing,
            state = packetId?.let { packetStates[it] },
            onOpen = { packetId?.let { onOpenPacket(it) } }
        )
        return
    }
    if (decoded?.isPat == true) {
        // §29.3/§76.5: variant decided here, wording composed by
        // patLineText (verb snapshot when present, historic strings
        // when not).
        SystemLine(
            patLineText(
                decoded,
                when {
                    mine -> PatVariant.SELF
                    decoded.patTargetId != null && decoded.patTargetId == myId ->
                        PatVariant.YOU
                    else -> PatVariant.OTHER
                }
            )
        )
        return
    }
    if (decoded?.isCallLog == true) {
        SystemLine(
            when (decoded.body) {
                "ended" -> androidx.compose.ui.res.stringResource(
                    com.tuxunchat.android.R.string.chat_call_ended,
                    com.tuxunchat.android.util.VideoLimits
                        .durationLabel(decoded.callDurationSec ?: 0)
                )
                "missed" -> androidx.compose.ui.res.stringResource(
                    com.tuxunchat.android.R.string.chat_call_missed
                )
                "rejected" -> androidx.compose.ui.res.stringResource(
                    com.tuxunchat.android.R.string.chat_call_rejected
                )
                else -> androidx.compose.ui.res.stringResource(
                    com.tuxunchat.android.R.string.chat_call_cancelled
                )
            }
        )
        return
    }

    val bubbleShape = if (mine) {
        RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp)
    } else {
        RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 6.dp, bottomEnd = 20.dp)
    }
    // §74.7: my side takes the user's chosen paint when one is
    // set; body text colours follow it (the scheme's onSurface
    // would be unreadable on a deep-blue bubble in light mode).
    val ownPaint = if (mine) ownBubblePaint else null
    val bodyColor = ownPaint?.content ?: MaterialTheme.colorScheme.onSurface
    val bodyVariantColor = ownPaint?.content?.copy(alpha = 0.75f)
        ?: MaterialTheme.colorScheme.onSurfaceVariant
    val baseBubbleColor = if (mine) {
        ownPaint?.background ?: MaterialTheme.colorScheme.primaryContainer
    } else {
        // §28.3: incoming bubbles sit on the page ground, whose tone
        // now equals the old surfaceContainer — paint them with the
        // card tone so they stay a visible layer above the ground.
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val bubbleColor by androidx.compose.animation.animateColorAsState(
        targetValue = if (highlighted) {
            MaterialTheme.colorScheme.tertiaryContainer
        } else {
            baseBubbleColor
        },
        label = "bubbleHighlight"
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom
    ) {
        if (!mine && peer != null) {
            // Double-tapping the avatar pats that person (§17.6).
            Box(
                modifier = Modifier
                    .padding(end = 8.dp)
                    .combinedClickable(
                        onClick = {},
                        onDoubleClick = { onPatAvatar(peer.id, peer.shownName) }
                    )
            ) {
                AvatarBlock(
                    displayName = peer.shownName,
                    username = peer.username,
                    size = 32,
                    avatarPath = peer.avatarPath
                )
            }
        }
        if (mine) {
            SendStateMark(
                state = ChatLogic.bubbleState(message, message.senderId),
                onRetry = onRetry,
                modifier = Modifier.padding(end = 4.dp, bottom = 2.dp)
            )
        }
        PopIn(fresh = fresh && mine) {
            Box {
                Surface(
                    shape = bubbleShape,
                    // Stickers render borderless (§17.6): no bubble
                    // colour behind the image itself.
                    color = if (message.isSticker()) Color.Transparent else bubbleColor,
                    // §74.7: content colour follows the paint so
                    // anything reading LocalContentColor inside a
                    // custom bubble stays readable.
                    contentColor = if (ownPaint != null && !message.isSticker()) {
                        ownPaint.content
                    } else {
                        Color.Unspecified
                    },
                    modifier = Modifier
                        .widthIn(max = 280.dp)
                        .combinedClickable(
                            onClick = {},
                            onLongClick = { menuOpen = true }
                        )
                ) {
                    Column {
                        if (message.isSticker()) {
                            StickerBubbleContent(
                                app = app,
                                message = message,
                                peerKey = peerKey,
                                onLongPress = { menuOpen = true }
                            )
                        } else if (message.isVideo()) {
                            VideoBubbleContent(
                                app = app,
                                message = message,
                                peerKey = peerKey,
                                onOpenVideo = onOpenVideo,
                                onLongPress = { menuOpen = true }
                            )
                        } else if (message.isVoice()) {
                            VoiceBubbleContent(
                                app = app,
                                message = message,
                                peerKey = peerKey,
                                mine = mine,
                                onLongPress = { menuOpen = true },
                                paint = ownPaint,
                                conversationKey = conversationKey
                            )
                        } else if (message.isImage()) {
                            ImageBubbleContent(
                                app = app,
                                message = message,
                                peerKey = peerKey,
                                onOpenImage = onOpenImage,
                                onLongPress = { menuOpen = true },
                                imageSaveAllowed = imageSaveAllowed,
                                imageSecure = tempRoom
                            )
                        } else if (decoded?.isCard == true) {
                            ContactCardContent(
                                card = decoded.card!!,
                                onClick = { onOpenCard(decoded.card!!) },
                                onLongPress = { menuOpen = true }
                            )
                        } else if (decoded?.isLoc == true) {
                            LocationContent(
                                location = decoded.location!!,
                                onClick = { onOpenLocation(decoded.location!!) },
                                onLongPress = { menuOpen = true }
                            )
                        } else {
                            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                                val quote = decoded?.quote
                                if (quote != null) {
                                    QuoteBlock(
                                        quote = quote,
                                        onClick = { onLocateQuote(quote.messageId) },
                                        modifier = Modifier.padding(bottom = 6.dp)
                                    )
                                }
                                if (plain != null && decoded?.hasSpoiler == true) {
                                    // §59.18: covered segments sit
                                    // under the particle layer.
                                    com.tuxunchat.android.util.SpoilerText(
                                        text = plain,
                                        ranges = decoded.spoilerRanges,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = bodyColor
                                    )
                                } else {
                                    // §74.9: the unopenable line is
                                    // classified by what this device
                                    // can determine — a message older
                                    // than this device's key was
                                    // sealed to a previous key of
                                    // MINE, and must not blame the
                                    // peer for it.
                                    val undecryptableRes = when (
                                        com.tuxunchat.android.data.UndecryptableLogic
                                            .cause(
                                                mine = mine,
                                                messageCreatedMs = message.createdMs,
                                                myKeyBornMs = app.chat.myKeyBornMs()
                                            )
                                    ) {
                                        com.tuxunchat.android.data.UndecryptableLogic
                                            .Cause.MY_KEY_CHANGED ->
                                            com.tuxunchat.android.R.string
                                                .chat_undecryptable_my_key
                                        com.tuxunchat.android.data.UndecryptableLogic
                                            .Cause.PEER_KEY_CHANGED ->
                                            com.tuxunchat.android.R.string
                                                .chat_undecryptable
                                        else ->
                                            com.tuxunchat.android.R.string
                                                .chat_undecryptable_unknown
                                    }
                                    Text(
                                        text = plain ?: androidx.compose.ui.res.stringResource(
                                            undecryptableRes
                                        ),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = if (plain != null) {
                                            bodyColor
                                        } else {
                                            bodyVariantColor
                                        }
                                    )
                                }
                            }
                        }
                        if (message.isVoice() && (transcribing || transcript != null)) {
                            if (transcribing) {
                                Text(
                                    text = transcribingText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = bodyVariantColor,
                                    modifier = Modifier.padding(
                                        start = 14.dp, end = 14.dp, bottom = 8.dp
                                    )
                                )
                            } else {
                                // §94.4: the transcription result
                                // copies on long-press (a real result
                                // only — the "can't transcribe" line
                                // has nothing worth copying). The
                                // inner long-press consumes the
                                // gesture, so the bubble menu stays
                                // shut; a tap does nothing.
                                Box(
                                    modifier = Modifier
                                        .padding(
                                            start = 14.dp, end = 14.dp, bottom = 8.dp
                                        )
                                        .combinedClickable(
                                            onClick = {},
                                            onLongClick = {
                                                if (transcriptCopyable) {
                                                    transcript?.let {
                                                        clipboard.setText(AnnotatedString(it))
                                                        android.widget.Toast.makeText(
                                                            context,
                                                            com.tuxunchat.android.R.string
                                                                .chat_transcript_copied,
                                                            android.widget.Toast.LENGTH_SHORT
                                                        ).show()
                                                    }
                                                }
                                            }
                                        )
                                ) {
                                    Text(
                                        text = transcript!!,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = bodyVariantColor
                                    )
                                }
                            }
                        }
                        if (translating || (translation != null && translationShown)) {
                            Column(
                                modifier = Modifier.padding(
                                    start = 14.dp, end = 14.dp, bottom = 8.dp
                                )
                            ) {
                                Text(
                                    androidx.compose.ui.res.stringResource(
                                        com.tuxunchat.android.R.string.chat_translation_label
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ownPaint?.content
                                        ?: MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = if (translating) {
                                        androidx.compose.ui.res.stringResource(
                                            com.tuxunchat.android.R.string.chat_translating
                                        )
                                    } else {
                                        translation!!
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = bodyVariantColor
                                )
                            }
                        }
                        if (forwarded) {
                            ForwardedCaption(
                                modifier = Modifier.padding(
                                    start = 14.dp, end = 14.dp, bottom = 8.dp
                                )
                            )
                        }
                    }
                }
                // Long-press menu in WeChat's order (§17.6):
                // copy / forward / favorite / quote / recall /
                // (sticker, transcribe) / multi-select / delete.
                // Items that cannot apply simply do not appear.
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (!tempRoom && !message.isImage() && !message.isVoice() && !message.isVideo() && plain != null && decoded?.isTransfer != true && decoded?.isPacket != true) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    androidx.compose.ui.res.stringResource(
                                        com.tuxunchat.android.R.string.chat_copy
                                    )
                                )
                            },
                            onClick = {
                                menuOpen = false
                                clipboard.setText(AnnotatedString(plain))
                            }
                        )
                    }
                    if (canForward) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    androidx.compose.ui.res.stringResource(
                                        com.tuxunchat.android.R.string.chat_forward
                                    )
                                )
                            },
                            onClick = {
                                menuOpen = false
                                onForward(message)
                            }
                        )
                    }
                    if (canFavorite) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    androidx.compose.ui.res.stringResource(
                                        com.tuxunchat.android.R.string.chat_favorite
                                    )
                                )
                            },
                            onClick = {
                                menuOpen = false
                                onFavorite(message)
                            }
                        )
                    }
                    if (canQuote || canQuoteInRoom) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    androidx.compose.ui.res.stringResource(
                                        com.tuxunchat.android.R.string.chat_quote
                                    )
                                )
                            },
                            onClick = {
                                menuOpen = false
                                onQuote(quoteData())
                            }
                        )
                    }
                    if (actionable && com.tuxunchat.android.data.RecallLogic.canRecall(
                            mine, message.createdMs, message.recalledAt,
                            System.currentTimeMillis()
                        ) && decoded?.isTransfer != true && decoded?.isPacket != true
                    ) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    androidx.compose.ui.res.stringResource(
                                        com.tuxunchat.android.R.string.chat_recall
                                    )
                                )
                            },
                            onClick = {
                                menuOpen = false
                                onRecall(message)
                            }
                        )
                    }
                    if (actionable && message.isImage() && !message.isSticker()) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    androidx.compose.ui.res.stringResource(
                                        com.tuxunchat.android.R.string.chat_add_sticker
                                    )
                                )
                            },
                            onClick = {
                                menuOpen = false
                                onAddSticker(message)
                            }
                        )
                    }
                    if (actionable && message.isVoice()) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    androidx.compose.ui.res.stringResource(
                                        com.tuxunchat.android.R.string.chat_transcribe
                                    )
                                )
                            },
                            onClick = {
                                menuOpen = false
                                if (!transcribing && peerKey != null) {
                                    transcribing = true
                                    bubbleScope.launch {
                                        val bytes = app.chat
                                            .voicePlainBytes(message, peerKey)
                                        val outcome = if (bytes != null) {
                                            com.tuxunchat.android.util
                                                .VoiceTranscriber
                                                .transcribe(context, bytes)
                                        } else {
                                            null
                                        }
                                        val okText =
                                            (outcome as? com.tuxunchat.android.util
                                                .VoiceTranscriber.Outcome.Ok)?.text
                                        transcript = okText ?: transcribeUnavailableText
                                        transcriptCopyable = okText != null
                                        transcribing = false
                                    }
                                }
                            }
                        )
                    }
                    if (actionable && plain != null && decoded?.isPat != true &&
                        decoded?.isCallLog != true && decoded?.isBurnSet != true &&
                        decoded?.isTransfer != true && decoded?.isPacket != true
                    ) {
                        // §59.6 translation: on-device only; the
                        // honest unavailable text is what shows on
                        // devices without an approved engine.
                        DropdownMenuItem(
                            text = {
                                Text(
                                    androidx.compose.ui.res.stringResource(
                                        if (translation != null) {
                                            com.tuxunchat.android.R.string.chat_translate_hide
                                        } else {
                                            com.tuxunchat.android.R.string.chat_translate
                                        }
                                    )
                                )
                            },
                            onClick = {
                                menuOpen = false
                                if (translation != null) {
                                    translationShown = !translationShown
                                } else if (!translating) {
                                    translating = true
                                    bubbleScope.launch {
                                        val target = java.util.Locale.getDefault().toLanguageTag()
                                        translation = if (app.translator.available()) {
                                            app.translator.translate(plain, target)
                                                ?: context.getString(
                                                    com.tuxunchat.android.R.string.chat_translate_failed
                                                )
                                        } else {
                                            context.getString(
                                                com.tuxunchat.android.R.string.chat_translate_unavailable
                                            )
                                        }
                                        translationShown = true
                                        translating = false
                                    }
                                }
                            }
                        )
                    }
                    if (actionable) {
                        // §59.10: remind me to come back to this one.
                        DropdownMenuItem(
                            text = {
                                Text(
                                    androidx.compose.ui.res.stringResource(
                                        com.tuxunchat.android.R.string.chat_remind
                                    )
                                )
                            },
                            onClick = {
                                menuOpen = false
                                onRemind(message)
                            }
                        )
                    }
                    if (actionable) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    androidx.compose.ui.res.stringResource(
                                        com.tuxunchat.android.R.string.chat_multi_select
                                    )
                                )
                            },
                            onClick = {
                                menuOpen = false
                                onMultiSelect(message)
                            }
                        )
                    }
                    DropdownMenuItem(
                        text = {
                            Text(
                                androidx.compose.ui.res.stringResource(
                                    com.tuxunchat.android.R.string.chat_delete_local
                                )
                            )
                        },
                        onClick = {
                            menuOpen = false
                            onDelete()
                        }
                    )
                }
            }
        }
        if (mine && self != null) {
            // My own avatar on my bubbles (WeChat layout); double-
            // tapping it pats myself (§17.6).
            Box(
                modifier = Modifier
                    .padding(start = 8.dp)
                    .combinedClickable(
                        onClick = {},
                        onDoubleClick = { onPatAvatar(self.id, self.shownName) }
                    )
            ) {
                AvatarBlock(
                    displayName = self.shownName,
                    username = self.username,
                    size = 32,
                    avatarPath = self.avatarPath,
                    localAvatarFile = if (self.avatarPath == null) {
                        app.localAvatarFile()
                    } else {
                        null
                    }
                )
            }
        }
    }
}

/**
 * A sent custom sticker (§17.6): the image itself, no bubble
 * surface, ~120dp. Bytes come through the sticker payload path.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StickerBubbleContent(
    app: TuxunChatApp,
    message: LocalMessage,
    peerKey: ByteArray?,
    onLongPress: () -> Unit = {}
) {
    var bytes by remember(message.id) { mutableStateOf<ByteArray?>(null) }
    var failed by remember(message.id) { mutableStateOf(false) }
    LaunchedEffect(message.id, peerKey) {
        if (peerKey == null) {
            failed = true
            return@LaunchedEffect
        }
        val loaded = app.chat.stickerPlainBytes(message, peerKey)
        if (loaded == null) failed = true else bytes = loaded
    }
    val bitmap = remember(bytes) {
        bytes?.let {
            runCatching {
                // §54 F2: same bounded 512 decode as every other
                // bubble (was a raw inSampleSize=2, the odd one out).
                ImageShrink.decodeBounded(it, 512)?.asImageBitmap()
            }.getOrNull()
        }
    }
    Box(
        modifier = Modifier
            .size(120.dp)
            .combinedClickable(onClick = {}, onLongClick = onLongPress),
        contentAlignment = Alignment.Center
    ) {
        when {
            // §59.2: animated stickers actually move.
            bytes != null && com.tuxunchat.android.util.AnimDetect.isAnimated(bytes!!) ->
                com.tuxunchat.android.util.AnimatableImage(
                    bytes = bytes!!,
                    bound = 512,
                    contentDescription = androidx.compose.ui.res.stringResource(
                        com.tuxunchat.android.R.string.main_summary_sticker
                    ),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(120.dp)
                )
            bitmap != null -> androidx.compose.foundation.Image(
                bitmap = bitmap,
                contentDescription = androidx.compose.ui.res.stringResource(
                    com.tuxunchat.android.R.string.main_summary_sticker
                ),
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(120.dp)
            )
            failed -> Icon(
                Icons.Filled.BrokenImage,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            else -> CircularProgressIndicator(modifier = Modifier.size(24.dp))
        }
    }
}

/** A contact-card bubble (§17.6): avatar + name + username + the "个人名片" caption. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ContactCardContent(
    card: com.tuxunchat.android.data.ContactCard,
    onClick: () -> Unit,
    onLongPress: () -> Unit = {}
) {
    Column(
        modifier = Modifier
            .widthIn(min = 200.dp, max = 240.dp)
            .combinedClickable(onClick = onClick, onLongClick = onLongPress)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AvatarBlock(
                displayName = card.name,
                username = card.username,
                size = 44,
                avatarPath = card.avatarPath
            )
            Column(modifier = Modifier.padding(start = 10.dp)) {
                Text(
                    card.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
                Text(
                    card.username,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
            }
        }
        Text(
            androidx.compose.ui.res.stringResource(
                com.tuxunchat.android.R.string.chat_card_label
            ),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp)
        )
    }
}

/** A location bubble (§18.11): pin + address snapshot + the open hint. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LocationContent(
    location: com.tuxunchat.android.data.LocationData,
    onClick: () -> Unit,
    onLongPress: () -> Unit = {}
) {
    Column(
        modifier = Modifier
            .widthIn(min = 200.dp, max = 240.dp)
            .combinedClickable(onClick = onClick, onLongClick = onLongPress)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Filled.Place,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp)
            )
            Text(
                if (location.address.isNotBlank()) {
                    location.address
                } else {
                    "%.5f, %.5f".format(location.lat, location.lng)
                },
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(start = 8.dp)
            )
        }
        Text(
            androidx.compose.ui.res.stringResource(
                com.tuxunchat.android.R.string.chat_location_open
            ),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp)
        )
    }
}

/**
 * Message text with @-mention highlighting (§17.6, group bubbles):
 * mention runs render in the primary colour over the plain body.
 */
@Composable
fun MentionText(body: String, mentionNames: Collection<String>) {
    val segments = remember(body, mentionNames) {
        com.tuxunchat.android.data.MentionLogic.segments(body, mentionNames)
    }
    val baseColor = MaterialTheme.colorScheme.onSurface
    val mentionColor = MaterialTheme.colorScheme.primary
    val annotated = remember(segments, baseColor, mentionColor) {
        androidx.compose.ui.text.buildAnnotatedString {
            for (segment in segments) {
                if (segment.mention) {
                    withStyle(
                        androidx.compose.ui.text.SpanStyle(
                            color = mentionColor,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                        )
                    ) { append(segment.text) }
                } else {
                    append(segment.text)
                }
            }
        }
    }
    Text(
        text = annotated,
        style = MaterialTheme.typography.bodyLarge,
        color = baseColor
    )
}

@Composable
private fun SendStateMark(
    state: BubbleState?,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        when (state) {
            BubbleState.SENDING -> CircularProgressIndicator(
                modifier = Modifier.size(12.dp),
                strokeWidth = 2.dp
            )
            BubbleState.SENT -> Icon(
                Icons.Filled.Check,
                contentDescription = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_sent),
                modifier = Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            BubbleState.READ -> Icon(
                Icons.Filled.DoneAll,
                contentDescription = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_read),
                modifier = Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            // §47 F1: standard IconButton — the old Modifier.size(20.dp)
            // shrank the tap target to 20dp (§14.1 forbids shrinking it);
            // the glyph stays 16dp, only the invisible button face grows.
            BubbleState.FAILED -> IconButton(
                onClick = onRetry
            ) {
                Icon(
                    Icons.Filled.Error,
                    contentDescription = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_send_failed),
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.error
                )
            }
            null -> Unit
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ImageBubbleContent(
    app: TuxunChatApp,
    message: LocalMessage,
    peerKey: ByteArray?,
    onOpenImage: () -> Unit,
    onLongPress: () -> Unit = {},
    imageSaveAllowed: Boolean = true,
    imageSecure: Boolean = false
) {
    val imageDescText = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_image_desc)
    var retryTick by remember(message.id) { mutableIntStateOf(0) }
    var bytes by remember(message.id) { mutableStateOf<ByteArray?>(null) }
    var failed by remember(message.id) { mutableStateOf(false) }

    LaunchedEffect(message.id, retryTick, peerKey) {
        if (peerKey == null) {
            failed = true
            return@LaunchedEffect
        }
        failed = false
        val loaded = app.chat.imagePlainBytes(message, peerKey)
        if (loaded == null) {
            failed = true
        } else {
            bytes = loaded
        }
    }

    val bitmap = remember(bytes) {
        bytes?.let {
            try {
                // Audit P4: bounded decode — a full-size sticker or
                // photo in a 180dp bubble is pure memory pressure.
                ImageShrink.decodeBounded(it, 512)?.asImageBitmap()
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
                        // §54 F2: the full-screen viewer gets a
                        // near-original decode (2048 target = the
                        // 1600px send cap, i.e. the whole picture),
                        // not the bubble's 512 thumbnail — zooming a
                        // 512 decode to 5x was all blur.
                        val full = bytes?.let {
                            runCatching {
                                ImageShrink.decodeBounded(it, 2048)?.asImageBitmap()
                            }.getOrNull()
                        }
                        // §59.2/§59.17: the viewer animates from
                        // the raw bytes and gates its save button
                        // on the room rule handed down by the page.
                        // §61 F1/F7: through the single open()
                        // door, carrying the room's secure hold.
                        ImageViewerState.open(
                            bitmap = full ?: bitmap,
                            bytes = bytes,
                            saveAllowed = imageSaveAllowed,
                            title = imageDescText,
                            secure = imageSecure
                        )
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
            // §59.2: animated images play right in the bubble.
            bytes != null && com.tuxunchat.android.util.AnimDetect.isAnimated(bytes!!) ->
                com.tuxunchat.android.util.AnimatableImage(
                    bytes = bytes!!,
                    bound = 512,
                    contentDescription = androidx.compose.ui.res.stringResource(
                        com.tuxunchat.android.R.string.chat_image_desc
                    ),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().height(180.dp)
                )
            bitmap != null -> Image(
                bitmap = bitmap,
                contentDescription = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_image_desc),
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
                    androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_image_failed),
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
 * Video bubble body (design card §13.1): the first-frame thumbnail
 * (its own small sealed attachment, so it renders without fetching
 * the whole video), a centre play button and a duration badge.
 * Tapping downloads + decrypts the video in memory, then hands the
 * bytes to the full-screen player; while that runs the bubble shows
 * a progress spinner over the thumbnail.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VideoBubbleContent(
    app: TuxunChatApp,
    message: LocalMessage,
    peerKey: ByteArray?,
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
        app.messageCrypto.parseVideoPayload(message.ciphertext)?.durationSec ?: 1
    }

    LaunchedEffect(message.id, retryTick, peerKey) {
        if (peerKey == null) {
            thumbFailed = true
            return@LaunchedEffect
        }
        thumbFailed = false
        val loaded = app.chat.videoThumbBytes(message, peerKey)
        if (loaded == null) {
            thumbFailed = true
        } else {
            thumbBytes = loaded
        }
    }

    val bitmap = remember(thumbBytes) {
        thumbBytes?.let {
            try {
                // Audit P4: bounded decode for the video thumbnail.
                ImageShrink.decodeBounded(it, 512)?.asImageBitmap()
            } catch (e: Exception) {
                null
            }
        }
    }

    fun open() {
        if (opening) return
        val key = peerKey
        if (key == null) {
            openFailed = true
            return
        }
        opening = true
        openFailed = false
        scope.launch {
            val bytes = app.chat.videoPlainBytes(message, key)
            opening = false
            if (bytes == null) {
                openFailed = true
            } else {
                VideoPlayerState.bytes = bytes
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
                contentDescription = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_video_desc),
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
                    androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_video_failed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
            else -> CircularProgressIndicator(modifier = Modifier.size(24.dp))
        }
        if (bitmap != null) {
            // Centre play button.
            Surface(
                shape = RoundedCornerShape(percent = 50),
                color = Color.Black.copy(alpha = 0.45f),
                modifier = Modifier.size(48.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (opening) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.dp,
                            color = Color.White
                        )
                    } else {
                        Icon(
                            Icons.Filled.PlayArrow,
                            contentDescription = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_play_video),
                            tint = Color.White,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
            }
            // Duration badge, bottom end.
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = Color.Black.copy(alpha = 0.55f),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
            ) {
                Text(
                    com.tuxunchat.android.util.VideoLimits.durationLabel(durationSec),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
            if (openFailed) {
                Text(
                    androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_video_undecryptable),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp)
                )
            }
        }
    }
}

/**
 * Multi-select row wrapper (design card §13.5), shared by the
 * one-to-one and group message lists: outside multi-select mode it
 * is transparent; inside, a checkbox circle springs in at the start
 * and a full-row tap target toggles the selection (inner bubble
 * taps — image viewer, voice play — are covered on purpose).
 */
@Composable
fun SelectableRow(
    active: Boolean,
    selected: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit
) {
    if (!active) {
        content()
        return
    }
    val indicatorScale by androidx.compose.animation.core.animateFloatAsState(
        targetValue = 1f,
        animationSpec = spring(dampingRatio = 0.55f),
        label = "selectIndicator"
    )
    // §58.3 F5: the selected-row tint fades instead of snapping,
    // with the same colour-animation primitive as the bubble
    // highlight.
    val rowTint by androidx.compose.animation.animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
        } else {
            Color.Transparent
        },
        label = "selectRowTint"
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .background(rowTint)
    ) {
        Box(
            modifier = Modifier
                .padding(start = 12.dp, end = 4.dp)
                .size(24.dp)
                .graphicsLayer {
                    scaleX = indicatorScale
                    scaleY = indicatorScale
                }
                .clip(RoundedCornerShape(percent = 50))
                .background(
                    if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        Color.Transparent
                    }
                )
                .then(
                    if (selected) {
                        Modifier
                    } else {
                        Modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                Icon(
                    Icons.Filled.Check,
                    contentDescription = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_selected),
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
        Box(modifier = Modifier.weight(1f)) {
            content()
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .combinedClickable(onClick = onToggle)
            )
        }
    }
}

/**
 * The multi-select bottom action bar (design card §13.5): replaces
 * the input bar while selecting; all three actions grey out on an
 * empty selection.
 */
@Composable
fun MultiSelectBar(
    count: Int,
    onForward: () -> Unit,
    onFavorite: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(tonalElevation = 2.dp) {
        Column(modifier = Modifier.imePadding()) {
            Text(
                androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_selected_count, count),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
            )
            // §61 F5: icon-over-label columns in equal shares
            // (the WeChat shape). The old icon-beside-label
            // TextButtons summed wider than a narrow screen at
            // the "extra large" font in English — the delete
            // button's edge clipped off-screen.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                val enabled = count > 0
                androidx.compose.material3.TextButton(
                    onClick = onForward,
                    enabled = enabled,
                    modifier = Modifier.weight(1f)
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null)
                        Text(androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_forward))
                    }
                }
                androidx.compose.material3.TextButton(
                    onClick = onFavorite,
                    enabled = enabled,
                    modifier = Modifier.weight(1f)
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Filled.Star, contentDescription = null)
                        Text(androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_favorite))
                    }
                }
                androidx.compose.material3.TextButton(
                    onClick = onDelete,
                    enabled = enabled,
                    modifier = Modifier.weight(1f),
                    colors = androidx.compose.material3.ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Filled.Delete, contentDescription = null)
                        Text(androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.common_delete))
                    }
                }
            }
        }
    }
}

/**
 * Voice bubble body (design card §11.3): play/pause button, pseudo
 * waveform (deterministic per message id), seconds, and the
 * not-yet-listened red dot for incoming clips. Playback goes through
 * the app-wide [com.tuxunchat.android.util.VoicePlayer]; decrypted
 * audio stays in memory.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VoiceBubbleContent(
    app: TuxunChatApp,
    message: LocalMessage,
    peerKey: ByteArray?,
    mine: Boolean,
    onLongPress: () -> Unit = {},
    /** §74.7: the own-bubble paint when a custom colour is in force. */
    paint: com.tuxunchat.android.util.OwnBubbleColors.Paint? = null,
    /** §94.2: the voice-speed memory key for this conversation. */
    conversationKey: String = ""
) {
    // §74.7: on a custom deep-colour bubble the scheme's primary /
    // onSurfaceVariant would muddy or vanish; the paint's white
    // content colour (and its alpha steps) takes their place.
    val iconTint = paint?.content ?: MaterialTheme.colorScheme.primary
    val dimColor = paint?.content?.copy(alpha = 0.75f)
        ?: MaterialTheme.colorScheme.onSurfaceVariant
    val barUnplayed = paint?.content?.copy(alpha = 0.45f)
        ?: MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
    val scope = rememberCoroutineScope()
    val playback by app.voicePlayer.state.collectAsState()
    val playedIds by app.chatStore.playedVoiceIds.collectAsState()
    // §94.2: the speed pill shows this clip's speed while it plays,
    // otherwise the remembered speed for this conversation.
    val speeds by app.voicePlayer.speeds.collectAsState()
    val durationSec = remember(message.ciphertext) {
        app.messageCrypto.parseVoicePayload(message.ciphertext)?.durationSec ?: 1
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
    // §94.2: the pill shows the live speed while this clip plays,
    // otherwise this conversation's remembered speed.
    val shownSpeed =
        if (isCurrent) playback.speed else (speeds[conversationKey] ?: 1f)

    fun onTap() {
        if (isCurrent) {
            app.voicePlayer.toggle(message.id, bytesProvider = { bytes }, conversationKey = conversationKey)
            return
        }
        val ready = bytes
        if (ready != null) {
            app.voicePlayer.toggle(message.id, bytesProvider = { ready }, conversationKey = conversationKey)
            return
        }
        if (loading) return
        val key = peerKey
        if (key == null) {
            failed = true
            return
        }
        loading = true
        failed = false
        scope.launch {
            val loaded = app.chat.voicePlainBytes(message, key)
            loading = false
            if (loaded == null) {
                failed = true
            } else {
                bytes = loaded
                app.voicePlayer.toggle(message.id, bytesProvider = { loaded }, conversationKey = conversationKey)
                // §94.3: tapping no longer marks the clip listened
                // — only playing it to the end does (the completion
                // callback wired in TuxunChatApp).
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
                    contentDescription = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_voice_failed),
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.error
                )
                isCurrent && playback.playing -> Icon(
                    Icons.Filled.Pause,
                    contentDescription = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_pause),
                    modifier = Modifier.size(22.dp),
                    tint = iconTint
                )
                else -> Icon(
                    Icons.Filled.PlayArrow,
                    contentDescription = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_play_voice),
                    modifier = Modifier.size(22.dp),
                    tint = iconTint
                )
            }
            Spacer(Modifier.width(8.dp))
            if (failed) {
                Text(
                    androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_voice_undecryptable),
                    style = MaterialTheme.typography.bodyMedium,
                    color = dimColor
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
                                        iconTint
                                    } else {
                                        barUnplayed
                                    }
                                )
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    "$durationSec″",
                    style = MaterialTheme.typography.bodyMedium,
                    color = dimColor
                )
                Spacer(Modifier.width(8.dp))
                // §94.2: speed pill — tap cycles 1× / 1.5× / 2×
                // for this conversation. Its own clickable eats
                // the tap, so the bubble does not start playing.
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.clickable {
                        app.voicePlayer.cycleSpeed(conversationKey)
                    }
                ) {
                    Text(
                        com.tuxunchat.android.util.VoiceLogic.formatSpeed(shownSpeed),
                        style = MaterialTheme.typography.labelSmall,
                        color = dimColor,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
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

// ---- input bar ----

/** Live bars of the recording panel: pseudo weights scaled by the mic amplitude. */
@Composable
private fun LiveWaveform(amplitude: Float, armed: Boolean) {
    val weights = remember { com.tuxunchat.android.util.VoiceLogic.waveform("recording-panel", 12) }
    val animatedAmp by androidx.compose.animation.core.animateFloatAsState(
        targetValue = amplitude, label = "recordingAmplitude"
    )
    val barColor = if (armed) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onPrimaryContainer
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier.height(36.dp)
    ) {
        weights.forEach { weight ->
            val h = (4f + 28f * weight * (0.25f + 0.75f * animatedAmp)).dp
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(h)
                    .clip(RoundedCornerShape(2.dp))
                    .background(barColor)
            )
        }
    }
}

/**
 * One zone of the recording overlay (§84.5): a pill that lights
 * up when its release action is the armed one, and stays quiet
 * (surface + variant text) otherwise.
 */
@Composable
private fun RecZonePill(
    label: String,
    highlighted: Boolean,
    highlightedColor: Color,
    highlightedContent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = if (highlighted) {
            highlightedColor
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        modifier = modifier
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = if (highlighted) {
                highlightedContent
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 9.dp)
        )
    }
}

private fun hasMicPermission(context: android.content.Context): Boolean =
    androidx.core.content.ContextCompat.checkSelfPermission(
        context, android.Manifest.permission.RECORD_AUDIO
    ) == android.content.pm.PackageManager.PERMISSION_GRANTED

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatInputBar(
    input: TextFieldValue,
    onInputChange: (TextFieldValue) -> Unit,
    blockedReason: String?,
    attachOpen: Boolean,
    emojiOpen: Boolean,
    onToggleAttach: () -> Unit,
    onToggleEmoji: () -> Unit,
    onSend: () -> Unit,
    onPickAlbum: () -> Unit,
    onTakePhoto: () -> Unit,
    onPickVideo: () -> Unit = {},
    onRecordVideo: () -> Unit = {},
    onPickContactCard: () -> Unit = {},
    onPickLocation: () -> Unit = {},
    onSendSticker: (ByteArray) -> Unit = {},
    onAddStickerFromAlbum: () -> Unit = {},
    app: TuxunChatApp? = null,
    onPickEmoji: (String) -> Unit,
    onSendVoice: (audioBytes: ByteArray, durationSec: Int) -> Unit,
    onTooShortVoice: () -> Unit,
    haptics: com.tuxunchat.android.util.Haptics? = null,
    quoteSender: String? = null,
    quoteSummary: String? = null,
    onClearQuote: () -> Unit = {},
    // §59.16: the burn-timer stopwatch sits at the input's right.
    // null hides it entirely (feature not probed / not offered).
    burnSeconds: Int? = null,
    onPickBurn: () -> Unit = {},
    // §59.18: spoiler typing toggle (attach panel, page one).
    spoilerOn: Boolean = false,
    onToggleSpoiler: () -> Unit = {},
    // §59.17: screenshot-blocked temp session entry (attach panel).
    tempCapable: Boolean = false,
    onPickTempSession: () -> Unit = {},
    // §76.3/§76.4: group poll / chain entries; null hides them
    // (one-to-one pages and temp rooms never pass these).
    onStartPoll: (() -> Unit)? = null,
    onStartChain: (() -> Unit)? = null,
    // §85.2: the 1:1 transfer entry; null hides it (self chat,
    // group pages and temp rooms never pass it).
    onStartTransfer: (() -> Unit)? = null,
    // §86.2/§86.3: the packet entry (1:1 and group) and the gift
    // entry (1:1 only); null hides them (self chat and temp rooms
    // never pass them).
    onStartPacket: (() -> Unit)? = null,
    onStartGift: (() -> Unit)? = null,
    // §79: the screen-share request entry (one-to-one only; the
    // group page and temp rooms never pass it).
    onShareScreen: (() -> Unit)? = null,
    // §74.8: inside a temp room the attach grid drops the
    // contact-card and location items — a card is a third
    // person's identity and a location is a keepable record;
    // both contradict the room's nothing-is-kept rule.
    roomRestricted: Boolean = false,
    // §59.3: "send original" checkbox shown above the attach grid.
    originalImage: Boolean = false,
    onToggleOriginal: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // ---- voice mode & recording (design card §11.1/§11.2) ----
    var voiceMode by remember { mutableStateOf(false) }
    var micGranted by remember { mutableStateOf(hasMicPermission(context)) }
    var deniedGuide by remember { mutableStateOf(false) }
    val recorder = remember { com.tuxunchat.android.util.VoiceRecorder(context, scope) }
    val recording by recorder.state.collectAsState()
    val cancelArmedState = remember { mutableStateOf(false) }
    // §84.5: the armed release zone (cancel / send / turn into
    // text) — cancelArmedState stays as the cancel projection the
    // panel colours read.
    val zoneState = remember {
        mutableStateOf(com.tuxunchat.android.util.VoiceLogic.Zone.SEND)
    }
    val pressingState = remember { mutableStateOf(false) }
    val transcribeUnavailableText = androidx.compose.ui.res.stringResource(
        com.tuxunchat.android.R.string.chat_transcribe_unavailable
    )
    val transcribeReadyText = androidx.compose.ui.res.stringResource(
        com.tuxunchat.android.R.string.chat_rec_text_ready
    )

    fun completeSend() {
        val result = recorder.finish()
        pressingState.value = false
        cancelArmedState.value = false
        zoneState.value = com.tuxunchat.android.util.VoiceLogic.Zone.SEND
        if (result != null) {
            onSendVoice(
                result.first,
                com.tuxunchat.android.util.VoiceLogic.durationSecFor(result.second)
            )
        }
    }

    DisposableEffect(Unit) {
        recorder.onAutoStop = {
            if (pressingState.value) completeSend()
        }
        onDispose { recorder.cancel() }
    }

    val permissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted ->
        micGranted = granted
        if (!granted) deniedGuide = true
    }

    // §50 F1: returning from the system settings page (the denied
    // guide row below deep-links there) re-checks the real
    // permission — grant it there and voice mode just works on
    // return, no page re-entry needed. A revoke while away is
    // picked up the same way.
    val inputLifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(inputLifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                val now = hasMicPermission(context)
                if (now && !micGranted) {
                    micGranted = true
                    deniedGuide = false
                } else if (!now && micGranted) {
                    micGranted = false
                }
            }
        }
        inputLifecycleOwner.lifecycle.addObserver(observer)
        onDispose { inputLifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun toggleVoiceMode() {
        haptics?.perform(com.tuxunchat.android.util.HapticLevel.L1)
        voiceMode = !voiceMode
        if (voiceMode) {
            if (attachOpen) onToggleAttach()
            if (emojiOpen) onToggleEmoji()
            if (!micGranted && !deniedGuide) {
                com.tuxunchat.android.util.SafeLaunch.launch(
                    permissionLauncher, android.Manifest.permission.RECORD_AUDIO
                )
            }
        }
    }

    fun pressStart() {
        if (blockedReason != null) return
        if (!micGranted) {
            // Ask once through the system dialog; after a refusal the
            // guide row below is the way in — no repeated nagging.
            if (!deniedGuide) {
                com.tuxunchat.android.util.SafeLaunch.launch(
                    permissionLauncher, android.Manifest.permission.RECORD_AUDIO
                )
            } else {
                deniedGuide = true
            }
            return
        }
        if (recorder.start()) {
            pressingState.value = true
            cancelArmedState.value = false
            zoneState.value = com.tuxunchat.android.util.VoiceLogic.Zone.SEND
            haptics?.perform(com.tuxunchat.android.util.HapticLevel.L1)
        } else if (!hasMicPermission(context)) {
            // §50 F4: start() failed and the permission really is
            // gone (revoked mid-session, or the snapshot went stale)
            // — surface the denied guide instead of staying silent.
            micGranted = false
            deniedGuide = true
        }
    }

    fun pressRelease() {
        if (!pressingState.value) return
        pressingState.value = false
        val action = com.tuxunchat.android.util.VoiceLogic.onRelease(
            recorder.state.value.elapsedMs, zoneState.value
        )
        cancelArmedState.value = false
        zoneState.value = com.tuxunchat.android.util.VoiceLogic.Zone.SEND
        when (action) {
            com.tuxunchat.android.util.VoiceLogic.ReleaseAction.SEND -> {
                val result = recorder.finish()
                if (result != null) {
                    onSendVoice(
                        result.first,
                        com.tuxunchat.android.util.VoiceLogic.durationSecFor(result.second)
                    )
                }
            }
            com.tuxunchat.android.util.VoiceLogic.ReleaseAction.TRANSCRIBE -> {
                // §84.5: slide-to-text release — transcribe the
                // clip locally; the text lands in the input box
                // for a last look before sending. When the phone
                // cannot transcribe, the voice still goes out (the
                // recording is never dropped) and a toast says why
                // it stayed a voice message.
                val result = recorder.finish()
                if (result != null) {
                    val bytes = result.first
                    val durationSec =
                        com.tuxunchat.android.util.VoiceLogic
                            .durationSecFor(result.second)
                    scope.launch {
                        when (val outcome =
                            com.tuxunchat.android.util.VoiceTranscriber
                                .transcribe(context, bytes)) {
                            is com.tuxunchat.android.util.VoiceTranscriber
                                .Outcome.Ok -> {
                                val base = input.text
                                val joined = if (base.isBlank()) {
                                    outcome.text
                                } else {
                                    base + outcome.text
                                }
                                onInputChange(
                                    TextFieldValue(
                                        joined,
                                        androidx.compose.ui.text.TextRange(
                                            joined.length
                                        )
                                    )
                                )
                                voiceMode = false
                                android.widget.Toast.makeText(
                                    context, transcribeReadyText,
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                            else -> {
                                onSendVoice(bytes, durationSec)
                                android.widget.Toast.makeText(
                                    context, transcribeUnavailableText,
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                }
            }
            com.tuxunchat.android.util.VoiceLogic.ReleaseAction.CANCEL -> {
                recorder.cancel()
                haptics?.perform(com.tuxunchat.android.util.HapticLevel.L4)
            }
            com.tuxunchat.android.util.VoiceLogic.ReleaseAction.TOO_SHORT -> {
                recorder.cancel()
                haptics?.perform(com.tuxunchat.android.util.HapticLevel.L4)
                onTooShortVoice()
            }
        }
    }

    Surface(tonalElevation = 2.dp) {
        Column(modifier = Modifier.imePadding()) {
            if (blockedReason != null) {
                Text(
                    blockedReason,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                )
            }
            // Quote preview bar (design card §12.2): what the next
            // text will quote, with a clear button.
            AnimatedVisibility(
                visible = quoteSummary != null,
                enter = expandVertically(spring()) + androidx.compose.animation.fadeIn(),
                exit = shrinkVertically(spring()) + androidx.compose.animation.fadeOut()
            ) {
                if (quoteSummary != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                            // §47 F3: vertical 6->2dp partly offsets the
                            // standard-size clear button in this bar.
                            .padding(horizontal = 16.dp, vertical = 2.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(26.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(MaterialTheme.colorScheme.primary)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "${quoteSender ?: ""}${androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.label_separator)}$quoteSummary",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        // §47 F3: standard IconButton — the old
                        // Modifier.size(28.dp) shrank the tap target
                        // (§14.1); the glyph stays 16dp.
                        IconButton(
                            onClick = onClearQuote
                        ) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_cancel_quote),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
            AnimatedVisibility(
                visible = recording.active,
                enter = expandVertically(spring()) + androidx.compose.animation.fadeIn(),
                exit = shrinkVertically(spring()) + androidx.compose.animation.fadeOut()
            ) {
                // §84.5: the recording overlay follows the WeChat
                // reference's分区 — a centred bubble with the live
                // waveform and clock (with the little tail), over a
                // three-zone row: cancel / release-to-send /
                // slide-to-text. The armed zone highlights; the
                // centre zone's wording follows the armed action.
                val zone = zoneState.value
                val cancelArmedNow = zone ==
                    com.tuxunchat.android.util.VoiceLogic.Zone.CANCEL
                val bubbleColor = when (zone) {
                    com.tuxunchat.android.util.VoiceLogic.Zone.CANCEL ->
                        MaterialTheme.colorScheme.errorContainer
                    com.tuxunchat.android.util.VoiceLogic.Zone.TRANSCRIBE ->
                        MaterialTheme.colorScheme.secondaryContainer
                    else -> MaterialTheme.colorScheme.primaryContainer
                }
                val bubbleContent = when (zone) {
                    com.tuxunchat.android.util.VoiceLogic.Zone.CANCEL ->
                        MaterialTheme.colorScheme.onErrorContainer
                    com.tuxunchat.android.util.VoiceLogic.Zone.TRANSCRIBE ->
                        MaterialTheme.colorScheme.onSecondaryContainer
                    else -> MaterialTheme.colorScheme.onPrimaryContainer
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = bubbleColor,
                        modifier = Modifier.fillMaxWidth(0.46f)
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier.padding(vertical = 10.dp)
                        ) {
                            LiveWaveform(
                                amplitude = recording.amplitude,
                                armed = cancelArmedNow
                            )
                            Text(
                                com.tuxunchat.android.util.VoiceLogic
                                    .clockLabel(recording.elapsedMs),
                                style = MaterialTheme.typography.titleMedium,
                                color = bubbleContent
                            )
                        }
                    }
                    // The bubble's little tail.
                    Box(
                        modifier = Modifier
                            .offset(y = (-5).dp)
                            .size(12.dp)
                            .rotate(45f)
                            .background(bubbleColor)
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RecZonePill(
                            label = androidx.compose.ui.res.stringResource(
                                com.tuxunchat.android.R.string.chat_rec_zone_cancel
                            ),
                            highlighted = cancelArmedNow,
                            highlightedColor = MaterialTheme.colorScheme.error,
                            highlightedContent = MaterialTheme.colorScheme.onError,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(10.dp))
                        RecZonePill(
                            label = androidx.compose.ui.res.stringResource(
                                when (zone) {
                                    com.tuxunchat.android.util.VoiceLogic
                                        .Zone.CANCEL ->
                                        com.tuxunchat.android.R.string
                                            .chat_rec_release_cancel
                                    com.tuxunchat.android.util.VoiceLogic
                                        .Zone.TRANSCRIBE ->
                                        com.tuxunchat.android.R.string
                                            .chat_rec_release_text
                                    else ->
                                        com.tuxunchat.android.R.string
                                            .chat_rec_zone_send
                                }
                            ),
                            highlighted = true,
                            highlightedColor = MaterialTheme.colorScheme.primary,
                            highlightedContent = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.weight(1.4f)
                        )
                        Spacer(Modifier.width(10.dp))
                        RecZonePill(
                            label = androidx.compose.ui.res.stringResource(
                                com.tuxunchat.android.R.string.chat_rec_zone_text
                            ),
                            highlighted = zone ==
                                com.tuxunchat.android.util.VoiceLogic
                                    .Zone.TRANSCRIBE,
                            highlightedColor = MaterialTheme.colorScheme.secondary,
                            highlightedContent =
                                MaterialTheme.colorScheme.onSecondary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
            if (voiceMode && !micGranted && deniedGuide && blockedReason == null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    Text(
                        androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_mic_denied),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    androidx.compose.material3.TextButton(onClick = {
                        val intent = android.content.Intent(
                            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            android.net.Uri.fromParts("package", context.packageName, null)
                        ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        com.tuxunchat.android.util.SafeLaunch.startActivity(
                            context, intent
                        )
                    }) { Text(androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_go_settings)) }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                IconButton(
                    onClick = { toggleVoiceMode() },
                    enabled = blockedReason == null
                ) {
                    Icon(
                        if (voiceMode) Icons.Filled.Keyboard else Icons.Filled.Mic,
                        contentDescription = if (voiceMode) androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_voice_keyboard) else androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_voice_mode)
                    )
                }
                if (voiceMode) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(
                                if (pressingState.value) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHighest
                                }
                            )
                            .pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val downEvent = awaitPointerEvent()
                                        if (downEvent.type !=
                                            androidx.compose.ui.input.pointer.PointerEventType.Press
                                        ) {
                                            continue
                                        }
                                        val down = downEvent.changes.firstOrNull() ?: continue
                                        down.consume()
                                        pressStart()
                                        val startY = down.position.y
                                        val startX = down.position.x
                                        var released = false
                                        while (!released) {
                                            val event = awaitPointerEvent()
                                            when (event.type) {
                                                androidx.compose.ui.input.pointer
                                                    .PointerEventType.Move -> {
                                                    val change =
                                                        event.changes.firstOrNull() ?: continue
                                                    val dragUpDp =
                                                        (startY - change.position.y) / density
                                                    // §84.5: the zone
                                                    // follows both axes
                                                    // (up = cancel,
                                                    // right-up = text).
                                                    val zone =
                                                        com.tuxunchat.android.util.VoiceLogic
                                                            .armedZone(
                                                                (change.position.x - startX) / density,
                                                                dragUpDp
                                                            )
                                                    zoneState.value = zone
                                                    cancelArmedState.value =
                                                        zone == com.tuxunchat.android.util
                                                            .VoiceLogic.Zone.CANCEL
                                                }
                                                androidx.compose.ui.input.pointer
                                                    .PointerEventType.Release,
                                                androidx.compose.ui.input.pointer
                                                    .PointerEventType.Exit -> {
                                                    pressRelease()
                                                    released = true
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                    ) {
                        Text(
                            androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_hold_to_talk),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                } else {
                    IconButton(
                        onClick = onToggleEmoji,
                        enabled = blockedReason == null
                    ) {
                        Icon(Icons.Filled.Mood, contentDescription = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_emoji))
                    }
                    TextField(
                        value = input,
                        onValueChange = onInputChange,
                        enabled = blockedReason == null,
                        placeholder = { Text(androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_input_hint)) },
                        shape = RoundedCornerShape(24.dp),
                        colors = TextFieldDefaults.colors(
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            disabledIndicatorColor = Color.Transparent
                        ),
                        maxLines = 5,
                        modifier = Modifier.weight(1f)
                    )
                    if (burnSeconds != null) {
                        // §59.16: stopwatch at the input's right —
                        // tinted while a burn timer is in force.
                        IconButton(
                            onClick = onPickBurn,
                            enabled = blockedReason == null
                        ) {
                            Icon(
                                Icons.Filled.Timer,
                                contentDescription = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.burn_title),
                                tint = if (burnSeconds > 0) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }
                }
                Spacer(Modifier.width(4.dp))
                if (!voiceMode &&
                    !com.tuxunchat.android.util.TextLimits
                        .isEffectivelyBlank(input.text) &&
                    blockedReason == null
                ) {
                    // WeChat-style send affordance, as a real M3 pill
                    // button: it only appears (lit) when there is text
                    // (§55.3 F7: zero-width-only text does not light it).
                    androidx.compose.material3.Button(
                        onClick = onSend,
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            horizontal = 18.dp, vertical = 0.dp
                        ),
                        modifier = Modifier.height(40.dp)
                    ) {
                        Text(androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_send))
                    }
                } else {
                    IconButton(
                        onClick = onToggleAttach,
                        enabled = blockedReason == null
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_attach))
                    }
                }
            }
            AnimatedVisibility(
                visible = attachOpen && blockedReason == null && !voiceMode,
                enter = expandVertically(spring()),
                exit = shrinkVertically(spring())
            ) {
                Column {
                // §59.3: "send original" rides above the grid
                // (WeChat puts it in the album UI; the system
                // picker cannot host it, so it lives here).
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                ) {
                    androidx.compose.material3.Checkbox(
                        checked = originalImage,
                        onCheckedChange = onToggleOriginal
                    )
                    Text(
                        androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_original_image),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_original_image_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                // §81.2: the attach grid is paged — four columns by
                // two rows per page, page dots below (WeChat
                // references 5407/5408). The items below keep their
                // order and their conditions; they are collected
                // first, then dealt into pages of eight.
                val attachItems = mutableListOf<@Composable () -> Unit>()
                    attachItems += {
                        AttachItem(
                            icon = { Icon(Icons.Filled.PhotoLibrary, contentDescription = null, modifier = Modifier.size(28.dp)) },
                            label = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_attach_album),
                            onClick = onPickAlbum
                        )
                    }
                    attachItems += {
                        AttachItem(
                            icon = { Icon(Icons.Filled.CameraAlt, contentDescription = null, modifier = Modifier.size(28.dp)) },
                            label = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_attach_camera),
                            onClick = onTakePhoto
                        )
                    }
                    attachItems += {
                        AttachItem(
                            icon = { Icon(Icons.Filled.VideoLibrary, contentDescription = null, modifier = Modifier.size(28.dp)) },
                            label = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_attach_video),
                            onClick = onPickVideo
                        )
                    }
                    attachItems += {
                        AttachItem(
                            icon = { Icon(Icons.Filled.Videocam, contentDescription = null, modifier = Modifier.size(28.dp)) },
                            label = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_attach_record),
                            onClick = onRecordVideo
                        )
                    }
                    if (!roomRestricted) {
                        attachItems += {
                            AttachItem(
                                icon = { Icon(Icons.Filled.Person, contentDescription = null, modifier = Modifier.size(28.dp)) },
                                label = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_attach_card),
                                onClick = onPickContactCard
                            )
                        }
                        attachItems += {
                            AttachItem(
                                icon = { Icon(Icons.Filled.Place, contentDescription = null, modifier = Modifier.size(28.dp)) },
                                label = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_attach_location),
                                onClick = onPickLocation
                            )
                        }
                        if (onStartTransfer != null) {
                            attachItems += {
                                // §85.2: 1:1 transfer — the tile only
                                // opens the send page; the money
                                // moves in the RPC, the card is the
                                // receipt. First page, right after
                                // location, before screen share.
                                AttachItem(
                                    icon = { Icon(Icons.Filled.SwapHoriz, contentDescription = null, modifier = Modifier.size(28.dp)) },
                                    label = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_attach_transfer),
                                    onClick = onStartTransfer
                                )
                            }
                        }
                        if (onStartPacket != null) {
                            attachItems += {
                                // §86.2: packet — 1:1 and group
                                // alike; the tile only opens the send
                                // page. Right after transfer (1:1) so
                                // the three TCPay tiles stay together.
                                AttachItem(
                                    icon = { Icon(Icons.Filled.Redeem, contentDescription = null, modifier = Modifier.size(28.dp)) },
                                    label = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_attach_packet),
                                    onClick = onStartPacket
                                )
                            }
                        }
                        if (onStartGift != null) {
                            attachItems += {
                                // §86.3: gift — 1:1 only, right
                                // after the packet tile.
                                AttachItem(
                                    icon = { Icon(Icons.Filled.CardGiftcard, contentDescription = null, modifier = Modifier.size(28.dp)) },
                                    label = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_attach_gift),
                                    onClick = onStartGift
                                )
                            }
                        }
                        if (onShareScreen != null) {
                            attachItems += {
                                // §79: screen-share request — sends
                                // the application card, nothing more;
                                // sharing itself needs the peer's
                                // agreement and the risk gate.
                                AttachItem(
                                    icon = { Icon(Icons.Filled.ScreenShare, contentDescription = null, modifier = Modifier.size(28.dp)) },
                                    label = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_attach_share),
                                    onClick = onShareScreen
                                )
                            }
                        }
                    }
                    attachItems += {
                        // §59.18: spoiler typing toggle — lit while on.
                        AttachItem(
                            icon = {
                                Icon(
                                    Icons.Filled.BlurOn,
                                    contentDescription = null,
                                    modifier = Modifier.size(28.dp),
                                    tint = if (spoilerOn) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                            },
                            label = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_attach_spoiler),
                            onClick = onToggleSpoiler
                        )
                    }
                    if (tempCapable) {
                        attachItems += {
                            // §59.17: screenshot-blocked temp session.
                            AttachItem(
                                icon = { Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(28.dp)) },
                                label = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_attach_temp),
                                onClick = onPickTempSession
                            )
                        }
                    }
                    if (!roomRestricted && onStartPoll != null) {
                        attachItems += {
                            // §76.3: group poll.
                            AttachItem(
                                icon = { Icon(Icons.Filled.HowToVote, contentDescription = null, modifier = Modifier.size(28.dp)) },
                                label = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_attach_poll),
                                onClick = onStartPoll
                            )
                        }
                    }
                    if (!roomRestricted && onStartChain != null) {
                        attachItems += {
                            // §76.4: group chain.
                            AttachItem(
                                icon = { Icon(Icons.Filled.FormatListNumbered, contentDescription = null, modifier = Modifier.size(28.dp)) },
                                label = androidx.compose.ui.res.stringResource(com.tuxunchat.android.R.string.chat_attach_chain),
                                onClick = onStartChain
                            )
                        }
                    }
                val attachPages = attachItems.chunked(8)
                val attachPagerState =
                    androidx.compose.foundation.pager.rememberPagerState(
                        pageCount = { attachPages.size }
                    )
                androidx.compose.foundation.pager.HorizontalPager(
                    state = attachPagerState,
                    modifier = Modifier.fillMaxWidth()
                ) { page ->
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(4),
                        modifier = Modifier
                            .fillMaxWidth()
                            // §39.3: two rows at fontScale 1.3 need
                            // 194dp; 202 leaves margin.
                            .height(202.dp)
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        userScrollEnabled = false
                    ) {
                        items(attachPages[page]) { attachItem ->
                            attachItem()
                        }
                    }
                }
                if (attachPages.size > 1) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(
                            5.dp, Alignment.CenterHorizontally
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 10.dp)
                    ) {
                        repeat(attachPages.size) { index ->
                            val selected = attachPagerState.currentPage == index
                            val dotWidth by androidx.compose.animation.core
                                .animateDpAsState(
                                    targetValue = if (selected) 18.dp else 6.dp,
                                    label = "attachPageDot"
                                )
                            Box(
                                modifier = Modifier
                                    .size(width = dotWidth, height = 6.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(
                                        if (selected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme
                                                .onSurfaceVariant
                                                .copy(alpha = 0.45f)
                                        }
                                    )
                            )
                        }
                    }
                }
                }
            }
            AnimatedVisibility(
                visible = emojiOpen && blockedReason == null && !voiceMode,
                enter = expandVertically(spring()),
                exit = shrinkVertically(spring())
            ) {
                // Two tabs (§17.6): the emoji grid inserts into the
                // input; the sticker grid sends immediately.
                var panelTab by remember { mutableIntStateOf(0) }
                Column {
                    androidx.compose.material3.TabRow(selectedTabIndex = panelTab) {
                        androidx.compose.material3.Tab(
                            selected = panelTab == 0,
                            onClick = { panelTab = 0 },
                            text = {
                                Text(
                                    androidx.compose.ui.res.stringResource(
                                        com.tuxunchat.android.R.string.chat_emoji_tab
                                    )
                                )
                            }
                        )
                        androidx.compose.material3.Tab(
                            selected = panelTab == 1,
                            onClick = { panelTab = 1 },
                            text = {
                                Text(
                                    androidx.compose.ui.res.stringResource(
                                        com.tuxunchat.android.R.string.chat_sticker_tab
                                    )
                                )
                            }
                        )
                    }
                    if (panelTab == 0) {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(8),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(180.dp)
                                .padding(horizontal = 8.dp)
                        ) {
                            items(EMOJI_PANEL) { emoji ->
                                Box(
                                    modifier = Modifier
                                        .combinedClickable(
                                            onClick = { onPickEmoji(emoji) }
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        emoji,
                                        style = MaterialTheme.typography.headlineSmall
                                    )
                                }
                            }
                        }
                    } else {
                        val stickerNames by
                            (app?.stickers?.stickers
                                ?: remember { kotlinx.coroutines.flow.MutableStateFlow(emptyList<String>()) })
                                .collectAsState()
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(4),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(180.dp)
                                .padding(horizontal = 8.dp)
                        ) {
                            item {
                                Box(
                                    modifier = Modifier
                                        .size(72.dp)
                                        .combinedClickable(
                                            onClick = onAddStickerFromAlbum
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Icon(
                                            Icons.Filled.Add,
                                            contentDescription = androidx.compose.ui.res
                                                .stringResource(
                                                    com.tuxunchat.android.R
                                                        .string.chat_sticker_add
                                                ),
                                            modifier = Modifier.size(28.dp),
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                        Text(
                                            androidx.compose.ui.res.stringResource(
                                                com.tuxunchat.android.R
                                                    .string.chat_sticker_add
                                            ),
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                            }
                            items(stickerNames) { name ->
                                val stickerBytes = remember(name) {
                                    app?.stickers?.bytes(name)
                                }
                                val stickerBitmap = remember(stickerBytes) {
                                    stickerBytes?.let {
                                        runCatching {
                                            // Audit P4: bounded decode for the 72dp picker cells.
                                            ImageShrink.decodeBounded(it, 512)
                                                ?.asImageBitmap()
                                        }.getOrNull()
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .size(72.dp)
                                        .combinedClickable(onClick = {
                                            stickerBytes?.let { onSendSticker(it) }
                                        }),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (stickerBitmap != null) {
                                        androidx.compose.foundation.Image(
                                            bitmap = stickerBitmap,
                                            contentDescription = null,
                                            contentScale = ContentScale.Fit,
                                            modifier = Modifier.size(64.dp)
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
}

private val EMOJI_PANEL = listOf(
    "😀", "😁", "😂", "🤣", "😊", "😍", "😘", "😎",
    "🤔", "😅", "😭", "😡", "🥺", "😴", "🤯", "🥳",
    "👍", "👎", "👏", "🙏", "💪", "🔥", "🎉", "❤️",
    "😺", "🐶", "🍀", "🌹", "☀️", "🌙", "⭐", "✅"
)

@Composable
private fun AttachItem(
    icon: @Composable () -> Unit,
    label: String,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            modifier = Modifier.size(56.dp),
            onClick = onClick
        ) {
            Box(contentAlignment = Alignment.Center) { icon() }
        }
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
}
