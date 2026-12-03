package com.tuxunchat.android.ui.discover

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.Friendship
import com.tuxunchat.android.data.MomentsOutcome
import com.tuxunchat.android.data.Moment
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.util.HapticLevel
import com.tuxunchat.android.util.ImageShrink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Compose-a-moment page (design card §6): text plus up to 9 photos.
 * Photos are compressed and uploaded as-is (moments are friends-only
 * via server rules, NOT end-to-end encrypted) — the page says so in
 * plain words right under the editor, so nobody confuses the two.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MomentsComposeScreen(
    app: TuxunChatApp,
    profile: Profile,
    onPublished: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var images by remember { mutableStateOf<List<ByteArray>>(emptyList()) }
    var video by remember {
        mutableStateOf<com.tuxunchat.android.util.VideoIntake.Loaded?>(null)
    }
    var visibility by remember { mutableStateOf(Moment.VISIBILITY_PUBLIC) }
    // Whole-post spoiler (§59.18): the toggle sits at the text
    // field's right end; while on, the whole body is covered.
    var spoilerPost by remember { mutableStateOf(false) }
    var remindIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var remindPickerOpen by remember { mutableStateOf(false) }
    var remindFriends by remember {
        mutableStateOf<List<Profile>>(emptyList())
    }
    var publishing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    // ---- moments draft (§96.2): resume prompt, debounce-save, save on exit ----
    val momentsDraft by app.momentsDrafts.draft.collectAsState()
    val momentsDraftLoaded by app.momentsDrafts.loaded.collectAsState()
    var resumeDialogOpen by remember { mutableStateOf(false) }
    var draftDecisionDone by remember { mutableStateOf(false) }
    var resumeDismissed by remember { mutableStateOf(false) }
    var saveArmed by remember { mutableStateOf(false) }

    // Declared before every effect that uses it (local-fun ordering).
    fun saveCurrentDraft() {
        app.momentsDrafts.saveDraft(
            com.tuxunchat.android.data.MomentsDraftLogic.Input(
                text = text,
                images = images,
                videoBytes = video?.bytes,
                videoThumb = video?.thumbJpeg,
                videoDurationSec = video?.durationSec ?: 0,
                visibility = visibility,
                spoiler = spoilerPost,
                remindIds = remindIds.toList()
            )
        )
    }

    fun editorIsEmpty(): Boolean =
        text.isBlank() && images.isEmpty() && video == null &&
            visibility == Moment.VISIBILITY_PUBLIC && !spoilerPost &&
            remindIds.isEmpty()

    LaunchedEffect(momentsDraftLoaded) {
        if (momentsDraftLoaded && !draftDecisionDone) {
            draftDecisionDone = true
            val saved = momentsDraft
            if (saved != null && editorIsEmpty() && !resumeDismissed) {
                resumeDialogOpen = true
            } else {
                saveArmed = true
            }
        }
    }
    LaunchedEffect(text, images, video, visibility, spoilerPost, remindIds) {
        if (!saveArmed) {
            // The resume dialog was dismissed without a choice: only
            // start saving once the user actually types something —
            // an untouched empty editor must never clear the draft
            // they have not decided on yet.
            if (!editorIsEmpty()) saveArmed = true else return@LaunchedEffect
        }
        if (resumeDialogOpen) return@LaunchedEffect
        kotlinx.coroutines.delay(500)
        saveCurrentDraft()
    }
    DisposableEffect(Unit) {
        onDispose {
            // Leaving the page keeps whatever is still in the editor (§96.2).
            if (saveArmed && !resumeDialogOpen) saveCurrentDraft()
        }
    }
    val videoTooLongText = stringResource(com.tuxunchat.android.R.string.moments_video_too_long)
    val tooLongText = stringResource(
        com.tuxunchat.android.R.string.input_too_long,
        com.tuxunchat.android.util.TextLimits.MOMENT_MAX
    )
    val videoFailedText = stringResource(com.tuxunchat.android.R.string.moments_video_failed)
    val imageFailedText = stringResource(com.tuxunchat.android.R.string.moments_image_read_failed)
    val notConfiguredText = stringResource(com.tuxunchat.android.R.string.moments_not_configured)
    val needsUpgradeText = stringResource(com.tuxunchat.android.R.string.moments_needs_upgrade)

    val videoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            when (val loaded = com.tuxunchat.android.util.VideoIntake.load(
                context, uri
            )) {
                is com.tuxunchat.android.util.VideoIntake.Result.Ok -> {
                    if (loaded.loaded.durationSec > 30) {
                        error = videoTooLongText
                        app.haptics.perform(HapticLevel.L4)
                    } else {
                        video = loaded.loaded
                        images = emptyList()
                        error = null
                    }
                }
                is com.tuxunchat.android.util.VideoIntake.Result.Rejected -> {
                    error = loaded.reason
                    app.haptics.perform(HapticLevel.L4)
                }
                com.tuxunchat.android.util.VideoIntake.Result.Failed -> {
                    error = videoFailedText
                    app.haptics.perform(HapticLevel.L4)
                }
            }
        }
    }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MAX_IMAGES)
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val shrunk = withContext(Dispatchers.IO) {
                uris.mapNotNull { ImageShrink.readAndShrink(context, it) }
            }
            if (shrunk.isEmpty() && uris.isNotEmpty()) {
                error = imageFailedText
                app.haptics.perform(HapticLevel.L4)
            } else {
                images = (images + shrunk).take(MAX_IMAGES)
                if (shrunk.isNotEmpty()) video = null
            }
        }
    }

    val canPublish = !publishing &&
        (text.isNotBlank() || images.isNotEmpty() || video != null)

    // §60 F10: moments media passes the same shared media gate
    // as chat (§59.19②) — quota block first, then the >10 MB
    // warning. Declared before publish() (local-fun ordering).
    var pendingBigSend by remember { mutableStateOf<(() -> Unit)?>(null) }
    var pendingBigSize by remember { mutableStateOf(0) }
    val mediaBlockedText = stringResource(
        com.tuxunchat.android.R.string.media_blocked_notice
    )

    fun publishNow() {
        publishing = true
        error = null
        scope.launch {
            val paths = mutableListOf<String>()
            var failure: String? = null
            for (bytes in images) {
                when (val up = app.moments.uploadImage(bytes)) {
                    is MomentsOutcome.Ok -> paths.add(up.value)
                    is MomentsOutcome.Failed -> {
                        failure = up.message
                        break
                    }
                    MomentsOutcome.NotConfigured -> {
                        failure = notConfiguredText
                        break
                    }
                    MomentsOutcome.NeedsUpgrade -> {
                        failure = needsUpgradeText
                        break
                    }
                }
            }
            var videoPath: String? = null
            if (failure == null && video != null) {
                when (val up = app.moments.uploadVideo(video!!.bytes)) {
                    is MomentsOutcome.Ok -> videoPath = up.value
                    is MomentsOutcome.Failed -> failure = up.message
                    MomentsOutcome.NotConfigured -> failure = notConfiguredText
                    MomentsOutcome.NeedsUpgrade -> failure = needsUpgradeText
                }
            }
            if (failure == null) {
                when (val published = app.moments.publish(
                    text,
                    paths,
                    visibility = visibility,
                    videoPath = videoPath,
                    videoDurationSec = video?.durationSec ?: 0,
                    remindUserIds = remindIds.toList(),
                    spoiler = spoilerPost && text.isNotBlank()
                )) {
                    is MomentsOutcome.Ok -> {
                        // §96.2: published — the draft is done, clear it.
                        app.momentsDrafts.clearDraft()
                        app.haptics.perform(HapticLevel.L2)
                        onPublished()
                        return@launch
                    }
                    is MomentsOutcome.Failed -> failure = published.message
                    MomentsOutcome.NotConfigured ->
                        failure = notConfiguredText
                    MomentsOutcome.NeedsUpgrade ->
                        failure = needsUpgradeText
                }
            }
            publishing = false
            error = failure
            // §135 F1: a failed publish must not leave its uploads
            // behind as orphans (65 F1 class) — the success path
            // already returned above, so everything here failed.
            app.moments.deleteFiles(paths + listOfNotNull(videoPath))
            app.haptics.perform(HapticLevel.L4)
        }
    }

    fun publish() {
        if (!canPublish) return
        // §55.3 F6: the post body has a cap like every other text
        // surface — refused before anything uploads, text kept.
        if (com.tuxunchat.android.util.TextLimits.overLimit(
                text.trim(), com.tuxunchat.android.util.TextLimits.MOMENT_MAX
            )
        ) {
            app.haptics.perform(HapticLevel.L4)
            error = tooLongText
            return
        }
        // §60 F10: the shared media gate (§59.19②) — text-only
        // posts skip it entirely.
        val mediaSizes = images.map { it.size } +
            listOfNotNull(video?.bytes?.size)
        if (mediaSizes.isNotEmpty()) {
            if (!app.mediaPolicy.mediaSendAllowed()) {
                app.haptics.perform(HapticLevel.L4)
                error = mediaBlockedText
                return
            }
            val big = mediaSizes.firstOrNull {
                it > com.tuxunchat.android.data.MediaPolicyRepository.BIG_FILE_BYTES
            }
            if (big != null) {
                pendingBigSize = big
                pendingBigSend = { publishNow() }
                return
            }
        }
        publishNow()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(com.tuxunchat.android.R.string.moments_compose_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(com.tuxunchat.android.R.string.moments_back))
                    }
                },
                actions = {
                    if (publishing) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .padding(end = 16.dp)
                                .size(20.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        TextButton(onClick = { publish() }, enabled = canPublish) {
                            Text(stringResource(com.tuxunchat.android.R.string.moments_compose_publish))
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            OutlinedTextField(
                value = text,
                onValueChange = {
                    text = it
                    error = null
                },
                placeholder = { Text(stringResource(com.tuxunchat.android.R.string.moments_compose_hint)) },
                minLines = 4,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.fillMaxWidth()
            )
            // Spoiler toggle (§59.18): at the text field's right
            // end, per the design card. On = the whole post body
            // renders under the noise cover until tapped.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (spoilerPost) {
                    Text(
                        stringResource(
                            com.tuxunchat.android.R.string.moments_spoiler_on_hint
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(end = 8.dp)
                    )
                }
                androidx.compose.material3.FilterChip(
                    selected = spoilerPost,
                    onClick = {
                        spoilerPost = !spoilerPost
                        app.haptics.perform(HapticLevel.L1)
                    },
                    label = {
                        Text(
                            stringResource(
                                com.tuxunchat.android.R.string.chat_attach_spoiler
                            )
                        )
                    }
                )
            }
            SelectedImagesGrid(
                images = images,
                onRemove = { index ->
                    images = images.filterIndexed { i, _ -> i != index }
                },
                onAdd = {
                    app.haptics.perform(HapticLevel.L1)
                    com.tuxunchat.android.util.SafeLaunch.launch(
                        picker,
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                }
            )
            if (video != null) {
                val loadedVideo = video!!
                val thumb = remember(loadedVideo) {
                    runCatching {
                        // Audit P4: bounded decode for the video tile.
                        ImageShrink.decodeBounded(loadedVideo.thumbJpeg, 1024)
                            ?.asImageBitmap()
                    }.getOrNull()
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(16.dp))
                        // §28.3: placeholder sits on the page ground —
                        // a higher container tone stays visible on it.
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                ) {
                    if (thumb != null) {
                        Image(
                            bitmap = thumb,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    Icon(
                        Icons.Filled.PlayArrow,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(40.dp)
                    )
                    Text(
                        com.tuxunchat.android.util.VideoLimits.durationLabel(
                            loadedVideo.durationSec
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(10.dp)
                    )
                    IconButton(
                        onClick = { video = null },
                        modifier = Modifier.align(Alignment.TopEnd)
                    ) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = stringResource(com.tuxunchat.android.R.string.moments_video_remove)
                        )
                    }
                }
            } else if (images.isEmpty()) {
                androidx.compose.material3.ListItem(
                    headlineContent = { Text(stringResource(com.tuxunchat.android.R.string.moments_add_video)) },
                    leadingContent = {
                        Icon(
                            Icons.Filled.Videocam,
                            contentDescription = null
                        )
                    },
                    modifier = Modifier.clickable {
                        app.haptics.perform(HapticLevel.L1)
                        com.tuxunchat.android.util.SafeLaunch.launch(
                            videoPicker,
                            PickVisualMediaRequest(
                                ActivityResultContracts.PickVisualMedia.VideoOnly
                            )
                        )
                    }
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    stringResource(com.tuxunchat.android.R.string.moments_visibility),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    androidx.compose.material3.FilterChip(
                        selected = visibility == Moment.VISIBILITY_PUBLIC,
                        onClick = { visibility = Moment.VISIBILITY_PUBLIC },
                        label = { Text(stringResource(com.tuxunchat.android.R.string.moments_visibility_public)) }
                    )
                    androidx.compose.material3.FilterChip(
                        selected = visibility == Moment.VISIBILITY_PRIVATE,
                        onClick = { visibility = Moment.VISIBILITY_PRIVATE },
                        label = { Text(stringResource(com.tuxunchat.android.R.string.moments_visibility_private)) }
                    )
                }
                Text(
                    if (visibility == Moment.VISIBILITY_PUBLIC) {
                        stringResource(com.tuxunchat.android.R.string.moments_visibility_public_sub)
                    } else {
                        stringResource(com.tuxunchat.android.R.string.moments_visibility_private_sub)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            androidx.compose.material3.ListItem(
                headlineContent = { Text(stringResource(com.tuxunchat.android.R.string.moments_remind)) },
                supportingContent = {
                    Text(
                        if (remindIds.isEmpty()) {
                            stringResource(com.tuxunchat.android.R.string.moments_remind_none)
                        } else {
                            stringResource(com.tuxunchat.android.R.string.moments_remind_count).format(remindIds.size)
                        }
                    )
                },
                trailingContent = {
                    Icon(
                        Icons.Filled.ChevronRight,
                        contentDescription = null
                    )
                },
                modifier = Modifier.clickable {
                    app.haptics.perform(HapticLevel.L1)
                    remindPickerOpen = true
                }
            )
            Text(
                text = stringResource(com.tuxunchat.android.R.string.moments_privacy_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (error != null) {
                Text(
                    text = error!!,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
    if (resumeDialogOpen) {
        // §96.2: an unfinished post is waiting — resume it or throw
        // it away. Dismissing the dialog (back) leaves the draft
        // alone; it is asked about again next time the page opens.
        val savedDraft = momentsDraft
        androidx.compose.material3.AlertDialog(
            onDismissRequest = {
                resumeDialogOpen = false
                resumeDismissed = true
            },
            title = {
                Text(stringResource(com.tuxunchat.android.R.string.moments_draft_resume_title))
            },
            text = {
                Text(stringResource(com.tuxunchat.android.R.string.moments_draft_resume_body))
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        resumeDialogOpen = false
                        saveArmed = true
                        val draft = savedDraft
                        if (draft != null) {
                            scope.launch {
                                val media = app.momentsDrafts.loadDraftMedia(draft)
                                text = draft.text
                                images = media.images
                                video = media.video
                                visibility =
                                    com.tuxunchat.android.data.MomentsDraftLogic
                                        .normalizeVisibility(draft.visibility)
                                spoilerPost = draft.spoiler
                                remindIds = draft.remindIds.toSet()
                            }
                        }
                    }
                ) {
                    Text(stringResource(com.tuxunchat.android.R.string.moments_draft_resume_continue))
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        resumeDialogOpen = false
                        saveArmed = true
                        app.momentsDrafts.clearDraft()
                    }
                ) {
                    Text(stringResource(com.tuxunchat.android.R.string.moments_draft_resume_discard))
                }
            }
        )
    }
    if (remindPickerOpen) {
        androidx.compose.runtime.LaunchedEffect(remindPickerOpen) {
            val friendships = app.friends.loadFriendships()
            if (friendships is RepoOutcome.Ok) {
                // §70 F6: only accepted friends can be reminded —
                // the raw rows include pending/rejected relations,
                // who cannot see the post in-app anyway (the
                // inbox gate needs an accepted row), and every
                // other people-picker lists accepted friends only.
                val loaded = app.friends.loadProfiles(
                    friendships.value
                        .filter { it.status == Friendship.STATUS_ACCEPTED }
                        .map { it.otherId(profile.id) }
                )
                if (loaded is RepoOutcome.Ok) {
                    remindFriends = loaded.value.values.map { app.displayProfile(it) }
                }
            }
        }
    if (pendingBigSend != null) {
        // §59.19② / §60 F10: the >10 MB warning, same copy and
        // shape as the chat gate's — nothing uploaded yet.
        val sizeLabel = com.tuxunchat.android.util.ByteSize.label(pendingBigSize.toLong())
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pendingBigSend = null },
            title = {
                Text(stringResource(com.tuxunchat.android.R.string.media_big_title))
            },
            text = {
                Text(
                    stringResource(
                        com.tuxunchat.android.R.string.media_big_body, sizeLabel
                    )
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        val action = pendingBigSend
                        pendingBigSend = null
                        action?.invoke()
                    }
                ) {
                    Text(stringResource(com.tuxunchat.android.R.string.media_big_send))
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = { pendingBigSend = null }
                ) {
                    Text(stringResource(com.tuxunchat.android.R.string.common_cancel))
                }
            }
        )
    }

        androidx.compose.material3.AlertDialog(
            onDismissRequest = { remindPickerOpen = false },
            title = { Text(stringResource(com.tuxunchat.android.R.string.moments_remind)) },
            text = {
                androidx.compose.foundation.lazy.LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 400.dp)
                ) {
                    // Audit U9: no friends to remind — words, not a blank dialog.
                    if (remindFriends.isEmpty()) {
                        item {
                            Text(
                                stringResource(com.tuxunchat.android.R.string.picker_no_friends),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 12.dp)
                            )
                        }
                    }
                    items(remindFriends, key = { it.id }) { friend ->
                        androidx.compose.material3.ListItem(
                            headlineContent = { Text(friend.shownName) },
                            trailingContent = {
                                androidx.compose.material3.Checkbox(
                                    checked = friend.id in remindIds,
                                    onCheckedChange = { checked ->
                                        remindIds = if (checked) {
                                            (remindIds + friend.id).take(10).toSet()
                                        } else {
                                            remindIds - friend.id
                                        }
                                    }
                                )
                            },
                            modifier = Modifier.clickable {
                                remindIds = if (friend.id in remindIds) {
                                    remindIds - friend.id
                                } else {
                                    (remindIds + friend.id).take(10).toSet()
                                }
                            }
                        )
                    }
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = { remindPickerOpen = false }
                ) { Text(stringResource(com.tuxunchat.android.R.string.common_confirm)) }
            }
        )
    }
}

