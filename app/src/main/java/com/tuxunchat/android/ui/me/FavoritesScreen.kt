package com.tuxunchat.android.ui.me

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.TextSnippet
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.ChatLogic
import com.tuxunchat.android.data.FavoriteEntry
import com.tuxunchat.android.data.FavoritesLogic
import com.tuxunchat.android.ui.chats.ImageViewerState
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.util.HapticLevel
import com.tuxunchat.android.util.VoiceLogic
import java.time.ZoneId
import kotlinx.coroutines.launch

/**
 * Favorites page (design card §12.4): my saved texts, images and
 * voice clips, newest first. Everything here is a local plaintext
 * copy — the page says so at the top, in plain words.
 */
@Composable
fun FavoritesScreen(
    app: TuxunChatApp,
    onOpenChat: (String) -> Unit,
    onOpenGroupChat: (String) -> Unit,
    onOpenImage: () -> Unit,
    onBack: () -> Unit
) {
    val entries by app.favorites.entries.collectAsState()
    // Local search over the favorites (§18.14).
    var favQuery by remember { mutableStateOf("") }
    val shownEntries = remember(entries, favQuery) {
        val q = favQuery.trim()
        if (q.isEmpty()) {
            entries
        } else {
            entries.filter { entry ->
                com.tuxunchat.android.data.SearchLogic.matches(entry.body, q) ||
                    com.tuxunchat.android.data.SearchLogic.matches(entry.sourceName, q) ||
                    com.tuxunchat.android.data.SearchLogic.matches(entry.senderName, q)
            }
        }
    }
    val removedText = stringResource(R.string.favorites_removed)
    val undoText = stringResource(R.string.favorites_undo)
    val loaded by app.favorites.loaded.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val zone = remember { ZoneId.systemDefault() }
    val timeLabels = com.tuxunchat.android.ui.common.rememberTimeLabels()

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) }
    ) { _ ->
        DetailScaffold(title = stringResource(R.string.favorites_title), onBack = onBack) { padding ->
            when {
                !loaded -> Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                    contentAlignment = Alignment.Center
                ) { CircularProgressIndicator() }
                entries.isEmpty() -> Box(modifier = Modifier.padding(padding)) {
                    EmptyState(
                        icon = Icons.Filled.Star,
                        title = stringResource(R.string.favorites_empty_title),
                        subtitle = stringResource(R.string.favorites_empty_sub)
                    )
                }
                else -> LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item(key = "search") {
                        androidx.compose.material3.OutlinedTextField(
                            value = favQuery,
                            onValueChange = { favQuery = it },
                            placeholder = {
                                Text(stringResource(com.tuxunchat.android.R.string.favorites_search_hint))
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Filled.Search,
                                    contentDescription = null
                                )
                            },
                            singleLine = true,
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    item(key = "note") {
                        Text(
                            stringResource(R.string.favorites_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    // Audit U17: a search with no hits showed just
                    // the search box and the note — add the words.
                    if (favQuery.isNotBlank() && shownEntries.isEmpty()) {
                        item(key = "nohits") {
                            Text(
                                stringResource(R.string.favorites_search_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 12.dp)
                            )
                        }
                    }
                    items(shownEntries, key = { it.id }) { entry ->
                        FavoriteCard(
                            app = app,
                            entry = entry,
                            timeLabel = ChatLogic.listTimeLabel(
                                entry.originalCreatedMs, zone,
                                System.currentTimeMillis(), timeLabels
                            ),
                            onOpenSource = {
                                app.haptics.perform(HapticLevel.L1)
                                if (entry.sourceKind == FavoriteEntry.SOURCE_GROUP) {
                                    onOpenGroupChat(entry.sourceId)
                                } else {
                                    onOpenChat(entry.sourceId)
                                }
                            },
                            onOpenImage = onOpenImage,
                            onDelete = {
                                scope.launch {
                                    // Keep the bytes in memory so undo
                                    // can restore the attachment file.
                                    val bytes = app.favorites.attachmentBytes(entry)
                                    app.favorites.remove(entry.id)
                                    app.haptics.perform(HapticLevel.L2)
                                    val result = snackbar.showSnackbar(
                                        message = removedText,
                                        actionLabel = undoText
                                    )
                                    if (result == SnackbarResult.ActionPerformed) {
                                        app.favorites.add(entry, bytes)
                                    }
                                }
                            },
                            modifier = Modifier.animateItem()
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FavoriteCard(
    app: TuxunChatApp,
    entry: FavoriteEntry,
    timeLabel: String,
    onOpenSource: () -> Unit,
    onOpenImage: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = when (entry.kind) {
                        FavoriteEntry.KIND_IMAGE -> Icons.Filled.Image
                        FavoriteEntry.KIND_VOICE -> Icons.Filled.Mic
                        else -> Icons.Filled.TextSnippet
                    },
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    when (entry.kind) {
                        FavoriteEntry.KIND_IMAGE -> stringResource(R.string.favorites_kind_image)
                        FavoriteEntry.KIND_VOICE -> stringResource(R.string.favorites_kind_voice)
                        else -> stringResource(R.string.favorites_kind_text)
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.weight(1f))
                // Default IconButton size (48dp) is the touch target;
                // do not shrink it (design card §14.1).
                IconButton(onClick = onOpenSource) {
                    Icon(
                        Icons.Filled.OpenInNew,
                        contentDescription = stringResource(R.string.favorites_open_source),
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        Icons.Filled.Delete,
                        contentDescription = stringResource(R.string.favorites_remove),
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
            when (entry.kind) {
                FavoriteEntry.KIND_IMAGE -> FavoriteImageContent(app, entry, onOpenImage)
                FavoriteEntry.KIND_VOICE -> FavoriteVoiceContent(app, entry)
                else -> {
                    // §67 F3: a spoiler favorite renders under the
                    // spoiler cover (tap to reveal, this viewing
                    // only) — the stored body is never plain text
                    // on this page either.
                    val favSpoilerRanges = remember(entry.id, entry.spoiler) {
                        com.tuxunchat.android.data.TextEnvelope
                            .parseRangeList(entry.spoiler)
                    }
                    if (favSpoilerRanges.isNotEmpty()) {
                        com.tuxunchat.android.util.SpoilerText(
                            text = entry.body,
                            ranges = favSpoilerRanges,
                            style = MaterialTheme.typography.bodyLarge
                        )
                    } else {
                        var expanded by remember(entry.id) { mutableStateOf(false) }
                        Text(
                            text = entry.body,
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = if (expanded) Int.MAX_VALUE else 4,
                            modifier = Modifier.clickable { expanded = !expanded }
                        )
                    }
                }
            }
            Text(
                "${FavoritesLogic.sourceLabel(entry)} · $timeLabel",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun FavoriteImageContent(
    app: TuxunChatApp,
    entry: FavoriteEntry,
    onOpenImage: () -> Unit
) {
    // Audit P9: the attachment bytes used to be read from disk
    // synchronously inside remember, on the composition thread;
    // load them asynchronously like every other bubble does.
    var bytes by remember(entry.id) {
        androidx.compose.runtime.mutableStateOf<ByteArray?>(null)
    }
    LaunchedEffect(entry.id) {
        bytes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            app.favorites.attachmentBytes(entry)
        }
    }
    val imageTitle = stringResource(R.string.favorites_image_title)
    val bitmap = remember(bytes) {
        bytes?.let {
            try {
                // Audit P4: bounded decode for the 180dp cell.
                com.tuxunchat.android.util.ImageShrink.decodeBounded(it, 512)
                    ?.asImageBitmap()
            } catch (e: Exception) {
                null
            }
        }
    }
    Box(
        modifier = Modifier
            .size(width = 180.dp, height = 180.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable {
                if (bitmap != null) {
                    // §54 F2: viewer gets the near-original 2048
                    // decode, not this cell's 512 thumbnail.
                    val full = bytes?.let {
                        runCatching {
                            com.tuxunchat.android.util.ImageShrink.decodeBounded(it, 2048)
                                ?.asImageBitmap()
                        }.getOrNull()
                    }
                    // §61 F7: through the single open() door,
                    // with this entry's own bytes (animated
                    // favorites animate; nothing stale sticks).
                    ImageViewerState.open(
                        bitmap = full ?: bitmap,
                        bytes = bytes,
                        saveAllowed = true,
                        title = imageTitle,
                        secure = false
                    )
                    onOpenImage()
                }
            },
        contentAlignment = Alignment.Center
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = stringResource(R.string.favorites_image_title),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    Icons.Filled.BrokenImage,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    stringResource(R.string.favorites_image_missing),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun FavoriteVoiceContent(app: TuxunChatApp, entry: FavoriteEntry) {
    val playback by app.voicePlayer.state.collectAsState()
    val isCurrent = playback.messageId == entry.id
    val bars = remember(entry.id, entry.durationSec) {
        VoiceLogic.waveform(entry.id, entry.durationSec)
    }
    val playedCount = if (isCurrent) {
        VoiceLogic.playedBars(bars, playback.progress)
    } else {
        0
    }
    var failed by remember(entry.id) { mutableStateOf(false) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable {
                failed = false
                app.voicePlayer.toggle(entry.id) {
                    app.favorites.attachmentBytes(entry)
                }
                if (app.favorites.attachmentBytes(entry) == null) failed = true
            }
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        when {
            failed -> Icon(
                Icons.Filled.Error,
                contentDescription = stringResource(R.string.favorites_voice_missing_desc),
                modifier = Modifier.size(22.dp),
                tint = MaterialTheme.colorScheme.error
            )
            isCurrent && playback.playing -> Icon(
                Icons.Filled.Pause,
                contentDescription = stringResource(R.string.favorites_pause),
                modifier = Modifier.size(22.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            else -> Icon(
                Icons.Filled.PlayArrow,
                contentDescription = stringResource(R.string.favorites_play),
                modifier = Modifier.size(22.dp),
                tint = MaterialTheme.colorScheme.primary
            )
        }
        Spacer(Modifier.width(8.dp))
        if (failed) {
            Text(
                stringResource(R.string.favorites_voice_missing),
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
                "${entry.durationSec}″",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
