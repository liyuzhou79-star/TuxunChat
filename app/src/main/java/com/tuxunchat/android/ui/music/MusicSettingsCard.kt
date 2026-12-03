package com.tuxunchat.android.ui.music

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.MomentsOutcome
import com.tuxunchat.android.data.MusicLogic
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.ui.common.CardRowColors
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.util.HapticLevel
import com.tuxunchat.android.util.ImageShrink
import com.tuxunchat.android.util.MusicSong
import com.tuxunchat.android.util.MusicSource
import kotlinx.coroutines.launch

/**
 * The "主页音乐" group inside the edit-profile page (§87.3):
 * add / replace / delete, plus the single-page editor — pick an
 * MP3, preview it locally, name it, optionally pick a cover,
 * save. Uploads happen only on save; a failed save keeps the
 * picked file in place so the user can retry.
 */
@Composable
fun MusicSettingsCard(
    app: TuxunChatApp,
    profile: Profile,
    onProfileUpdated: (Profile) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var editorOpen by remember(profile.id) { mutableStateOf(false) }
    // §89.2: the draft is keyed by account like the editor flag —
    // switching accounts never carries a picked song over.
    var pickedBytes by remember(profile.id) { mutableStateOf<ByteArray?>(null) }
    var pickedName by remember(profile.id) { mutableStateOf<String?>(null) }
    var pickedDurationSec by remember(profile.id) { mutableStateOf<Int?>(null) }
    var pickedWarnLarge by remember(profile.id) { mutableStateOf(false) }
    var titleInput by remember(profile.id) { mutableStateOf("") }
    var coverBytes by remember(profile.id) { mutableStateOf<ByteArray?>(null) }
    var coverBitmap by remember(profile.id) { mutableStateOf<ImageBitmap?>(null) }
    var saving by remember { mutableStateOf(false) }
    var error by remember(profile.id) { mutableStateOf<String?>(null) }
    var deleteOpen by remember { mutableStateOf(false) }
    val playback by app.musicPlayer.state.collectAsState()

    fun toast(text: String) {
        android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_SHORT).show()
    }

    val savedText = stringResource(R.string.music_settings_saved)
    val deletedText = stringResource(R.string.music_settings_deleted)
    val notMp3Text = stringResource(R.string.music_settings_not_mp3)
    val tooLargeText = stringResource(R.string.music_settings_too_large)
    val noDurationText = stringResource(R.string.music_settings_no_duration)
    val unreadableText = stringResource(R.string.music_settings_file_unreadable)
    val uploadFailedText = stringResource(R.string.music_settings_upload_failed)
    val needsUpgradeText = stringResource(R.string.music_settings_needs_upgrade)
    val notConfiguredText = stringResource(R.string.me_not_configured)

    fun stopLocalPreview() {
        if (app.musicPlayer.state.value.song?.isLocalPreview == true) {
            app.musicPlayer.stop()
        }
    }

    fun clearDraft() {
        pickedBytes = null
        pickedName = null
        pickedDurationSec = null
        pickedWarnLarge = false
        titleInput = ""
        coverBytes = null
        coverBitmap = null
        error = null
    }

    fun discardDraft() {
        stopLocalPreview()
        clearDraft()
    }

    fun resetEditor() {
        // §88 F-M4: a cancelled editor must not leave its preview
        // playing in the background — the notification would open
        // a fullscreen page for a song that was never saved.
        // Cancel is an explicit discard (§89.2: back ≠ cancel).
        stopLocalPreview()
        editorOpen = false
        clearDraft()
    }

    // §89.2: system back while the editor is open puts the draft
    // away instead of throwing it away — the preview stops at
    // once, the picked song stays as a resumable draft below.
    // A second back press (editor already closed) leaves the
    // page normally.
    BackHandler(enabled = editorOpen) {
        val decision = MusicLogic.onEditorBack(
            hasDraft = pickedBytes != null,
            previewPlaying = (playback.song?.isLocalPreview == true) &&
                playback.playing
        )
        if (decision.stopPreview) {
            app.musicPlayer.stop()
        }
        if (decision.closeEditor) {
            editorOpen = false
        }
        // keepDraft: the picked bytes stay put on purpose.
    }

    // §89.2: leaving the whole edit page never leaves a local
    // preview playing behind (top-bar back, tab switch, account
    // switch) — the save branch already stops it explicitly, and
    // recomposition never triggers this dispose.
    DisposableEffect(Unit) {
        onDispose {
            if (app.musicPlayer.state.value.song?.isLocalPreview == true) {
                app.musicPlayer.stop()
            }
        }
    }

    val pickAudio = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        error = null
        scope.launch {
            val (bytes, name, mime) = readAudioFile(context, uri)
            if (bytes == null) {
                error = unreadableText
                app.haptics.perform(HapticLevel.L4)
                return@launch
            }
            when (val check = MusicLogic.validatePickedFile(mime, name, bytes)) {
                MusicLogic.PickCheck.NotMp3 -> {
                    error = notMp3Text
                    app.haptics.perform(HapticLevel.L4)
                    return@launch
                }
                MusicLogic.PickCheck.TooLarge -> {
                    error = tooLargeText
                    app.haptics.perform(HapticLevel.L4)
                    return@launch
                }
                is MusicLogic.PickCheck.Ok -> {
                    val durationSec = parseMp3DurationSec(context, uri)
                    if (durationSec == null || durationSec <= 0) {
                        error = noDurationText
                        app.haptics.perform(HapticLevel.L4)
                        return@launch
                    }
                    // §88 F-M4: a new pick retires the previous
                    // preview first — same filename or not, the old
                    // bytes must never play under the new pick's name.
                    if (app.musicPlayer.state.value.song?.isLocalPreview == true) {
                        app.musicPlayer.stop()
                    }
                    pickedBytes = bytes
                    pickedName = name ?: "song.mp3"
                    pickedDurationSec = durationSec
                    pickedWarnLarge = check.warnLarge
                    titleInput = MusicLogic.titleFromFileName(pickedName!!)
                    editorOpen = true
                }
            }
        }
    }

    val pickCover = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val jpeg = ImageShrink.readAndMakeAvatar(context, uri)
            if (jpeg == null) {
                error = unreadableText
                app.haptics.perform(HapticLevel.L4)
                return@launch
            }
            coverBytes = jpeg
            coverBitmap = ImageShrink.decodeBounded(jpeg, targetEdge = 512)?.asImageBitmap()
            error = null
        }
    }

    Card {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                stringResource(R.string.music_settings_title),
                style = MaterialTheme.typography.titleMedium
            )
            if (!profile.hasMusic && !editorOpen) {
                ListItem(
                    colors = CardRowColors(),
                    headlineContent = {
                        Text(stringResource(R.string.music_settings_add))
                    },
                    leadingContent = {
                        Icon(Icons.Filled.MusicNote, contentDescription = null)
                    },
                    trailingContent = {
                        Icon(Icons.Filled.ChevronRight, contentDescription = null)
                    },
                    modifier = Modifier.clickableRow {
                        app.haptics.perform(HapticLevel.L1)
                        com.tuxunchat.android.util.SafeLaunch.launch(
                            pickAudio, arrayOf("audio/*")
                        )
                    }
                )
            }
            if (profile.hasMusic && !editorOpen) {
                ProfileMusicCapsule(
                    app = app,
                    profile = profile,
                    interactive = false
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            app.haptics.perform(HapticLevel.L1)
                            error = null
                            titleInput = profile.shownMusicTitle ?: ""
                            com.tuxunchat.android.util.SafeLaunch.launch(
                                pickAudio, arrayOf("audio/*")
                            )
                        }
                    ) { Text(stringResource(R.string.music_settings_replace)) }
                    OutlinedButton(
                        onClick = {
                            app.haptics.perform(HapticLevel.L1)
                            deleteOpen = true
                        }
                    ) {
                        Text(
                            stringResource(R.string.music_settings_delete),
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
            // §89.2: a draft put away with system back — the picked
            // song is not lost; resume it or discard it here.
            AnimatedVisibility(
                visible = !editorOpen && pickedBytes != null,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(R.string.music_editor_draft_title),
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        (pickedName ?: "") + " · " +
                            MusicLogic.formatDuration(pickedDurationSec ?: 0),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                app.haptics.perform(HapticLevel.L1)
                                editorOpen = true
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.music_editor_draft_resume))
                        }
                        OutlinedButton(
                            onClick = {
                                app.haptics.perform(HapticLevel.L1)
                                discardDraft()
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.music_editor_draft_discard))
                        }
                    }
                }
            }
            AnimatedVisibility(
                visible = editorOpen,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                val durationSec = pickedDurationSec
                if (pickedBytes != null && durationSec != null) {
                    // §127.9 ③: the file name is a muted one-line
                    // caption now — it used to be a full-size,
                    // untruncated bodyLarge line directly above
                    // the title field (which is prefilled with
                    // the same name), so the two ran together
                    // and read as overlapping, distorted text.
                    // The title field below stays the naming
                    // control; the caption only says which file.
                    Text(
                        pickedName ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        MusicLogic.formatDuration(durationSec),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val previewKey = MusicLogic.localSongKey(pickedName ?: "")
                    val previewPlaying = playback.isCurrent(previewKey) && playback.playing
                    val previewLoading = playback.isCurrent(previewKey) && playback.loading
                    OutlinedButton(
                        onClick = {
                            app.haptics.perform(HapticLevel.L1)
                            val song = MusicSong(
                                key = previewKey,
                                ownerId = profile.id,
                                title = MusicLogic.cleanTitle(titleInput, pickedName ?: ""),
                                ownerName = profile.shownName,
                                coverPath = null,
                                durationMs = durationSec * 1000L,
                                isLocalPreview = true
                            )
                            app.musicPlayer.toggle(song, MusicSource.Local(pickedBytes!!))
                        },
                        enabled = !previewLoading
                    ) {
                        Text(
                            if (previewPlaying) {
                                stringResource(R.string.music_notif_pause)
                            } else {
                                stringResource(R.string.music_settings_preview)
                            }
                        )
                    }
                    OutlinedTextField(
                        value = titleInput,
                        onValueChange = {
                            if (it.length <= MusicLogic.TITLE_MAX_CHARS) titleInput = it
                            error = null
                        },
                        label = { Text(stringResource(R.string.music_settings_title_label)) },
                        singleLine = true,
                        supportingText = {
                            Text("${titleInput.length} / ${MusicLogic.TITLE_MAX_CHARS}")
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        val bitmap = coverBitmap
                        if (bitmap != null) {
                            androidx.compose.foundation.Image(
                                bitmap = bitmap,
                                contentDescription = null,
                                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(12.dp))
                            )
                        } else {
                            MusicDefaultCover(48)
                        }
                        OutlinedButton(
                            onClick = {
                                app.haptics.perform(HapticLevel.L1)
                                com.tuxunchat.android.util.SafeLaunch.launch(
                                    pickCover,
                                    PickVisualMediaRequest(
                                        ActivityResultContracts.PickVisualMedia.ImageOnly
                                    )
                                )
                            }
                        ) {
                            Text(stringResource(R.string.music_settings_pick_cover))
                        }
                    }
                    if (pickedWarnLarge) {
                        Text(
                            stringResource(
                                R.string.music_settings_large_note,
                                MusicLogic.sizeMb(pickedBytes!!.size.toLong())
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (saving) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(
                            stringResource(R.string.music_settings_saving),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val bytes = pickedBytes ?: return@Button
                                val seconds = pickedDurationSec ?: return@Button
                                saving = true
                                error = null
                                scope.launch {
                                    when (val outcome = app.music.saveSong(
                                        audio = bytes,
                                        title = MusicLogic.cleanTitle(
                                            titleInput, pickedName ?: ""
                                        ),
                                        durationSec = seconds,
                                        coverJpeg = coverBytes,
                                        previousMusicPath = profile.musicPath,
                                        previousCoverPath = profile.musicCoverPath
                                    )) {
                                        is MomentsOutcome.Ok -> {
                                            if (playback.song?.isLocalPreview == true) {
                                                app.musicPlayer.stop()
                                            }
                                            onProfileUpdated(
                                                profile.copy(
                                                    musicTitle = outcome.value.title,
                                                    musicPath = outcome.value.path,
                                                    musicCoverPath = outcome.value.coverPath,
                                                    musicDurationS = outcome.value.durationSec
                                                )
                                            )
                                            app.haptics.perform(HapticLevel.L2)
                                            toast(savedText)
                                            resetEditor()
                                        }
                                        MomentsOutcome.NeedsUpgrade -> {
                                            error = needsUpgradeText
                                            app.haptics.perform(HapticLevel.L4)
                                        }
                                        MomentsOutcome.NotConfigured -> {
                                            error = notConfiguredText
                                            app.haptics.perform(HapticLevel.L4)
                                        }
                                        is MomentsOutcome.Failed -> {
                                            error = outcome.message.ifEmpty { uploadFailedText }
                                            app.haptics.perform(HapticLevel.L4)
                                        }
                                    }
                                    saving = false
                                }
                            },
                            enabled = !saving,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.music_settings_save))
                        }
                        TextButton(
                            onClick = {
                                app.haptics.perform(HapticLevel.L1)
                                resetEditor()
                            },
                            enabled = !saving
                        ) { Text(stringResource(R.string.common_cancel)) }
                    }
                }
            }
            if (error != null) {
                Text(
                    error!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            Text(
                stringResource(R.string.music_settings_service_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    if (deleteOpen) {
        AlertDialog(
            onDismissRequest = { deleteOpen = false },
            title = { Text(stringResource(R.string.music_settings_delete_title)) },
            text = { Text(stringResource(R.string.music_settings_delete_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteOpen = false
                        scope.launch {
                            when (val outcome = app.music.deleteSong(
                                profile.musicPath, profile.musicCoverPath
                            )) {
                                is MomentsOutcome.Ok -> {
                                    // §132.2 F7: deleting the song
                                    // that is playing right now must
                                    // stop it — otherwise the cached
                                    // file keeps playing with no song
                                    // left, and the notification opens
                                    // a player page that only says
                                    // "load failed".
                                    if (playback.song?.key ==
                                        MusicLogic.songKey(
                                            profile.id, profile.musicPath
                                        )
                                    ) {
                                        app.musicPlayer.stop()
                                    }
                                    onProfileUpdated(
                                        profile.copy(
                                            musicTitle = null,
                                            musicPath = null,
                                            musicCoverPath = null,
                                            musicDurationS = null
                                        )
                                    )
                                    app.haptics.perform(HapticLevel.L2)
                                    toast(deletedText)
                                }
                                MomentsOutcome.NeedsUpgrade -> {
                                    error = needsUpgradeText
                                    app.haptics.perform(HapticLevel.L4)
                                }
                                MomentsOutcome.NotConfigured -> {
                                    error = notConfiguredText
                                    app.haptics.perform(HapticLevel.L4)
                                }
                                is MomentsOutcome.Failed -> {
                                    error = outcome.message.ifEmpty { uploadFailedText }
                                    app.haptics.perform(HapticLevel.L4)
                                }
                            }
                        }
                    }
                ) {
                    Text(
                        stringResource(R.string.music_settings_delete),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteOpen = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
}

/** Reads a picked audio file, capped at MAX + 1 bytes so a huge file never lands in memory (§87.3). */
private fun readAudioFile(
    context: Context,
    uri: Uri
): Triple<ByteArray?, String?, String?> {
    var name: String? = null
    var size: Long? = null
    runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIdx >= 0) name = cursor.getString(nameIdx)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIdx >= 0) size = cursor.getLong(sizeIdx).takeIf { it >= 0 }
            }
        }
    }
    val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
    if (size != null && size!! > MusicLogic.MAX_BYTES) {
        // Too large: report the gate without reading the bytes.
        // The over-cap marker length is what the validator reads
        // as TooLarge — an empty array would slip past it.
        return Triple(ByteArray((MusicLogic.MAX_BYTES + 1).toInt()), name, mime)
    }
    val bytes = runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val cap = MusicLogic.MAX_BYTES + 1
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
                if (total > cap) break
                out.write(buf, 0, n)
            }
            // A file that ran past the cap reads as over-cap: the
            // validator answers TooLarge from the length alone.
            if (total > MusicLogic.MAX_BYTES) {
                ByteArray((MusicLogic.MAX_BYTES + 1).toInt())
            } else {
                out.toByteArray()
            }
        }
    }.getOrNull()
    return Triple(bytes, name, mime)
}

/** Local MP3 duration in seconds via MediaMetadataRetriever; null when unreadable (§87.3). */
private fun parseMp3DurationSec(context: Context, uri: Uri): Int? {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(context, uri)
        val ms = retriever
            .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            ?.toLongOrNull() ?: return null
        (ms / 1000).toInt()
    } catch (e: Exception) {
        null
    } finally {
        runCatching { retriever.release() }
    }
}
