package com.tuxunchat.android.ui.chats

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.LocalMessage
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.util.HapticLevel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

/** One attachment entry of the chat-files page (§17.6). */
private data class FileEntry(
    val id: String,
    val kind: Kind,
    val createdMs: Long,
    val durationSec: Int,
    val monthLabel: String
) {
    enum class Kind { IMAGE, VIDEO, VOICE }
}

private fun monthLabel(createdMs: Long, zone: ZoneId): String {
    val date = Instant.ofEpochMilli(createdMs).atZone(zone)
    return "${date.year}-${date.monthValue.toString().padStart(2, '0')}"
}

private fun dayLabel(createdMs: Long, zone: ZoneId): String =
    Instant.ofEpochMilli(createdMs).atZone(zone)
        .format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))

/**
 * Chat files for a one-to-one conversation (§17.6): every image,
 * video and voice message of this conversation, newest first,
 * grouped by month. Tapping reuses the chat's own viewers/player.
 */
@Composable
fun ChatFilesScreen(
    app: TuxunChatApp,
    myProfile: Profile,
    peerId: String,
    onOpenImage: () -> Unit,
    onOpenVideo: () -> Unit,
    onBack: () -> Unit
) {
    val allMessages by app.chatStore.messages.collectAsState()
    val storeLoaded by app.chatStore.loaded.collectAsState()
    var peerKey by remember { mutableStateOf<ByteArray?>(null) }
    LaunchedEffect(peerId) {
        peerKey = if (peerId == myProfile.id) {
            myProfile.publicKey.takeIf { it.isNotBlank() }?.let {
                runCatching { java.util.Base64.getDecoder().decode(it) }.getOrNull()
            }
        } else {
            app.chat.peerPublicKey(peerId)
        }
    }
    val zone = remember { ZoneId.systemDefault() }
    val messages = remember(allMessages, peerId) {
        allMessages.filter {
            // §65 F1: temp-room rows never surface here — the room's
            // media lives and dies inside the room (§59.17); this
            // list's viewer opens with saveAllowed=true, so a room
            // image listed here would bypass the sender's
            // allow_save choice entirely. Same filter as the
            // history screen.
            it.peerId(myProfile.id) == peerId && it.tempId == null &&
                (it.isImage() || it.isVideo() || it.isVoice() || it.isSticker())
        }.sortedByDescending { it.createdMs }
    }
    val byId = remember(messages) { messages.associateBy { it.id } }

    DetailScaffold(title = stringResource(R.string.chat_info_files), onBack = onBack) { padding ->
        when {
            !storeLoaded -> Box(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center
            ) { CircularProgressIndicator() }
            messages.isEmpty() -> Box(modifier = Modifier.padding(padding)) {
                EmptyState(
                    icon = Icons.Filled.Mic,
                    title = stringResource(R.string.chat_files_empty)
                )
            }
            else -> FileList(
                entries = messages.map { message ->
                    FileEntry(
                        id = message.id,
                        kind = when {
                            message.isVideo() -> FileEntry.Kind.VIDEO
                            message.isVoice() -> FileEntry.Kind.VOICE
                            else -> FileEntry.Kind.IMAGE
                        },
                        createdMs = message.createdMs,
                        durationSec = when {
                            message.isVideo() -> app.messageCrypto
                                .parseVideoPayload(message.ciphertext)?.durationSec ?: 0
                            message.isVoice() -> app.messageCrypto
                                .parseVoicePayload(message.ciphertext)?.durationSec ?: 0
                            else -> 0
                        },
                        monthLabel = monthLabel(message.createdMs, zone)
                    )
                },
                zone = zone,
                thumbLoader = { entry ->
                    val message = byId[entry.id]
                    val key = peerKey
                    when {
                        message == null || key == null -> null
                        entry.kind == FileEntry.Kind.VIDEO ->
                            app.chat.videoThumbBytes(message, key)
                        entry.kind == FileEntry.Kind.IMAGE ->
                            if (message.isSticker()) {
                                app.chat.stickerPlainBytes(message, key)
                            } else {
                                app.chat.imagePlainBytes(message, key)
                            }
                        else -> null
                    }
                },
                onOpen = { entry ->
                    // Audit U8: report success/failure so a tap that
                    // cannot open anything is not silent.
                    val message = byId[entry.id] ?: return@FileList false
                    val key = peerKey ?: return@FileList false
                    app.haptics.perform(HapticLevel.L1)
                    when (entry.kind) {
                        FileEntry.Kind.IMAGE -> {
                            val bytes = if (message.isSticker()) {
                                app.chat.stickerPlainBytes(message, key)
                            } else {
                                app.chat.imagePlainBytes(message, key)
                            }
                            val bitmap = bytes?.let {
                                runCatching {
                                    com.tuxunchat.android.util.ImageShrink.decodeBounded(it, 2048)
                                }.getOrNull()
                            }
                            if (bitmap != null) {
                                ImageViewerState.open(
                                    bitmap = bitmap.asImageBitmap(),
                                    bytes = null,
                                    saveAllowed = true,
                                    title = "",
                                    secure = false
                                )
                                onOpenImage()
                                true
                            } else {
                                false
                            }
                        }
                        FileEntry.Kind.VIDEO -> {
                            val bytes = app.chat.videoPlainBytes(message, key)
                            if (bytes != null) {
                                VideoPlayerState.bytes = bytes
                                onOpenVideo()
                                true
                            } else {
                                false
                            }
                        }
                        FileEntry.Kind.VOICE -> {
                            val bytes = app.chat.voicePlainBytes(message, key)
                            if (bytes != null) {
                                app.voicePlayer.toggle(message.id, bytesProvider = { bytes })
                                true
                            } else {
                                false
                            }
                        }
                    }
                },
                modifier = Modifier.padding(padding)
            )
        }
    }
}

