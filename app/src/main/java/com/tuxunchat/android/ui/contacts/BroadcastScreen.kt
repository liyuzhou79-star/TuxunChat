package com.tuxunchat.android.ui.contacts

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PersonOff
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.ui.common.GroupDivider
import com.tuxunchat.android.util.HapticLevel
import com.tuxunchat.android.util.ImageShrink
import kotlinx.coroutines.launch

/** One recipient's send state on the broadcast result step (§18.9). */
private enum class BroadcastStatus { WAITING, SENDING, SENT, FAILED }

private const val BROADCAST_MAX = 20

/**
 * Broadcast helper (§18.9): write one message (text and/or one
 * picture), pick up to 20 friends (filterable by tag), then send to
 * each of them through their own one-to-one conversation — every
 * recipient gets a private, end-to-end encrypted copy, and the page
 * says exactly that. One failure never stops the rest.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BroadcastScreen(
    app: TuxunChatApp,
    myProfile: Profile,
    friends: List<Profile>,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tagsData by app.tags.state.collectAsState()

    var step by remember { mutableStateOf(1) }
    var text by remember { mutableStateOf("") }
    var imageBytes by remember { mutableStateOf<ByteArray?>(null) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var tagFilter by remember { mutableStateOf<String?>(null) }
    var recipients by remember { mutableStateOf<List<Profile>>(emptyList()) }
    var statuses by remember { mutableStateOf<Map<String, BroadcastStatus>>(emptyMap()) }
    var sending by remember { mutableStateOf(false) }
    var finished by remember { mutableStateOf(false) }

    val limitReachedText = stringResource(R.string.broadcast_limit_reached)
    val tooLongText = stringResource(
        R.string.input_too_long,
        com.tuxunchat.android.util.TextLimits.MESSAGE_MAX
    )
    val imageFailedText = stringResource(R.string.broadcast_image_read_failed)
    val emptyContentText = stringResource(R.string.broadcast_empty_content)
    // §60 F10: broadcast images pass the same shared media gate
    // as chat (§59.19②) — asked once for the whole broadcast.
    var bigConfirmOpen by remember { mutableStateOf(false) }
    var bigSendConfirmed by remember { mutableStateOf(false) }
    var pendingBigSize by remember { mutableStateOf(0) }
    val mediaBlockedText = stringResource(R.string.media_blocked_notice)

    fun toast(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    val pickImage = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val bytes = ImageShrink.readAndShrink(context, uri)
                if (bytes != null) {
                    imageBytes = bytes
                    bigSendConfirmed = false
                } else {
                    app.haptics.perform(HapticLevel.L4)
                    toast(imageFailedText)
                }
            }
        }
    }

    // §141.3 F5: the preview used to decode the picked image
    // synchronously inside remember — the same shape Audit P10
    // fixed in ChatBackgroundLayer. Decode it off the main
    // thread, sampled to the preview cell, like the favorites
    // page does (P4).
    var imageBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    androidx.compose.runtime.LaunchedEffect(imageBytes) {
        imageBitmap = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            imageBytes?.let { bytes ->
                runCatching {
                    ImageShrink.decodeBounded(bytes, 512)
                }.getOrNull()
            }
        }
    }

    val canContinueFromStep1 = text.isNotBlank() || imageBytes != null

    // §59.9: recipient search (pinyin-aware) on top of the tag filter.
    var query by remember { mutableStateOf("") }

    val visibleFriends = remember(friends, tagFilter, tagsData, query) {
        val byTag = if (tagFilter == null) {
            friends
        } else {
            val ids = com.tuxunchat.android.data.TagsLogic.friendsWithTag(tagsData, tagFilter!!)
            friends.filter { it.id in ids }
        }
        if (query.isBlank()) {
            byTag
        } else {
            byTag.filter { friend ->
                com.tuxunchat.android.util.Pinyin.matches(
                    query, app.displayProfile(friend).shownName
                ) ||
                    friend.username.contains(query.trim(), ignoreCase = true) ||
                    friend.shownTChatId.contains(query.trim(), ignoreCase = true)
            }
        }
    }

    fun startSending() {
        if (sending || recipients.isEmpty()) return
        // §55.3 F6: the broadcast body obeys the same cap as a chat
        // message — refused whole, before anyone is sent to.
        if (com.tuxunchat.android.util.TextLimits.overLimit(
                text.trim(), com.tuxunchat.android.util.TextLimits.MESSAGE_MAX
            )
        ) {
            app.haptics.perform(HapticLevel.L4)
            toast(tooLongText)
            return
        }
        // §60 F10: the shared media gate (§59.19②) for the image
        // snapshot — blocked means nobody is sent to; over 10 MB
        // asks once, then sends to everyone.
        val gateImage = imageBytes
        if (gateImage != null) {
            if (!app.mediaPolicy.mediaSendAllowed()) {
                app.haptics.perform(HapticLevel.L4)
                toast(mediaBlockedText)
                return
            }
            if (gateImage.size >
                com.tuxunchat.android.data.MediaPolicyRepository.BIG_FILE_BYTES &&
                !bigSendConfirmed
            ) {
                pendingBigSize = gateImage.size
                bigConfirmOpen = true
                return
            }
        }
        sending = true
        finished = false
        statuses = recipients.associate { it.id to BroadcastStatus.WAITING }
        val snapshotText = text.trim()
        val snapshotImage = imageBytes
        scope.launch {
            for (friend in recipients) {
                statuses = statuses + (friend.id to BroadcastStatus.SENDING)
                var ok = true
                if (snapshotImage != null) {
                    ok = app.chat.sendImage(friend.id, snapshotImage)
                }
                if (ok && snapshotText.isNotEmpty()) {
                    ok = app.chat.sendText(friend.id, snapshotText)
                }
                statuses = statuses + (
                    friend.id to if (ok) BroadcastStatus.SENT else BroadcastStatus.FAILED
                    )
            }
            sending = false
            finished = true
            val failedCount = statuses.values.count { it == BroadcastStatus.FAILED }
            app.haptics.perform(
                if (failedCount == 0) HapticLevel.L2 else HapticLevel.L4
            )
        }
    }

    // Audit U2: the top-bar back button is disabled while sending,
    // but the system back gesture was not — it destroyed the page
    // and silently cancelled the rest of the broadcast. Intercept
    // it with the same "wait until it finishes" rule.
    val sendingBackHint = stringResource(R.string.broadcast_sending_back_hint)
    androidx.activity.compose.BackHandler(enabled = sending) {
        Toast.makeText(context, sendingBackHint, Toast.LENGTH_SHORT).show()
    }

    if (bigConfirmOpen) {
        // §59.19② / §60 F10: the >10 MB warning, same copy as the
        // chat gate's — nothing has been sent to anyone yet.
        val sizeLabel = com.tuxunchat.android.util.ByteSize.label(pendingBigSize.toLong())
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { bigConfirmOpen = false },
            title = { Text(stringResource(R.string.media_big_title)) },
            text = {
                Text(stringResource(R.string.media_big_body, sizeLabel))
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        bigConfirmOpen = false
                        bigSendConfirmed = true
                        startSending()
                    }
                ) {
                    Text(stringResource(R.string.media_big_send))
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = { bigConfirmOpen = false }
                ) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.broadcast_title)) },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            when {
                                sending -> Unit
                                step > 1 -> step -= 1
                                else -> onBack()
                            }
                        }
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.common_back)
                        )
                    }
                }
            )
        },
        bottomBar = {
            when (step) {
                1 -> Button(
                    onClick = {
                        if (canContinueFromStep1) {
                            app.haptics.perform(HapticLevel.L1)
                            step = 2
                        } else {
                            app.haptics.perform(HapticLevel.L4)
                            toast(emptyContentText)
                        }
                    },
                    enabled = canContinueFromStep1,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                ) { Text(stringResource(R.string.broadcast_next)) }
                2 -> Button(
                    onClick = {
                        recipients = friends.filter { it.id in selected }
                        statuses = recipients.associate {
                            it.id to BroadcastStatus.WAITING
                        }
                        finished = false
                        app.haptics.perform(HapticLevel.L1)
                        step = 3
                    },
                    enabled = selected.isNotEmpty(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                ) { Text(stringResource(R.string.broadcast_next_people, selected.size)) }
                else -> {
                    if (finished) {
                        Button(
                            onClick = onBack,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp)
                        ) { Text(stringResource(R.string.common_back)) }
                    } else if (!sending) {
                        Button(
                            onClick = { startSending() },
                            enabled = recipients.isNotEmpty(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp)
                        ) {
                            Icon(Icons.Filled.Send, contentDescription = null)
                            Text(
                                stringResource(R.string.broadcast_send),
                                modifier = Modifier.padding(start = 8.dp)
                            )
                        }
                    }
                }
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when (step) {
                1 -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    item(key = "note") {
                        Text(
                            stringResource(R.string.broadcast_note),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                    item(key = "text") {
                        OutlinedTextField(
                            value = text,
                            onValueChange = { text = it },
                            label = { Text(stringResource(R.string.broadcast_text_label)) },
                            minLines = 4,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                        )
                    }
                    item(key = "image") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val pickedBitmap = imageBitmap
                            if (pickedBitmap != null) {
                                Image(
                                    bitmap = pickedBitmap.asImageBitmap(),
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 240.dp)
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    com.tuxunchat.android.util.SafeLaunch.launch(
                                        pickImage,
                                        PickVisualMediaRequest(
                                            ActivityResultContracts.PickVisualMedia.ImageOnly
                                        )
                                    )
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Filled.Image, contentDescription = null)
                                Text(
                                    stringResource(
                                        if (imageBytes == null) {
                                            R.string.broadcast_add_image
                                        } else {
                                            R.string.broadcast_change_image
                                        }
                                    ),
                                    modifier = Modifier.padding(start = 8.dp)
                                )
                            }
                            if (imageBytes != null) {
                                OutlinedButton(
                                    onClick = { imageBytes = null },
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text(stringResource(R.string.broadcast_remove_image)) }
                            }
                        }
                    }
                }
                2 -> if (friends.isEmpty()) {
                    EmptyState(
                        icon = Icons.Filled.PersonOff,
                        title = stringResource(R.string.broadcast_no_friends),
                        buttonText = stringResource(R.string.common_back),
                        onButton = onBack
                    )
                } else {
                    Column(modifier = Modifier.fillMaxSize()) {
                        if (tagsData.tags.isNotEmpty()) {
                            TagFilterChips(
                                tags = tagsData.tags,
                                selected = tagFilter,
                                onSelect = { tagFilter = it }
                            )
                        }
                        androidx.compose.material3.OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = {
                                Text(stringResource(R.string.picker_search_hint))
                            },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp)
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                stringResource(R.string.broadcast_selected_count, selected.size),
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                stringResource(R.string.broadcast_limit_note),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            itemsIndexed(visibleFriends, key = { _, item -> item.id }) { index, friend ->
                                val display = app.displayProfile(friend)
                                val isChecked = friend.id in selected
                                Column {
                                                                    ListItem(
                                    headlineContent = { Text(display.shownName) },
                                    supportingContent = {
                                        Text(
                                            stringResource(
                                                R.string.me_username_line, friend.shownTChatId
                                            )
                                        )
                                    },
                                    leadingContent = {
                                        AvatarBlock(
                                            displayName = display.shownName,
                                            username = display.username,
                                            size = 44,
                                            avatarPath = display.avatarPath
                                        )
                                    },
                                    trailingContent = {
                                        Checkbox(checked = isChecked, onCheckedChange = null)
                                    },
                                    modifier = Modifier.clickableRow {
                                        if (isChecked) {
                                            selected = selected - friend.id
                                            app.haptics.perform(HapticLevel.L1)
                                        } else if (selected.size >= BROADCAST_MAX) {
                                            app.haptics.perform(HapticLevel.L4)
                                            toast(limitReachedText)
                                        } else {
                                            selected = selected + friend.id
                                            app.haptics.perform(HapticLevel.L1)
                                        }
                                    }
                                )
                                    if (index < visibleFriends.lastIndex) {
                                        GroupDivider(72.dp)
                                    }
                                }
                            }
                        }
                    }
                }
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item(key = "summary") {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    stringResource(
                                        if (finished) {
                                            R.string.broadcast_done_title
                                        } else {
                                            R.string.broadcast_ready_title
                                        }
                                    ),
                                    style = MaterialTheme.typography.titleMedium
                                )
                                if (finished) {
                                    val sentCount = statuses.values.count {
                                        it == BroadcastStatus.SENT
                                    }
                                    val failedCount = statuses.values.count {
                                        it == BroadcastStatus.FAILED
                                    }
                                    Text(
                                        stringResource(
                                            R.string.broadcast_done_body, sentCount, failedCount
                                        ),
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                } else if (sending) {
                                    val doneCount = statuses.values.count {
                                        it == BroadcastStatus.SENT ||
                                            it == BroadcastStatus.FAILED
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        CircularProgressIndicator()
                                        Text(
                                            stringResource(
                                                R.string.broadcast_progress,
                                                doneCount,
                                                recipients.size
                                            )
                                        )
                                    }
                                } else {
                                    Text(
                                        stringResource(
                                            R.string.broadcast_ready_body, recipients.size
                                        ),
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    Text(
                                        stringResource(R.string.broadcast_note),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (text.isNotBlank()) {
                                    Text(
                                        text.trim(),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                val pickedBitmap = imageBitmap
                                if (pickedBitmap != null) {
                                    Image(
                                        bitmap = pickedBitmap.asImageBitmap(),
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(max = 160.dp)
                                    )
                                }
                            }
                        }
                    }
                    itemsIndexed(recipients, key = { _, item -> item.id }) { index, friend ->
                        val display = app.displayProfile(friend)
                        val status = statuses[friend.id] ?: BroadcastStatus.WAITING
                        Column {
                                                    ListItem(
                            headlineContent = { Text(display.shownName) },
                            leadingContent = {
                                AvatarBlock(
                                    displayName = display.shownName,
                                    username = display.username,
                                    size = 44,
                                    avatarPath = display.avatarPath
                                )
                            },
                            trailingContent = {
                                when (status) {
                                    BroadcastStatus.WAITING -> Text(
                                        stringResource(R.string.broadcast_status_waiting),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    BroadcastStatus.SENDING -> Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Text(stringResource(R.string.broadcast_status_sending))
                                    }
                                    BroadcastStatus.SENT -> Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            Icons.Filled.CheckCircle,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                        Text(stringResource(R.string.broadcast_status_sent))
                                    }
                                    BroadcastStatus.FAILED -> Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            Icons.Filled.Error,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                        Text(stringResource(R.string.broadcast_status_failed))
                                    }
                                }
                            }
                        )
                            if (index < recipients.lastIndex) {
                                GroupDivider(72.dp)
                            }
                        }
                    }
                }
            }
        }
    }
}
