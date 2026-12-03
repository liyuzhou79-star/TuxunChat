package com.tuxunchat.android.ui.chats

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DynamicFeed
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.MergedMediaLoader
import com.tuxunchat.android.data.MergedRecord
import com.tuxunchat.android.data.MergeItem
import com.tuxunchat.android.data.MergeForwardLogic
import java.time.ZoneId

/**
 * In-memory hand-off for the merged-record detail page (§112.1):
 * a record is plain data, but its media pointers can only be
 * opened by the conversation that received the record — the loader
 * closes over that conversation's key. The same State-object
 * pattern as ImageViewerState / VideoPlayerState: the page reads
 * the record here, and MainActivity clears it when the page is
 * left so a stale record never shows on the next open.
 */
object MergedRecordState {
    var record: MergedRecord? = null
    var loader: MergedMediaLoader? = null

    fun open(record: MergedRecord, loader: MergedMediaLoader) {
        this.record = record
        this.loader = loader
    }

    fun clear() {
        record = null
        loader = null
    }
}

/**
 * The merged-forward record detail (§112.1): one row per item in
 * the order it was forwarded, each with its sender name and time.
 * Text reads as-is; images open in the full-screen viewer;
 * voice plays in place through the app's single voice player;
 * video opens in the full-screen player. A row whose bytes fail
 * to load says so in plain words instead of showing a dead card.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MergedRecordScreen(
    app: TuxunChatApp,
    onBack: () -> Unit,
    onOpenImage: () -> Unit,
    onOpenVideo: () -> Unit
) {
    val record = MergedRecordState.record
    val loader = MergedRecordState.loader
    val titleText = stringResource(R.string.merge_record_title)
    val failedText = stringResource(R.string.merge_record_media_failed)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(titleText) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.common_back)
                        )
                    }
                }
            )
        }
    ) { padding ->
        if (record == null || loader == null) {
            // The hand-off was cleared (or the page was opened
            // without one): a plain empty state, never a crash.
            com.tuxunchat.android.ui.common.EmptyState(
                icon = Icons.Filled.DynamicFeed,
                title = stringResource(R.string.merge_record_media_failed),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    horizontal = 16.dp,
                    vertical = 12.dp
                ),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                item {
                    val subtitle = if (record.sourceName.isNullOrBlank()) {
                        stringResource(
                            R.string.merge_record_subtitle_no_source,
                            record.items.size
                        )
                    } else {
                        stringResource(
                            R.string.merge_record_subtitle,
                            record.sourceName,
                            record.items.size
                        )
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }
                itemsIndexed(
                    record.items,
                    key = { index, _ -> index }
                ) { index, item ->
                    MergeRecordRow(
                        app = app,
                        record = record,
                        index = index,
                        item = item,
                        loader = loader,
                        failedText = failedText,
                        onOpenImage = onOpenImage,
                        onOpenVideo = onOpenVideo
                    )
                    if (index < record.items.lastIndex) {
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MergeRecordRow(
    app: TuxunChatApp,
    record: MergedRecord,
    index: Int,
    item: MergeItem,
    loader: MergedMediaLoader,
    failedText: String,
    onOpenImage: () -> Unit,
    onOpenVideo: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = item.senderName,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f, fill = false)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = com.tuxunchat.android.data.ChatLogic.separatorLabel(
                    item.sentMs,
                    ZoneId.systemDefault(),
                    System.currentTimeMillis()
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        when (item.type) {
            MergeForwardLogic.ITEM_TEXT -> {
                Text(
                    text = item.body ?: "",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            MergeForwardLogic.ITEM_IMAGE -> {
                MergeRecordImageRow(
                    app = app,
                    record = record,
                    index = index,
                    item = item,
                    loader = loader,
                    failedText = failedText,
                    onOpenImage = onOpenImage
                )
            }
            MergeForwardLogic.ITEM_VOICE -> {
                MergeRecordVoiceRow(
                    app = app,
                    record = record,
                    index = index,
                    item = item,
                    loader = loader,
                    failedText = failedText
                )
            }
            MergeForwardLogic.ITEM_VIDEO -> {
                MergeRecordVideoRow(
                    app = app,
                    record = record,
                    index = index,
                    item = item,
                    loader = loader,
                    failedText = failedText,
                    onOpenVideo = onOpenVideo
                )
            }
            else -> {
                Text(
                    text = failedText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun MergeRecordImageRow(
    app: TuxunChatApp,
    record: MergedRecord,
    index: Int,
    item: MergeItem,
    loader: MergedMediaLoader,
    failedText: String,
    onOpenImage: () -> Unit
) {
    var retryTick by remember(record.messageId, index) { mutableIntStateOf(0) }
    var bytes by remember(record.messageId, index) { mutableStateOf<ByteArray?>(null) }
    var failed by remember(record.messageId, index) { mutableStateOf(false) }
    val imageDescText = stringResource(R.string.chat_image_desc)

    LaunchedEffect(record.messageId, index, retryTick) {
        failed = false
        val loaded = item.pointer?.let { loader.imageBytes(it) }
        if (loaded == null) {
            failed = true
        } else {
            bytes = loaded
        }
    }

    val bitmap = remember(bytes) {
        bytes?.let {
            runCatching {
                com.tuxunchat.android.util.ImageShrink
                    .decodeBounded(it, 512)?.asImageBitmap()
            }.getOrNull()
        }
    }

    Box(
        modifier = Modifier
            .size(width = 180.dp, height = 180.dp)
            .clip(RoundedCornerShape(20.dp))
            .clickable {
                if (bitmap != null) {
                    val full = bytes?.let {
                        runCatching {
                            com.tuxunchat.android.util.ImageShrink
                                .decodeBounded(it, 2048)?.asImageBitmap()
                        }.getOrNull()
                    }
                    ImageViewerState.open(
                        bitmap = full ?: bitmap,
                        bytes = bytes,
                        saveAllowed = true,
                        title = imageDescText,
                        secure = false
                    )
                    onOpenImage()
                } else if (failed) {
                    retryTick++
                }
            },
        contentAlignment = Alignment.Center
    ) {
        when {
            bitmap != null -> {
                Image(
                    bitmap = bitmap,
                    contentDescription = imageDescText,
                    modifier = Modifier.fillMaxSize()
                )
            }
            failed -> {
                Text(
                    text = failedText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            else -> {
                CircularProgressIndicator()
            }
        }
    }
}

@Composable
private fun MergeRecordVoiceRow(
    app: TuxunChatApp,
    record: MergedRecord,
    index: Int,
    item: MergeItem,
    loader: MergedMediaLoader,
    failedText: String
) {
    val clipId = "merge:${record.messageId}:$index"
    val playback by app.voicePlayer.state.collectAsState()
    var bytes by remember(record.messageId, index) { mutableStateOf<ByteArray?>(null) }
    var loading by remember(record.messageId, index) { mutableStateOf(false) }
    var failed by remember(record.messageId, index) { mutableStateOf(false) }
    val isMine = playback.messageId == clipId
    // The bubble's own label (§11.3): seconds with the ″ mark.
    val durationText = "${item.durationSec ?: 0}″"
    val scope = rememberCoroutineScope()

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = {
                if (loading) return@IconButton
                if (bytes != null) {
                    app.voicePlayer.toggle(clipId) { bytes }
                    return@IconButton
                }
                // First tap loads the clip, then plays it — the
                // bytes live only for this row's lifetime.
                loading = true
                failed = false
                scope.launch {
                    val loaded = item.pointer?.let { loader.voiceBytes(it) }
                    loading = false
                    if (loaded == null) {
                        failed = true
                    } else {
                        bytes = loaded
                        app.voicePlayer.toggle(clipId) { loaded }
                    }
                }
            }
        ) {
            when {
                loading -> CircularProgressIndicator(
                    modifier = Modifier.size(20.dp)
                )
                isMine && playback.playing -> Icon(
                    Icons.Filled.Stop,
                    contentDescription = null
                )
                else -> Icon(
                    Icons.Filled.PlayArrow,
                    contentDescription = null
                )
            }
        }
        Text(
            text = if (failed) failedText else durationText,
            style = MaterialTheme.typography.bodyMedium,
            color = if (failed) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                MaterialTheme.colorScheme.onSurface
            }
        )
    }
}

@Composable
private fun MergeRecordVideoRow(
    app: TuxunChatApp,
    record: MergedRecord,
    index: Int,
    item: MergeItem,
    loader: MergedMediaLoader,
    failedText: String,
    onOpenVideo: () -> Unit
) {
    var retryTick by remember(record.messageId, index) { mutableIntStateOf(0) }
    var thumbBytes by remember(record.messageId, index) { mutableStateOf<ByteArray?>(null) }
    var failed by remember(record.messageId, index) { mutableStateOf(false) }
    val videoDescText = stringResource(R.string.chat_video_desc)
    val scope = rememberCoroutineScope()

    LaunchedEffect(record.messageId, index, retryTick) {
        failed = false
        val loaded = item.pointer?.let { loader.videoThumbBytes(it) }
        if (loaded == null) {
            failed = true
        } else {
            thumbBytes = loaded
        }
    }

    val thumb = remember(thumbBytes) {
        thumbBytes?.let {
            runCatching {
                com.tuxunchat.android.util.ImageShrink
                    .decodeBounded(it, 512)?.asImageBitmap()
            }.getOrNull()
        }
    }

    Box(
        modifier = Modifier
            .size(width = 180.dp, height = 180.dp)
            .clip(RoundedCornerShape(20.dp))
            .clickable {
                if (thumb != null) {
                    scope.launch {
                        val loaded = item.pointer?.let { loader.videoBytes(it) }
                        if (loaded != null) {
                            VideoPlayerState.bytes = loaded
                            onOpenVideo()
                        } else {
                            failed = true
                        }
                    }
                } else if (failed) {
                    retryTick++
                }
            },
        contentAlignment = Alignment.Center
    ) {
        when {
            thumb != null -> {
                Image(
                    bitmap = thumb,
                    contentDescription = videoDescText,
                    modifier = Modifier.fillMaxSize()
                )
                Icon(
                    Icons.Filled.PlayArrow,
                    contentDescription = videoDescText,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(48.dp)
                )
                Text(
                    text = com.tuxunchat.android.util.VideoLimits.durationLabel(item.durationSec ?: 0),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                )
            }
            failed -> {
                Text(
                    text = failedText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            else -> {
                CircularProgressIndicator()
            }
        }
    }
}