/** Chat files for a group conversation (§17.6): same page, group pipeline. */
@Composable
fun GroupChatFilesScreen(
    app: TuxunChatApp,
    groupId: String,
    onOpenImage: () -> Unit,
    onOpenVideo: () -> Unit,
    onBack: () -> Unit
) {
    val allMessages by app.groupStore.messages.collectAsState()
    val storeLoaded by app.groupStore.loaded.collectAsState()
    val zone = remember { ZoneId.systemDefault() }
    val messages = remember(allMessages, groupId) {
        allMessages.filter {
            it.groupId == groupId &&
                (it.isImage() || it.isVideo() || it.isVoice() || it.isSticker())
        }.sortedByDescending { it.createdMs }
    }
    val byId = remember(messages) { messages.associateBy { it.id } }

    DetailScaffold(title = stringResource(R.string.chat_info_files), onBack = onBack) { padding ->
        when {
            !storeLoaded -> Box(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center
            ) { CircularProgressIndicator() }
            messages.isEmpty() -> Box(modifier = Modifier.padding(padding)) {
                EmptyState(
                    icon = Icons.Filled.Mic,
                    title = stringResource(R.string.chat_files_empty)
                )
            }
            else -> FileList(
                entries = messages.map { message ->
                    FileEntry(
                        id = message.id,
                        kind = when {
                            message.isVideo() -> FileEntry.Kind.VIDEO
                            message.isVoice() -> FileEntry.Kind.VOICE
                            else -> FileEntry.Kind.IMAGE
                        },
                        createdMs = message.createdMs,
                        durationSec = when {
                            message.isVideo() -> app.messageCrypto
                                .parseGroupVideoPayload(message.ciphertext)?.durationSec ?: 0
                            message.isVoice() -> app.messageCrypto
                                .parseGroupVoicePayload(message.ciphertext)?.durationSec ?: 0
                            else -> 0
                        },
                        monthLabel = monthLabel(message.createdMs, zone)
                    )
                },
                zone = zone,
                thumbLoader = { entry ->
                    val message = byId[entry.id]
                    when {
                        message == null -> null
                        entry.kind == FileEntry.Kind.VIDEO ->
                            app.groups.videoThumbBytes(message)
                        entry.kind == FileEntry.Kind.IMAGE ->
                            if (message.isSticker()) {
                                app.groups.stickerPlainBytes(message)
                            } else {
                                app.groups.imagePlainBytes(message)
                            }
                        else -> null
                    }
                },
                onOpen = { entry ->
                    // Audit U8: same success/failure contract as the
                    // one-to-one page.
                    val message = byId[entry.id] ?: return@FileList false
                    app.haptics.perform(HapticLevel.L1)
                    when (entry.kind) {
                        FileEntry.Kind.IMAGE -> {
                            val bytes = if (message.isSticker()) {
                                app.groups.stickerPlainBytes(message)
                            } else {
                                app.groups.imagePlainBytes(message)
                            }
                            val bitmap = bytes?.let {
                                runCatching {
                                    com.tuxunchat.android.util.ImageShrink.decodeBounded(it, 2048)
                                }.getOrNull()
                            }
                            if (bitmap != null) {
                                ImageViewerState.open(
                                    bitmap = bitmap.asImageBitmap(),
                                    bytes = null,
                                    saveAllowed = true,
                                    title = "",
                                    secure = false
                                )
                                onOpenImage()
                                true
                            } else {
                                false
                            }
                        }
                        FileEntry.Kind.VIDEO -> {
                            val bytes = app.groups.videoPlainBytes(message)
                            if (bytes != null) {
                                VideoPlayerState.bytes = bytes
                                onOpenVideo()
                                true
                            } else {
                                false
                            }
                        }
                        FileEntry.Kind.VOICE -> {
                            val bytes = app.groups.voicePlainBytes(message)
                            if (bytes != null) {
                                app.voicePlayer.toggle(message.id, bytesProvider = { bytes })
                                true
                            } else {
                                false
                            }
                        }
                    }
                },
                modifier = Modifier.padding(padding)
            )
        }
    }
}