@Composable
private fun SelectedImagesGrid(
    images: List<ByteArray>,
    onRemove: (Int) -> Unit,
    onAdd: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val cells = images.size + if (images.size < MAX_IMAGES) 1 else 0
        (0 until cells).chunked(3).forEach { rowIndices ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                rowIndices.forEach { index ->
                    if (index < images.size) {
                        SelectedImageCell(
                            bytes = images[index],
                            onRemove = { onRemove(index) },
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainer)
                                .clickable { onAdd() },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Filled.Add,
                                contentDescription = stringResource(com.tuxunchat.android.R.string.moments_add_photo),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(32.dp)
                            )
                        }
                    }
                }
                repeat(3 - rowIndices.size) {
                    Box(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun SelectedImageCell(
    bytes: ByteArray,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bitmap = remember(bytes) {
        runCatching {
            // Audit P4: bounded decode for the compose grid cell.
            ImageShrink.decodeBounded(bytes, 512)?.asImageBitmap()
        }.getOrNull()
    }
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(12.dp))
            // §28.3: same placeholder-on-ground fix as the video tile.
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = stringResource(com.tuxunchat.android.R.string.moments_selected_photo),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        // 48dp hit area around the small visual × (design card §14.1):
        // the circle stays 22dp, the tap target does not.
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(48.dp)
                .clickable { onRemove() },
            contentAlignment = Alignment.TopEnd
        ) {
            Box(
                modifier = Modifier
                    .padding(4.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = stringResource(com.tuxunchat.android.R.string.moments_remove_photo),
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

private const val MAX_IMAGES = 9
