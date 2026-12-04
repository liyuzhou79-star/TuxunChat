package com.tuxunchat.android.ui.me

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.Friendship
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.data.StatusComment
import com.tuxunchat.android.data.StatusFeedLogic
import com.tuxunchat.android.data.StatusLike
import com.tuxunchat.android.data.StatusRepository
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.ui.common.EmptyStateContent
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

/**
 * Display sections over the flat pool (§84.3): index ranges of
 * [STATUS_EMOJIS] with their section label. Presentation only —
 * the pool and its order are untouched; the ranges just follow
 * the grouping the list was already authored in.
 */
val STATUS_EMOJI_SECTIONS: List<Pair<Int, IntRange>> = listOf(
    R.string.status_cat_faces to (0..29),
    R.string.status_cat_hands to (30..34),
    R.string.status_cat_symbols to (35..49),
    R.string.status_cat_nature to (50..59),
    R.string.status_cat_food to (60..69),
    R.string.status_cat_activity to (70..79),
    R.string.status_cat_animals to (80..89),
    R.string.status_cat_daily to (90..99)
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
    // §84.3: the 最近使用 row is fed by the account's own local
    // record of published emojis (SettingsStore) — real data,
    // most recent first.
    val recentEmojis by app.settings.recentStatusEmojis
        .collectAsState(initial = emptyList())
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
            // §84.3: preview card first (the reference's central
            // card): what the status will look like, or the empty
            // ring + prompt when nothing is picked yet.
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(vertical = 20.dp)
                ) {
                    if (emoji.isEmpty() && body.isBlank()) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .border(
                                    3.dp,
                                    MaterialTheme.colorScheme.onSurfaceVariant,
                                    CircleShape
                                )
                        )
                        Text(
                            stringResource(R.string.status_editor_preview_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        if (emoji.isNotEmpty()) {
                            Text(emoji, fontSize = 40.sp)
                        }
                        if (body.isNotBlank()) {
                            Text(
                                body,
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                        Text(
                            stringResource(R.string.status_duration_hours, hours),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            // §84.3: recently used emojis, one tap to re-pick.
            if (recentEmojis.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.status_editor_recent),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.width(12.dp))
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(recentEmojis) { item ->
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .clickable { emoji = item },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(item, fontSize = 22.sp)
                            }
                        }
                    }
                }
            }
            // §84.3: the emoji pool in one card, sectioned for
            // scanning (pool and order unchanged).
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        stringResource(R.string.status_editor_pick),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(8),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 300.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        for ((labelRes, range) in STATUS_EMOJI_SECTIONS) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Text(
                                    stringResource(labelRes),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme
                                        .onSurfaceVariant,
                                    modifier = Modifier.padding(
                                        top = 10.dp, bottom = 2.dp
                                    )
                                )
                            }
                            items(range.map { STATUS_EMOJIS[it] }) { item ->
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(CircleShape)
                                        .clickable { emoji = item },
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (emoji == item) {
                                        Surface(
                                            color = MaterialTheme.colorScheme
                                                .primaryContainer,
                                            shape = CircleShape,
                                            modifier = Modifier.size(40.dp)
                                        ) {}
                                    }
                                    Text(item, fontSize = 22.sp)
                                }
                            }
                        }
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
                                // §84.3: feed the editor's 最近使用
                                // row with what was just published.
                                if (emoji.isNotEmpty()) {
                                    app.settings.rememberStatusEmoji(emoji)
                                }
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
    // §158 F2: a send in flight — same double-tap guard as the
    // Moments comment bars: the input only clears on success,
    // so without this the same comment posts twice.
    var commentSending by remember { mutableStateOf(false) }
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
            // §84.3: author row — avatar + name, the same rhythm
            // as the status feed's member cells.
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (author != null) {
                    AvatarBlock(
                        displayName = author.shownName,
                        username = author.username,
                        size = 36,
                        avatarPath = author.avatarPath,
                        modifier = Modifier.padding(end = 10.dp)
                    )
                }
                Text(
                    author?.shownName ?: "",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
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
                        // §158 F2: one send at a time — the second
                        // tap of a fast double-tap returns here
                        // instead of posting the same comment
                        // twice (90 F2, acceptInFlight).
                        if (commentSending) return@Button
                        val text = commentInput.trim()
                        if (text.isEmpty()) return@Button
                        commentSending = true
                        scope.launch {
                            try {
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
                            } finally {
                                commentSending = false
                            }
                        }
                    },
                    enabled = !commentSending
                ) {
                    Text(stringResource(R.string.chat_send))
                }
            }
            // Keep the sheet's bottom clear of the gesture bar.
            Box(modifier = Modifier.size(12.dp))
        }
    }
}

/**
 * Every friend currently in a status (§84.3), newest first.
 * Assembled from existing reads only — friendships, profiles,
 * per-friend status — the small-circle scale keeps the fan-out
 * tiny. Profiles are remark-resolved for display.
 */
