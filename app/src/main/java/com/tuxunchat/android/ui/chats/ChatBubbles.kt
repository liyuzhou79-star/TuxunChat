package com.tuxunchat.android.ui.chats

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.filled.CameraAlt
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
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.Videocam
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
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
        "转发",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MessageBubble(
    app: TuxunChatApp,
    message: LocalMessage,
    mine: Boolean,
    peer: Profile?,
    peerKey: ByteArray?,
    fresh: Boolean,
    myName: String,
    highlighted: Boolean = false,
    onRetry: () -> Unit,
    onDelete: () -> Unit,
    onOpenImage: () -> Unit,
    onQuote: (com.tuxunchat.android.data.QuoteData) -> Unit = {},
    onLocateQuote: (String) -> Unit = {},
    onForward: (LocalMessage) -> Unit = {},
    onFavorite: (LocalMessage) -> Unit = {},
    onOpenVideo: () -> Unit = {},
    onMultiSelect: (LocalMessage) -> Unit = {}
) {
    val clipboard = LocalClipboardManager.current
    var menuOpen by remember { mutableStateOf(false) }
    val decoded: com.tuxunchat.android.data.TextEnvelope.Decoded? =
        if (!message.isImage() && !message.isVoice() && !message.isVideo() && peerKey != null) {
            remember(message.id, message.ciphertext, peerKey) {
                app.chat.decryptEnvelope(message, peerKey)
            }
        } else {
            null
        }
    val plain: String? = decoded?.body
    val forwarded = when {
        message.isVideo() ->
            app.messageCrypto.parseVideoPayload(message.ciphertext)?.forwarded == true
        message.isVoice() ->
            app.messageCrypto.parseVoicePayload(message.ciphertext)?.forwarded == true
        message.isImage() ->
            app.messageCrypto.parseImagePayload(message.ciphertext)?.forwarded == true
        else -> decoded?.forwarded == true
    }
    // Quote/forward need a settled message whose content is readable;
    // media quote by fixed summaries, text needs a successful decode.
    // Favorites have no video kind (§13.1), so video is forward-only.
    val actionable = !message.pending && !message.failed
    val canQuote = actionable &&
        (message.isImage() || message.isVoice() || message.isVideo() || decoded != null)
    val canForward = actionable &&
        (message.isImage() || message.isVoice() || message.isVideo() || decoded != null)
    val canFavorite = actionable &&
        (message.isImage() || message.isVoice() || decoded != null)

    fun quoteData(): com.tuxunchat.android.data.QuoteData =
        com.tuxunchat.android.data.QuoteData(
            messageId = message.id,
            senderName = if (mine) myName else peer?.shownName ?: "对方",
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
        label = "bubbleHighlight"
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom
    ) {
        if (!mine && peer != null) {
            AvatarBlock(
                displayName = peer.shownName,
                username = peer.username,
                size = 32,
                avatarPath = peer.avatarPath,
                modifier = Modifier.padding(end = 8.dp)
            )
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
                                onLongPress = { menuOpen = true }
                            )
                        } else if (message.isImage()) {
                            ImageBubbleContent(
                                app = app,
                                message = message,
                                peerKey = peerKey,
                                onOpenImage = onOpenImage,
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
                                Text(
                                    text = plain ?: "这条消息解不开（对方可能换了密钥）",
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
                            ForwardedCaption(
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
                contentDescription = "已送达",
                modifier = Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            BubbleState.READ -> Icon(
                Icons.Filled.DoneAll,
                contentDescription = "已读",
                modifier = Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            BubbleState.FAILED -> IconButton(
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
    onLongPress: () -> Unit = {}
) {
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
                BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap()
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
                            contentDescription = "播放视频",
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
                    "视频解不开",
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
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .background(
                if (selected) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
                } else {
                    Color.Transparent
                }
            )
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
                    contentDescription = "已选",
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
                "已选 $count 条",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                val enabled = count > 0
                androidx.compose.material3.TextButton(
                    onClick = onForward,
                    enabled = enabled
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null)
                    Text("转发", modifier = Modifier.padding(start = 6.dp))
                }
                androidx.compose.material3.TextButton(
                    onClick = onFavorite,
                    enabled = enabled
                ) {
                    Icon(Icons.Filled.Star, contentDescription = null)
                    Text("收藏", modifier = Modifier.padding(start = 6.dp))
                }
                androidx.compose.material3.TextButton(
                    onClick = onDelete,
                    enabled = enabled,
                    colors = androidx.compose.material3.ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Icon(Icons.Filled.Delete, contentDescription = null)
                    Text("删除", modifier = Modifier.padding(start = 6.dp))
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
    onLongPress: () -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    val playback by app.voicePlayer.state.collectAsState()
    val playedIds by app.chatStore.playedVoiceIds.collectAsState()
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

    fun markPlayed() {
        if (!mine) {
            scope.launch { app.chatStore.markVoicePlayed(message.id) }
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
    onPickEmoji: (String) -> Unit,
    onSendVoice: (audioBytes: ByteArray, durationSec: Int) -> Unit,
    onTooShortVoice: () -> Unit,
    haptics: com.tuxunchat.android.util.Haptics? = null,
    quoteSender: String? = null,
    quoteSummary: String? = null,
    onClearQuote: () -> Unit = {}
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
    val pressingState = remember { mutableStateOf(false) }

    fun completeSend() {
        val result = recorder.finish()
        pressingState.value = false
        cancelArmedState.value = false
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

    fun toggleVoiceMode() {
        haptics?.perform(com.tuxunchat.android.util.HapticLevel.L1)
        voiceMode = !voiceMode
        if (voiceMode) {
            if (attachOpen) onToggleAttach()
            if (emojiOpen) onToggleEmoji()
            if (!micGranted && !deniedGuide) {
                permissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    fun pressStart() {
        if (blockedReason != null) return
        if (!micGranted) {
            // Ask once through the system dialog; after a refusal the
            // guide row below is the way in — no repeated nagging.
            if (!deniedGuide) {
                permissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
            } else {
                deniedGuide = true
            }
            return
        }
        if (recorder.start()) {
            pressingState.value = true
            cancelArmedState.value = false
            haptics?.perform(com.tuxunchat.android.util.HapticLevel.L1)
        }
    }

    fun pressRelease() {
        if (!pressingState.value) return
        pressingState.value = false
        val action = com.tuxunchat.android.util.VoiceLogic.onRelease(
            recorder.state.value.elapsedMs, cancelArmedState.value
        )
        cancelArmedState.value = false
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
                            .padding(horizontal = 16.dp, vertical = 6.dp)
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
                            "${quoteSender ?: ""}：$quoteSummary",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = onClearQuote,
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = "取消引用",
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
                val armed = cancelArmedState.value
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = if (armed) {
                        MaterialTheme.colorScheme.errorContainer
                    } else {
                        MaterialTheme.colorScheme.primaryContainer
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(vertical = 12.dp)
                    ) {
                        LiveWaveform(amplitude = recording.amplitude, armed = armed)
                        Text(
                            com.tuxunchat.android.util.VoiceLogic.clockLabel(recording.elapsedMs),
                            style = MaterialTheme.typography.titleLarge,
                            color = if (armed) {
                                MaterialTheme.colorScheme.onErrorContainer
                            } else {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            }
                        )
                        Text(
                            if (armed) "松开手指，取消发送" else "松开结束，上滑取消",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (armed) {
                                MaterialTheme.colorScheme.onErrorContainer
                            } else {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            }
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
                        "麦克风权限没开，去设置里打开才能发语音",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    androidx.compose.material3.TextButton(onClick = {
                        val intent = android.content.Intent(
                            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            android.net.Uri.fromParts("package", context.packageName, null)
                        ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        runCatching { context.startActivity(intent) }
                    }) { Text("去设置") }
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
                        contentDescription = if (voiceMode) "切回键盘" else "切到语音"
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
                                                    cancelArmedState.value =
                                                        com.tuxunchat.android.util.VoiceLogic
                                                            .cancelArmed(dragUpDp)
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
                            "按住 说话",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                } else {
                    IconButton(
                        onClick = onToggleEmoji,
                        enabled = blockedReason == null
                    ) {
                        Icon(Icons.Filled.Mood, contentDescription = "表情")
                    }
                    TextField(
                        value = input,
                        onValueChange = onInputChange,
                        enabled = blockedReason == null,
                        placeholder = { Text("发消息") },
                        shape = RoundedCornerShape(24.dp),
                        colors = TextFieldDefaults.colors(
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            disabledIndicatorColor = Color.Transparent
                        ),
                        maxLines = 5,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.width(4.dp))
                if (!voiceMode && input.text.isNotBlank() && blockedReason == null) {
                    // WeChat-style send affordance, as a real M3 pill
                    // button: it only appears (lit) when there is text.
                    androidx.compose.material3.Button(
                        onClick = onSend,
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            horizontal = 18.dp, vertical = 0.dp
                        ),
                        modifier = Modifier.height(40.dp)
                    ) {
                        Text("发送")
                    }
                } else {
                    IconButton(
                        onClick = onToggleAttach,
                        enabled = blockedReason == null
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = "附件")
                    }
                }
            }
            AnimatedVisibility(
                visible = attachOpen && blockedReason == null && !voiceMode,
                enter = expandVertically(spring()),
                exit = shrinkVertically(spring())
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(28.dp)
                ) {
                    AttachItem(
                        icon = { Icon(Icons.Filled.PhotoLibrary, contentDescription = null, modifier = Modifier.size(28.dp)) },
                        label = "相册",
                        onClick = onPickAlbum
                    )
                    AttachItem(
                        icon = { Icon(Icons.Filled.CameraAlt, contentDescription = null, modifier = Modifier.size(28.dp)) },
                        label = "拍摄",
                        onClick = onTakePhoto
                    )
                    AttachItem(
                        icon = { Icon(Icons.Filled.VideoLibrary, contentDescription = null, modifier = Modifier.size(28.dp)) },
                        label = "视频",
                        onClick = onPickVideo
                    )
                    AttachItem(
                        icon = { Icon(Icons.Filled.Videocam, contentDescription = null, modifier = Modifier.size(28.dp)) },
                        label = "拍视频",
                        onClick = onRecordVideo
                    )
                }
            }
            AnimatedVisibility(
                visible = emojiOpen && blockedReason == null && !voiceMode,
                enter = expandVertically(spring()),
                exit = shrinkVertically(spring())
            ) {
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
                                .combinedClickable(onClick = { onPickEmoji(emoji) }),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(emoji, style = MaterialTheme.typography.headlineSmall)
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
