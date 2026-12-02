package com.tuxunchat.android.ui.me

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.StatusComment
import com.tuxunchat.android.data.StatusLike
import com.tuxunchat.android.data.StatusRepository
import com.tuxunchat.android.ui.common.longPressCopy
import com.tuxunchat.android.data.StatusRow
import com.tuxunchat.android.util.ImageShrink
import com.tuxunchat.android.util.SpoilerText
import kotlinx.coroutines.launch

/**
 * Status surfaces (§59.13): the editor sheet (emoji grid, 1–12
 * code-point text, five duration bands, optional background
 * image, whole-text spoiler toggle) and the viewer sheet (the
 * status rendered large, like/comment). Status text renders
 * through the shared spoiler component when the row's spoiler
 * flag is set.
 */

/** Preset emoji offered by the picker (rendered by the system emoji font). */
val STATUS_EMOJIS: List<String> = listOf(
    "😀", "😁", "😂", "🤣", "😊", "😍", "😘", "😎", "🤩", "🥳",
    "😴", "🤤", "😋", "🤔", "🤨", "😐", "🙄", "😬", "🥺", "😭",
    "😤", "😡", "🥶", "🥵", "🤯", "😱", "🤗", "🤫", "😇", "🙂",
    "👍", "👎", "👏", "🙏", "💪", "🔥", "✨", "🎉", "🎂", "🎁",
    "❤️", "🧡", "💛", "💚", "💙", "💜", "🖤", "🤍", "💔", "💯",
    "☀️", "🌙", "⭐", "🌈", "☁️", "🌧️", "❄️", "🌸", "🍀", "🌊",
    "☕", "🍵", "🍺", "🍜", "🍰", "🍦", "🍎", "🍓", "🍉", "🍕",
    "⚽", "🏀", "🎮", "🎧", "🎸", "📚", "✈️", "🚗", "🏠", "💼",
    "💤", "🐱", "🐶", "🐼", "🦊", "🐰", "🐯", "🦁", "🐸", "🐳",
    "🚀", "💡", "📌", "✅", "❌", "⏰", "📅", "💬", "🎵", "🏆"
)