suspend fun loadFriendsInStatus(
    app: TuxunChatApp
): List<StatusFeedLogic.Entry> {
    val myId = app.statuses.myId() ?: return emptyList()
    val friendships = (app.friends.loadFriendships() as? RepoOutcome.Ok)
        ?.value ?: return emptyList()
    val friendIds = friendships
        .filter { it.status == Friendship.STATUS_ACCEPTED }
        .map { it.otherId(myId) }
        .distinct()
    val entries = mutableListOf<StatusFeedLogic.Entry>()
    for (id in friendIds) {
        val profile = (app.friends.profileById(id) as? RepoOutcome.Ok)
            ?.value ?: continue
        val status = app.statuses.statusOf(id) ?: continue
        entries += StatusFeedLogic.Entry(app.displayProfile(profile), status)
    }
    return entries.sortedByDescending {
        StatusFeedLogic.createdMs(it.status) ?: 0L
    }
}

/** The disc colours a status circle can take (theme containers, hashed by author). */
@Composable
private fun statusDiscColor(authorId: String): androidx.compose.ui.graphics.Color {
    val palette = listOf(
        MaterialTheme.colorScheme.primaryContainer,
        MaterialTheme.colorScheme.secondaryContainer,
        MaterialTheme.colorScheme.tertiaryContainer,
        MaterialTheme.colorScheme.surfaceContainerHighest
    )
    return palette[(authorId.hashCode() and Int.MAX_VALUE) % palette.size]
}

/** The glyph a status circle shows: the emoji, else an image mark, else the text's first character. */
@Composable
private fun StatusDiscGlyph(status: StatusRow, size: Int) {
    when {
        status.emoji.isNotEmpty() -> Text(status.emoji, fontSize = (size * 0.52).sp)
        status.imagePath != null -> Icon(
            Icons.Filled.Image,
            contentDescription = null,
            modifier = Modifier.size((size * 0.5).dp)
        )
        status.body.isNotEmpty() -> Text(
            status.body.take(1),
            fontSize = (size * 0.45).sp,
            style = MaterialTheme.typography.titleMedium
        )
    }
}

/** Relative-day label under a status circle (§84.3). */
@Composable
private fun statusDayLabel(status: StatusRow): String? {
    val zone = remember { java.time.ZoneId.systemDefault() }
    return when (val label = StatusFeedLogic.dayLabel(
        StatusFeedLogic.createdMs(status),
        System.currentTimeMillis(),
        zone
    )) {
        StatusFeedLogic.DayLabel.Today -> null
        StatusFeedLogic.DayLabel.Yesterday ->
            stringResource(R.string.status_feed_yesterday)
        is StatusFeedLogic.DayLabel.Weekday -> label.day.getDisplayName(
            java.time.format.TextStyle.FULL, java.util.Locale.getDefault()
        )
        StatusFeedLogic.DayLabel.Older -> null
    }
}

/**
 * The friends status feed (§84.3, reference 5411): a circle row
 * on top (post-new first, then every friend in a status with a
 * relative-day label), then same-status groups — group head with
 * the status glyph and "N friends in X", members as avatar
 * squares with the name below; tapping a member opens the usual
 * viewer sheet. The reference's "new messages" pill is NOT
 * reproduced: there is no unread status-interaction aggregate to
 * fill it with, and a fake count is worse than none.
 */