/** Month-grouped attachment list shared by both chat-files pages. */
@Composable
private fun FileList(
    entries: List<FileEntry>,
    zone: ZoneId,
    thumbLoader: suspend (FileEntry) -> ByteArray?,
    // Audit U8: true when the tap actually opened/played something.
    onOpen: suspend (FileEntry) -> Boolean,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val openFailedText = stringResource(R.string.chat_files_open_failed)
    val grouped = remember(entries) { entries.groupBy { it.monthLabel } }
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        for ((month, monthEntries) in grouped) {
            item(key = "h-$month") {
                Text(
                    month,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(vertical = 4.dp)
                )
            }
            items(monthEntries, key = { it.id }) { entry ->
                FileRow(
                    entry = entry,
                    zone = zone,
                    thumbLoader = thumbLoader,
                    onClick = {
                        scope.launch {
                            if (!onOpen(entry)) {
                                android.widget.Toast.makeText(
                                    context, openFailedText,
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun FileRow(
    entry: FileEntry,
    zone: ZoneId,
    thumbLoader: suspend (FileEntry) -> ByteArray?,
    onClick: () -> Unit
) {
    var thumb by remember(entry.id) { mutableStateOf<ByteArray?>(null) }
    // Audit U8: distinguish "still loading" from "load finished
    // with nothing" — the row used to spin forever on a failed
    // thumbnail.
    var thumbDone by remember(entry.id) { mutableStateOf(false) }
    LaunchedEffect(entry.id) {
        if (entry.kind != FileEntry.Kind.VOICE) {
            thumb = thumbLoader(entry)
            thumbDone = true
        }
    }
    val bitmap = remember(thumb) {
        thumb?.let {
            runCatching {
                // §64 F4: bounded decode like every other surface
                // (§54 F2) — a fixed inSampleSize does not cap the
                // output edge, and §59.3 originals can be huge.
                com.tuxunchat.android.util.ImageShrink.decodeBounded(it, 512)
                    ?.asImageBitmap()
            }.getOrNull()
        }
    }
    Surface(
        shape = RoundedCornerShape(16.dp),
        // §28.3: file rows are cards on the page ground — the card
        // tone, or they would blend into the ground colour.
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                when {
                    bitmap != null -> Image(
                        bitmap = bitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    entry.kind == FileEntry.Kind.VOICE -> Icon(
                        Icons.Filled.Mic,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    thumbDone -> Icon(
                        Icons.Filled.BrokenImage,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    else -> CircularProgressIndicator(modifier = Modifier.size(20.dp))
                }
                if (entry.kind == FileEntry.Kind.VIDEO) {
                    Icon(
                        Icons.Filled.PlayArrow,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Column(modifier = Modifier.padding(start = 12.dp)) {
                Text(
                    when (entry.kind) {
                        FileEntry.Kind.IMAGE ->
                            stringResource(R.string.main_summary_image)
                        FileEntry.Kind.VIDEO ->
                            stringResource(R.string.main_summary_video)
                        FileEntry.Kind.VOICE ->
                            stringResource(R.string.main_summary_voice)
                    },
                    style = MaterialTheme.typography.bodyLarge
                )
                Text(
                    buildString {
                        append(dayLabel(entry.createdMs, zone))
                        if (entry.durationSec > 0) {
                            append(" · ")
                            append(
                                com.tuxunchat.android.util.VideoLimits
                                    .durationLabel(entry.durationSec)
                            )
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