/** One-line rendering of a status (Me row, friend profile row). */
@Composable
fun StatusLineText(status: StatusRow, modifier: Modifier = Modifier) {
    val label = buildString {
        if (status.emoji.isNotEmpty()) append(status.emoji).append(' ')
        append(status.body)
    }
    if (status.spoiler && status.body.isNotEmpty()) {
        Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
            if (status.emoji.isNotEmpty()) {
                Text(status.emoji, modifier = Modifier.padding(end = 6.dp))
            }
            SpoilerText(
                text = status.body,
                ranges = listOf(0..status.body.length - 1),
                style = MaterialTheme.typography.bodyLarge
            )
        }
    } else {
        Text(
            label,
            // §74.6: long-press copies the status text. The
            // spoiler branch above deliberately gets NO copy
            // surface — an unrevealed spoiler copies nothing.
            modifier = modifier.longPressCopy(status.body),
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatusEditorSheet(
    app: TuxunChatApp,
    current: StatusRow?,
    onDismiss: () -> Unit,
    onChanged: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var emoji by remember { mutableStateOf(current?.emoji ?: "") }
    var body by remember { mutableStateOf(current?.body ?: "") }
    var hours by remember { mutableIntStateOf(24) }
    var spoiler by remember { mutableStateOf(false) }
    var imageBytes by remember { mutableStateOf<ByteArray?>(null) }
    var publishing by remember { mutableStateOf(false) }
    val publishedText = stringResource(R.string.status_published)
    val failedText = stringResource(R.string.status_publish_failed)
    val clearFailedText = stringResource(R.string.status_clear_failed)
    val needsUpgradeText = stringResource(R.string.status_needs_upgrade)
    val mediaBlockedText = stringResource(R.string.media_blocked_notice)
    val pickImage = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                imageBytes = ImageShrink.readAndShrink(context, uri)
            }
        }
    }
    val bodyPoints = remember(body) {
        body.codePointCount(0, body.length)
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                stringResource(R.string.status_set_title),
                style = MaterialTheme.typography.titleLarge
            )
            LazyVerticalGrid(
                columns = GridCells.Fixed(8),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 168.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                items(STATUS_EMOJIS) { item ->
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable { emoji = item },
                        contentAlignment = Alignment.Center
                    ) {
                        if (emoji == item) {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = CircleShape,
                                modifier = Modifier.size(40.dp)
                            ) {}
                        }
                        Text(item, fontSize = 22.sp)
                    }
                }
            }
            OutlinedTextField(
                value = body,
                onValueChange = { next ->
                    if (next.codePointCount(0, next.length) <= 12) {
                        body = next
                    }
                },
                label = { Text(stringResource(R.string.status_text_label)) },
                supportingText = {
                    Text(stringResource(R.string.status_text_count, bodyPoints))
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                stringResource(R.string.status_duration_label),
                style = MaterialTheme.typography.titleSmall
            )
            // §61 F3: five chips in a plain Row overflowed the
            // sheet at large font / in English (the 72-hour chip
            // ended up clipped off the edge) — a FlowRow wraps
            // them onto a second line instead (SearchScreen
            // precedent).
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                for (option in StatusRepository.DURATION_HOURS) {
                    FilterChip(
                        selected = hours == option,
                        onClick = { hours = option },
                        label = {
                            Text(stringResource(R.string.status_duration_hours, option))
                        }
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    stringResource(R.string.status_image_label),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(
                    onClick = {
                        com.tuxunchat.android.util.SafeLaunch.launch(
                            pickImage,
                            PickVisualMediaRequest(
                                ActivityResultContracts.PickVisualMedia.ImageOnly
                            )
                        )
                    }
                ) {
                    Text(
                        if (imageBytes != null) {
                            stringResource(R.string.status_image_change)
                        } else {
                            stringResource(R.string.status_image_pick)
                        }
                    )
                }
            }
            if (imageBytes != null) {
                Text(
                    stringResource(R.string.status_image_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    stringResource(R.string.chat_attach_spoiler),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f)
                )
                Switch(checked = spoiler, onCheckedChange = { spoiler = it })
            }
            Button(
                onClick = {
                    // §60 F10: a status background image is media
                    // too — the quota BLOCKED state (§59.19②)
                    // refuses it like everywhere else. (The >10 MB
                    // confirm does not apply: the picker pipeline
                    // shrinks status images far below that line.)
                    if (imageBytes != null && !app.mediaPolicy.mediaSendAllowed()) {
                        app.haptics.perform(
                            com.tuxunchat.android.util.HapticLevel.L4
                        )
                        Toast.makeText(
                            context, mediaBlockedText, Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        publishing = true
                        scope.launch {
                            val outcome = app.statuses.publish(
                                emoji = emoji,
                                body = body.trim(),
                                imageJpeg = imageBytes,
                                hours = hours,
                                spoiler = spoiler && body.isNotBlank()
                            )
                            publishing = false
                            if (outcome is StatusRepository.StatusOutcome.Ok) {
                                Toast.makeText(
                                    context, publishedText, Toast.LENGTH_SHORT
                                ).show()
                                onChanged()
                                onDismiss()
                            } else {
                                // §67 F1: the toast names the actual
                                // outcome — a server setup gap says
                                // so, a missing table says upgrade,
                                // anything else the generic failure.
                                val toastText = when (outcome) {
                                    is StatusRepository.StatusOutcome.Failed ->
                                        outcome.message
                                    StatusRepository.StatusOutcome.NeedsUpgrade ->
                                        needsUpgradeText
                                    is StatusRepository.StatusOutcome.Ok ->
                                        publishedText
                                }
                                Toast.makeText(
                                    context, toastText, Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                },
                enabled = !publishing &&
                    (emoji.isNotEmpty() || body.isNotBlank() || imageBytes != null),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.status_publish))
            }
            if (current != null) {
                TextButton(
                    onClick = {
                        scope.launch {
                            // §68 F3: the sheet used to dismiss
                            // unconditionally — a failed clear left
                            // the status standing with no word said.
                            if (app.statuses.clearMine()) {
                                onChanged()
                                onDismiss()
                            } else {
                                Toast.makeText(
                                    context, clearFailedText,
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        stringResource(R.string.status_clear),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatusViewSheet(
    app: TuxunChatApp,
    status: StatusRow,
    author: Profile?,
    myId: String?,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val interactionFailedText = stringResource(R.string.status_interaction_failed)
    var likes by remember { mutableStateOf<List<StatusLike>>(emptyList()) }
    var comments by remember { mutableStateOf<List<StatusComment>>(emptyList()) }
    var commentInput by remember { mutableStateOf("") }
    var imageBytes by remember { mutableStateOf<ByteArray?>(null) }
    // §60 F8: a comment list that cannot say WHO commented is
    // half a feature — resolve each commenter's profile (page-
    // local cache; the status author is seeded by the caller).
    var commenters by remember {
        mutableStateOf<Map<String, Profile>>(emptyMap())
    }
    LaunchedEffect(status.id) {
        likes = app.statuses.likesOf(status.id)
        comments = app.statuses.commentsOf(status.id)
        // §66 F3: viewing my own status retires the like/comment
        // notifications for it — this list is exactly what they
        // announced. (Someone else's status: their notifications
        // are not mine to retire.)
        if (status.authorId == myId) {
            for (like in likes) {
                app.interactionNotifier.cancel(
                    com.tuxunchat.android.util.InteractionNotifier
                        .Kind.STATUS_LIKE,
                    like.userId
                )
            }
            for (comment in comments) {
                app.interactionNotifier.cancel(
                    com.tuxunchat.android.util.InteractionNotifier
                        .Kind.STATUS_COMMENT,
                    comment.authorId
                )
            }
        }
        status.imagePath?.let { imageBytes = app.statuses.downloadImage(it) }
    }
    LaunchedEffect(comments) {
        val missing = comments.map { it.authorId }
            .distinct()
            .filter { it !in commenters }
        for (id in missing) {
            val outcome = app.friends.profileById(id)
            val loaded = (outcome as? com.tuxunchat.android.data.RepoOutcome.Ok)?.value
            if (loaded != null) {
                commenters = commenters + (id to loaded)
            }
        }
    }
    val likedByMe = myId != null && likes.any { it.userId == myId }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                author?.shownName ?: "",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (imageBytes != null) {
                com.tuxunchat.android.util.AnimatableImage(
                    bytes = imageBytes!!,
                    bound = 1080,
                    contentDescription = null,
                    contentScale = ContentScale.FillWidth,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (status.emoji.isNotEmpty()) {
                    Text(
                        status.emoji,
                        fontSize = 34.sp,
                        modifier = Modifier.padding(end = 10.dp)
                    )
                }
                if (status.spoiler && status.body.isNotEmpty()) {
                    SpoilerText(
                        text = status.body,
                        ranges = listOf(0..status.body.length - 1),
                        style = MaterialTheme.typography.headlineSmall
                    )
                } else {
                    Text(
                        status.body,
                        style = MaterialTheme.typography.headlineSmall,
                        // §74.6: viewer copy of the status text;
                        // the spoiler branch stays copy-free.
                        modifier = Modifier.longPressCopy(status.body)
                    )
                }
            }
            status.expiresAt?.let {
                Text(
                    stringResource(R.string.status_expires_at, it.take(16).replace("T", " ")),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = {
                        scope.launch {
                            // §68 F3: a failed like used to fail
                            // silently — say so instead of leaving
                            // the tap unanswered.
                            if (app.statuses.setLiked(status.id, !likedByMe)) {
                                likes = app.statuses.likesOf(status.id)
                            } else {
                                Toast.makeText(
                                    context, interactionFailedText,
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                ) {
                    Icon(
                        if (likedByMe) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        contentDescription = stringResource(R.string.status_like),
                        tint = if (likedByMe) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
                Text(
                    likes.size.toString(),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center
                )
            }
            for (comment in comments) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        commenters[comment.authorId]?.let {
                            app.displayProfile(it).shownName
                        } ?: stringResource(R.string.chat_peer_fallback),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        comment.body,
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Text(
                        (comment.createdAt ?: "").take(16).replace("T", " "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedTextField(
                    value = commentInput,
                    onValueChange = { next ->
                        // §59.13: status comments cap at 100
                        // code points (§60 F8 — the cap was in
                        // the design card but never landed here).
                        if (next.codePointCount(0, next.length) <= 100) {
                            commentInput = next
                        }
                    },
                    label = { Text(stringResource(R.string.status_comment_label)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = {
                        val text = commentInput.trim()
                        if (text.isEmpty()) return@Button
                        scope.launch {
                            // §68 F3: the input used to be cleared
                            // BEFORE the send — a failed comment
                            // vanished with no trace and no message.
                            // Clear only on success; on failure the
                            // words stay and a toast says why not.
                            if (app.statuses.addComment(status.id, text)) {
                                commentInput = ""
                                comments = app.statuses.commentsOf(status.id)
                            } else {
                                Toast.makeText(
                                    context, interactionFailedText,
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                ) {
                    Text(stringResource(R.string.chat_send))
                }
            }
            // Keep the sheet's bottom clear of the gesture bar.
            Box(modifier = Modifier.size(12.dp))
        }
    }
}