@Composable
fun StatusFeedScreen(
    app: TuxunChatApp,
    myProfile: Profile,
    onBack: () -> Unit
) {
    var entries by remember { mutableStateOf<List<StatusFeedLogic.Entry>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }
    var myStatus by remember { mutableStateOf<StatusRow?>(null) }
    var editorOpen by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<StatusFeedLogic.Entry?>(null) }

    LaunchedEffect(tick) {
        failed = false
        myStatus = app.statuses.myStatus()
        entries = try {
            loadFriendsInStatus(app)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            failed = true
            emptyList()
        }
    }

    DetailScaffold(title = stringResource(R.string.status_row_title), onBack = onBack) { padding ->
        val loaded = entries
        when {
            loaded == null -> Box(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center
            ) { CircularProgressIndicator() }
            failed -> Box(modifier = Modifier.padding(padding)) {
                EmptyState(
                    icon = Icons.Filled.Image,
                    title = stringResource(R.string.common_load_failed),
                    buttonText = stringResource(R.string.common_retry),
                    onButton = { entries = null; tick++ }
                )
            }
            else -> {
                val groups = remember(loaded) { StatusFeedLogic.groups(loaded) }
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .verticalScroll(rememberScrollState())
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                ) {
                    // Circle row: post-new first, then friends.
                    // §109: the Surface needs fillMaxWidth — a
                    // Surface wrapping a LazyRow sizes to content
                    // otherwise, and the card came out half-width.
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(18.dp),
                            contentPadding = androidx.compose.foundation.layout
                                .PaddingValues(horizontal = 16.dp, vertical = 14.dp)
                        ) {
                            item(key = "post") {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(56.dp)
                                            .border(
                                                1.5.dp,
                                                MaterialTheme.colorScheme
                                                    .onSurfaceVariant,
                                                CircleShape
                                            )
                                            .clip(CircleShape)
                                            .clickable {
                                                app.haptics.perform(
                                                    com.tuxunchat.android.util
                                                        .HapticLevel.L1
                                                )
                                                editorOpen = true
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Filled.Add,
                                            contentDescription = stringResource(
                                                R.string.status_feed_post
                                            ),
                                            tint = MaterialTheme.colorScheme
                                                .onSurfaceVariant
                                        )
                                    }
                                    Text(
                                        stringResource(R.string.status_feed_post),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme
                                            .onSurfaceVariant,
                                        modifier = Modifier.padding(top = 6.dp)
                                    )
                                }
                            }
                            items(loaded, key = { it.profile.id }) { entry ->
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(56.dp)
                                            .clip(CircleShape)
                                            .background(
                                                statusDiscColor(entry.profile.id)
                                            )
                                            .clickable {
                                                app.haptics.perform(
                                                    com.tuxunchat.android.util
                                                        .HapticLevel.L1
                                                )
                                                viewing = entry
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        StatusDiscGlyph(entry.status, 56)
                                    }
                                    val dayLabel = statusDayLabel(entry.status)
                                    Text(
                                        dayLabel ?: "",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme
                                            .onSurfaceVariant,
                                        modifier = Modifier.padding(top = 6.dp)
                                    )
                                }
                            }
                        }
                    }
                    if (loaded.isEmpty()) {
                        EmptyStateContent(
                            icon = Icons.Filled.Image,
                            title = stringResource(R.string.status_feed_empty_title),
                            subtitle = stringResource(R.string.status_feed_empty_sub),
                            modifier = Modifier.padding(top = 48.dp)
                        )
                    }
                    // Same-status groups.
                    // §109: fillMaxWidth — same half-width cause as
                    // the circle row above.
                    groups.forEach { group ->
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 10.dp)
                        ) {
                            Column(modifier = Modifier.padding(vertical = 12.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 16.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            // §109: the group header disc
                                            // was 40dp; the WeChat ref is
                                            // ~20dp — 24dp sits closer.
                                            .size(24.dp)
                                            .clip(CircleShape)
                                            .background(
                                                statusDiscColor(
                                                    group.members.first().profile.id
                                                )
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        StatusDiscGlyph(
                                            group.members.first().status, 24
                                        )
                                    }
                                    Text(
                                        if (group.body.isNotBlank()) {
                                            stringResource(
                                                R.string.status_feed_group_text,
                                                group.members.size, group.body,
                                                // §109: feeling words take
                                                // 觉得， activities take 在.
                                                stringResource(
                                                    if (com.tuxunchat.android.data
                                                            .StatusFeedLogic.groupVerb(group.body)
                                                    ) {
                                                        R.string.status_verb_feel
                                                    } else {
                                                        R.string.status_verb_at
                                                    }
                                                )
                                            )
                                        } else {
                                                stringResource(
                                                    R.string.status_feed_group_count,
                                                    group.members.size
                                                )
                                            },
                                            style = MaterialTheme.typography.titleMedium,
                                            modifier = Modifier.padding(start = 12.dp)
                                        )
                                    }
                                    LazyRow(
                                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                                        contentPadding = androidx.compose.foundation.layout
                                            .PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                                    ) {
                                        items(group.members, key = { it.profile.id }) { entry ->
                                            Column(
                                                horizontalAlignment =
                                                    Alignment.CenterHorizontally,
                                                modifier = Modifier
                                                    .width(56.dp)
                                                    .clickable {
                                                        app.haptics.perform(
                                                            com.tuxunchat.android.util
                                                                .HapticLevel.L1
                                                        )
                                                        viewing = entry
                                                    }
                                            ) {
                                                AvatarBlock(
                                                    displayName = entry.profile.shownName,
                                                    username = entry.profile.username,
                                                    size = 52,
                                                    avatarPath = entry.profile.avatarPath
                                                )
                                                Text(
                                                    entry.profile.shownName,
                                                    style = MaterialTheme.typography
                                                        .bodySmall,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.padding(top = 4.dp)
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

    if (editorOpen) {
        StatusEditorSheet(
            app = app,
            current = myStatus,
            onDismiss = { editorOpen = false },
            onChanged = { tick++ }
        )
    }
    val current = viewing
    if (current != null) {
        StatusViewSheet(
            app = app,
            status = current.status,
            author = current.profile,
            myId = myProfile.id,
            onDismiss = { viewing = null }
        )
    }
}
