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
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Mood
import androidx.compose.material.icons.filled.PhotoLibrary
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
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MessageBubble(
    app: TuxunChatApp,
    message: LocalMessage,
    mine: Boolean,
    peer: Profile?,
    peerKey: ByteArray?,
    fresh: Boolean,
    onRetry: () -> Unit,
    onDelete: () -> Unit,
    onOpenImage: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var menuOpen by remember { mutableStateOf(false) }
    val plain: String? = if (!message.isImage() && peerKey != null) {
        remember(message.id, message.ciphertext, peerKey) {
            app.chat.decryptText(message, peerKey)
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
                    if (message.isImage()) {
                        ImageBubbleContent(
                            app = app,
                            message = message,
                            peerKey = peerKey,
                            onOpenImage = onOpenImage
                        )
                    } else {
                        Text(
                            text = plain ?: "这条消息解不开（对方可能换了密钥）",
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
    onOpenImage: () -> Unit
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

// ---- input bar ----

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
    onPickEmoji: (String) -> Unit
) {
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
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.Bottom
            ) {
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
                Spacer(Modifier.width(4.dp))
                if (input.text.isNotBlank() && blockedReason == null) {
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
                visible = attachOpen && blockedReason == null,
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
                }
            }
            AnimatedVisibility(
                visible = emojiOpen && blockedReason == null,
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
