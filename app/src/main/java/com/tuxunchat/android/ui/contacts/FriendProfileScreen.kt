package com.tuxunchat.android.ui.contacts

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.selection.TextSelectionContainer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PersonOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.crypto.PublicKeyFingerprint
import com.tuxunchat.android.data.Friendship
import com.tuxunchat.android.data.GroupsOutcome
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.RelationState
import com.tuxunchat.android.data.Relations
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.longPressCopy
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.ui.common.GroupDivider
import com.tuxunchat.android.ui.common.ScrollPage
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.ui.common.CardRowColors
import com.tuxunchat.android.util.HapticLevel
import kotlinx.coroutines.launch

private sealed interface FriendProfileUi {
    data object Loading : FriendProfileUi
    data class Failed(val message: String) : FriendProfileUi
    data class Loaded(
        val profile: Profile,
        val relation: RelationState,
        /** When the accepted friendship row was created (§36.2); null when unknown. */
        val friendSinceMs: Long? = null
    ) : FriendProfileUi
}

/**
 * A user's profile page. The actions follow the live relation state:
 * friends get 发消息 + 删除好友， strangers get 添加好友， pending pairs
 * get the matching 处理 buttons.
 */
@Composable
fun FriendProfileScreen(
    app: TuxunChatApp,
    myProfile: Profile,
    userId: String,
    onOpenChat: (String) -> Unit,
    onOpenPermissions: () -> Unit = {},
    /** Mutual-groups page (§37.2), wired by the nav host. */
    onOpenCommonGroups: () -> Unit = {},
    /** This friend's moments page (§37.3), wired by the nav host. */
    onOpenFriendMoments: () -> Unit = {},
    /** Voice/video call entry (§36.2), wired by the nav host with the same permission gate as the chat page. */
    onStartCall: (peerId: String, video: Boolean) -> Unit = { _, _ -> },
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val convStates by app.chatStore.convStates.collectAsState()
    val siteConfig by app.siteConfig.state.collectAsState()
    val remarksMap by app.remarks.remarks.collectAsState()
    val tagsData by app.tags.state.collectAsState()
    var ui by remember { mutableStateOf<FriendProfileUi>(FriendProfileUi.Loading) }
    var busy by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var editRemark by remember { mutableStateOf(false) }
    var remarkInput by remember { mutableStateOf("") }
    var editTags by remember { mutableStateOf(false) }
    var tagChecked by remember { mutableStateOf<Set<String>>(emptySet()) }
    var newTagInput by remember { mutableStateOf("") }
    var newTagError by remember { mutableStateOf(false) }
    var fingerprintExpanded by remember { mutableStateOf(false) }
    // §37.1: the two new rows' assembly, keyed by user so one
    // friend's count/thumbnails never bleed into the next profile.
    var commonGroupCount by remember(userId) { mutableStateOf<Int?>(null) }
    var momentThumbs by remember(userId) { mutableStateOf<List<String>>(emptyList()) }

    fun toast(text: String) {
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }

    val notConfiguredText = stringResource(R.string.contacts_not_configured)
    val notConfiguredViewText = stringResource(R.string.profile_not_configured_view)
    val userGoneText = stringResource(R.string.profile_user_gone)
    val requestSentText = stringResource(R.string.contacts_request_sent)
    val withdrawnText = stringResource(R.string.contacts_withdrawn)
    val rejectedText = stringResource(R.string.contacts_rejected)
    val fingerprintCopiedText = stringResource(R.string.profile_fingerprint_copied)
    val remarkSavedText = stringResource(R.string.profile_remark_saved)
    val loadFailedText = stringResource(R.string.common_load_failed)
    val deletedText = stringResource(R.string.profile_deleted)
    val acceptedText = stringResource(R.string.profile_accepted)
    val fingerprintClipLabel = stringResource(R.string.profile_clip_label)

    suspend fun load() {
        val profileOutcome = app.friends.profileById(userId)
        val profile = when (profileOutcome) {
            is RepoOutcome.Ok -> profileOutcome.value
            is RepoOutcome.Failed -> {
                ui = FriendProfileUi.Failed(profileOutcome.message)
                return
            }
            RepoOutcome.NotConfigured -> {
                ui = FriendProfileUi.Failed(notConfiguredViewText)
                return
            }
        }
        if (profile == null) {
            ui = FriendProfileUi.Failed(userGoneText)
            return
        }
        var relation = RelationState.NONE
        var friendSinceMs: Long? = null
        var friendships: List<Friendship> = emptyList()
        when (val rel = app.friends.loadFriendships()) {
            is RepoOutcome.Ok -> {
                friendships = rel.value
                relation = Relations.stateBetween(myProfile.id, userId, rel.value)
                // §36.2: the accepted row's creation stamp is the
                // "friends since" date; a missing or unparseable
                // stamp simply hides the row — never invent one.
                friendSinceMs = rel.value.firstOrNull { row ->
                    row.status == com.tuxunchat.android.data.Friendship.STATUS_ACCEPTED &&
                        row.otherId(myProfile.id) == userId &&
                        (row.requesterId == myProfile.id || row.addresseeId == myProfile.id)
                }?.createdAt?.let { stamp ->
                    runCatching { java.time.Instant.parse(stamp).toEpochMilli() }
                        .getOrNull()
                }
            }
            else -> Unit
        }
        ui = FriendProfileUi.Loaded(profile, relation, friendSinceMs)
        // §37.1: the moments/common-groups rows assemble best-effort
        // in the same load. Any failure leaves the rows plain (no
        // count, no thumbnails) and never blocks the profile itself.
        if (relation == RelationState.FRIEND) {
            runCatching {
                val common = app.groups.commonGroupsWith(userId)
                if (common is GroupsOutcome.Ok) {
                    commonGroupCount = common.value.size
                }
            }
            if (siteConfig.momentsEnabled) {
                momentThumbs = runCatching {
                    app.moments.authorThumbPaths(userId, friendships)
                }.getOrDefault(emptyList())
            }
        }
    }

    // Audit U11: an Error (not just an Exception) escaping an entry
    // load used to crash the whole page; land in the failed state
    // with a retry instead (the moments page set this precedent).
    LaunchedEffect(userId) {
        try {
            load()
        } catch (e: Throwable) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            ui = FriendProfileUi.Failed(loadFailedText)
        }
    }

    fun afterAction(message: String, level: HapticLevel, reload: Boolean = true, pop: Boolean = false) {
        app.haptics.perform(level)
        toast(message)
        if (pop) {
            onBack()
        } else if (reload) {
            scope.launch { load() }
        }
    }

    fun runAction(block: suspend () -> RepoOutcome<Unit>, okText: String, pop: Boolean = false) {
        busy = true
        scope.launch {
            when (val outcome = block()) {
                is RepoOutcome.Ok -> afterAction(okText, HapticLevel.L2, pop = pop)
                is RepoOutcome.Failed -> {
                    app.haptics.perform(HapticLevel.L4)
                    toast(outcome.message)
                }
                RepoOutcome.NotConfigured -> toast(notConfiguredText)
            }
            busy = false
        }
    }

    DetailScaffold(title = stringResource(R.string.profile_title), onBack = onBack) { padding ->
        when (val state = ui) {
            FriendProfileUi.Loading -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center
            ) { CircularProgressIndicator() }
            is FriendProfileUi.Failed -> Box(modifier = Modifier.padding(padding)) {
                EmptyState(
                    icon = Icons.Filled.PersonOff,
                    title = state.message,
                    subtitle = stringResource(R.string.contacts_check_network),
                    buttonText = stringResource(R.string.common_retry),
                    onButton = {
                        ui = FriendProfileUi.Loading
                        scope.launch { load() }
                    }
                )
            }
            is FriendProfileUi.Loaded -> {
                val profile = state.profile
                val remark = remarksMap[userId]
                // The big title honours my remark; the nickname stays
                // visible underneath when a remark is set (§13.2).
                val displayName = com.tuxunchat.android.data.DisplayNames
                    .resolve(profile, remark)
                val fingerprint = PublicKeyFingerprint.ofBase64(profile.publicKey)
                ScrollPage(padding) {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            AvatarBlock(
                                displayName = displayName,
                                username = profile.username,
                                size = 72,
                                avatarPath = profile.avatarPath
                            )
                            Text(
                                displayName,
                                style = MaterialTheme.typography.headlineSmall
                            )
                            if (remark != null) {
                                Text(
                                    stringResource(R.string.profile_nickname_line, profile.shownName),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            // §67 F9: exactly one TChatID line.
                            // The de-username pass (§59.22) had
                            // re-labelled the legacy username line
                            // to "TChatID: …" instead of removing
                            // it, and the dedicated TChatID line
                            // was added right below — the identity
                            // card showed the same line twice.
                            Text(
                                stringResource(
                                    R.string.me_tchatid_line, profile.shownTChatId
                                ),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                // §74.6: long-press copies their
                                // TChatID.
                                modifier = Modifier.longPressCopy(
                                    profile.shownTChatId
                                )
                            )
                            // Their description (§23.3): only when
                            // set — an unset bio shows no line at all.
                            profile.shownBio?.let { bio ->
                                // §74.6: a bio is long text — it
                                // takes a selection surface
                                // (partial copy), not all-or-nothing.
                                androidx.compose.foundation.text.selection
                                    .TextSelectionContainer {
                                        Text(
                                            bio,
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                            }
                            // Gender / region (§59.8): lines only
                            // appear when the owner set them.
                            if (profile.gender == Profile.GENDER_MALE) {
                                Text(
                                    stringResource(
                                        R.string.profile_gender_line,
                                        stringResource(R.string.profile_gender_male)
                                    ),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (profile.gender == Profile.GENDER_FEMALE) {
                                Text(
                                    stringResource(
                                        R.string.profile_gender_line,
                                        stringResource(R.string.profile_gender_female)
                                    ),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            profile.region?.takeIf { it.isNotBlank() }?.let { region ->
                                Text(
                                    stringResource(R.string.profile_region_line, region),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    // Their current status (§59.13): a row when
                    // one is live; tapping opens the viewer sheet.
                    var theirStatus by remember(userId) {
                        mutableStateOf<com.tuxunchat.android.data.StatusRow?>(null)
                    }
                    var theirStatusOpen by remember { mutableStateOf(false) }
                    LaunchedEffect(userId) {
                        theirStatus = app.statuses.statusOf(userId)
                    }
                    if (theirStatus != null) {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            androidx.compose.material3.ListItem(
                                headlineContent = {
                                    Text(stringResource(R.string.status_row_title))
                                },
                                supportingContent = {
                                    com.tuxunchat.android.ui.me.StatusLineText(
                                        theirStatus!!
                                    )
                                },
                                leadingContent = {
                                    Icon(
                                        Icons.Filled.EmojiEmotions,
                                        contentDescription = null
                                    )
                                },
                                colors = com.tuxunchat.android.ui.common.CardRowColors(),
                                modifier = Modifier.clickableRow {
                                    app.haptics.perform(HapticLevel.L1)
                                    theirStatusOpen = true
                                }
                            )
                        }
                    }
                    if (theirStatusOpen && theirStatus != null) {
                        com.tuxunchat.android.ui.me.StatusViewSheet(
                            app = app,
                            status = theirStatus!!,
                            author = profile,
                            myId = app.statuses.myId(),
                            onDismiss = { theirStatusOpen = false }
                        )
                    }
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            androidx.compose.foundation.layout.Row(
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Filled.Lock,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    stringResource(R.string.profile_fingerprint_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.padding(start = 8.dp)
                                )
                            }
                            if (fingerprint == null) {
                                Text(
                                    stringResource(R.string.profile_fingerprint_none),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                Text(
                                    text = if (fingerprintExpanded) {
                                        fingerprint
                                    } else {
                                        fingerprint.take(24) + " …"
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.clickableRow {
                                        fingerprintExpanded = !fingerprintExpanded
                                    }
                                )
                                Text(
                                    stringResource(R.string.profile_fingerprint_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                OutlinedButton(
                                    onClick = {
                                        val clipboard = context.getSystemService(
                                            Context.CLIPBOARD_SERVICE
                                        ) as ClipboardManager
                                        clipboard.setPrimaryClip(
                                            ClipData.newPlainText(fingerprintClipLabel, fingerprint)
                                        )
                                        app.haptics.perform(HapticLevel.L1)
                                        toast(fingerprintCopiedText)
                                    }
                                ) {
                                    Icon(Icons.Filled.ContentCopy, contentDescription = null)
                                    Text(stringResource(R.string.profile_copy_fingerprint), modifier = Modifier.padding(start = 8.dp))
                                }
                            }
                        }
                    }
                    AnimatedVisibility(visible = state.relation == RelationState.FRIEND) {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            ListItem(
                                colors = CardRowColors(),
                                headlineContent = { Text(stringResource(R.string.profile_remark)) },
                                supportingContent = {
                                    Text(
                                        if (remark != null) {
                                            stringResource(
                                                R.string.profile_remark_current, remark
                                            )
                                        } else {
                                            stringResource(R.string.profile_remark_unset)
                                        }
                                    )
                                },
                                trailingContent = {
                                    Icon(
                                        Icons.Filled.Edit,
                                        contentDescription = stringResource(R.string.profile_edit_remark)
                                    )
                                },
                                modifier = Modifier.clickableRow {
                                    remarkInput = remark ?: ""
                                    editRemark = true
                                    app.haptics.perform(HapticLevel.L1)
                                }
                            )
                        }
                    }
                    AnimatedVisibility(visible = state.relation == RelationState.FRIEND) {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            ListItem(
                                colors = CardRowColors(),
                                headlineContent = { Text(stringResource(R.string.tags_title)) },
                                supportingContent = {
                                    val friendTags = tagsData.assignments[userId]
                                        ?: emptySet()
                                    Text(
                                        if (friendTags.isEmpty()) {
                                            stringResource(R.string.tags_unset)
                                        } else {
                                            friendTags.joinToString(
                                                stringResource(R.string.list_comma_separator)
                                            )
                                        }
                                    )
                                },
                                trailingContent = {
                                    Icon(
                                        Icons.Filled.Edit,
                                        contentDescription = stringResource(R.string.tags_edit_title)
                                    )
                                },
                                modifier = Modifier.clickableRow {
                                    tagChecked = tagsData.assignments[userId] ?: emptySet()
                                    newTagInput = ""
                                    newTagError = false
                                    editTags = true
                                    app.haptics.perform(HapticLevel.L1)
                                }
                            )
                        }
                    }
                    AnimatedVisibility(visible = state.relation == RelationState.FRIEND) {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            ListItem(
                                colors = CardRowColors(),
                                headlineContent = { Text(stringResource(R.string.perm_title)) },
                                supportingContent = {
                                    Text(stringResource(R.string.perm_profile_hint))
                                },
                                trailingContent = {
                                    Icon(
                                        Icons.Filled.ChevronRight,
                                        contentDescription = null
                                    )
                                },
                                modifier = Modifier.clickableRow {
                                    app.haptics.perform(HapticLevel.L1)
                                    onOpenPermissions()
                                }
                            )
                        }
                    }
                    AnimatedVisibility(visible = state.relation == RelationState.FRIEND) {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            ListItem(
                                colors = CardRowColors(),
                                headlineContent = { Text(stringResource(R.string.profile_mute)) },
                                supportingContent = {
                                    Text(stringResource(R.string.profile_mute_desc))
                                },
                                trailingContent = {
                                    Switch(
                                        checked = convStates[userId]?.muted == true,
                                        onCheckedChange = { checked ->
                                            app.haptics.perform(HapticLevel.L2)
                                            scope.launch {
                                                app.chatStore.updateConvState(userId) {
                                                    it.copy(muted = checked)
                                                }
                                            }
                                        }
                                    )
                                }
                            )
                        }
                    }
                    // §36.2: "friends since" — display only, and
                    // only when the server row carried a parseable
                    // creation stamp.
                    AnimatedVisibility(
                        visible = state.relation == RelationState.FRIEND &&
                            state.friendSinceMs != null
                    ) {
                        val sinceDate = java.time.Instant
                            .ofEpochMilli(state.friendSinceMs ?: 0L)
                            .atZone(java.time.ZoneId.systemDefault())
                            .toLocalDate()
                        Card(modifier = Modifier.fillMaxWidth()) {
                            ListItem(
                                colors = CardRowColors(),
                                headlineContent = {
                                    Text(stringResource(R.string.profile_friend_since))
                                },
                                trailingContent = {
                                    Text(
                                        "${sinceDate.year}/${sinceDate.monthValue}/${sinceDate.dayOfMonth}",
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            )
                        }
                    }
                    // §37.1: moments + mutual groups, one card with
                    // two rows (WeChat profile rhythm). The moments
                    // row follows the site-wide moments flag; the
                    // thumbnails and the group count only appear
                    // once assembly produced real values.
                    AnimatedVisibility(visible = state.relation == RelationState.FRIEND) {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column {
                                if (siteConfig.momentsEnabled) {
                                    ListItem(
                                        colors = CardRowColors(),
                                        headlineContent = {
                                            Text(stringResource(R.string.main_moments))
                                        },
                                        trailingContent = {
                                            androidx.compose.foundation.layout.Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                momentThumbs.forEach { path ->
                                                    MomentThumb(path)
                                                }
                                                Icon(
                                                    Icons.Filled.ChevronRight,
                                                    contentDescription = null
                                                )
                                            }
                                        },
                                        modifier = Modifier.clickableRow {
                                            app.haptics.perform(HapticLevel.L1)
                                            onOpenFriendMoments()
                                        }
                                    )
                                    GroupDivider()
                                }
                                ListItem(
                                    colors = CardRowColors(),
                                    headlineContent = {
                                        Text(stringResource(R.string.profile_common_groups))
                                    },
                                    trailingContent = {
                                        androidx.compose.foundation.layout.Row(
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            if (commonGroupCount != null) {
                                                Text(
                                                    commonGroupCount.toString(),
                                                    style = MaterialTheme.typography.bodyLarge,
                                                    color = MaterialTheme
                                                        .colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.padding(end = 4.dp)
                                                )
                                            }
                                            Icon(
                                                Icons.Filled.ChevronRight,
                                                contentDescription = null
                                            )
                                        }
                                    },
                                    modifier = Modifier.clickableRow {
                                        app.haptics.perform(HapticLevel.L1)
                                        onOpenCommonGroups()
                                    }
                                )
                            }
                        }
                    }
                    AnimatedVisibility(visible = state.relation == RelationState.FRIEND) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(
                                onClick = {
                                    app.haptics.perform(HapticLevel.L1)
                                    onOpenChat(profile.id)
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(stringResource(R.string.profile_send_message)) }
                            // §36.2: the WeChat profile's second
                            // action row — voice / video call, under
                            // the same site-wide calls flag that
                            // gates the chat page's call button.
                            if (siteConfig.callsEnabled) {
                                androidx.compose.foundation.layout.Row(
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            app.haptics.perform(HapticLevel.L1)
                                            onStartCall(profile.id, false)
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) { Text(stringResource(R.string.chat_call_voice)) }
                                    OutlinedButton(
                                        onClick = {
                                            app.haptics.perform(HapticLevel.L1)
                                            onStartCall(profile.id, true)
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) { Text(stringResource(R.string.chat_call_video)) }
                                }
                            }
                            // Danger zone (§13.3): kept apart from the
                            // primary action, red text, full width.
                            Card(modifier = Modifier.fillMaxWidth()) {
                                TextButton(
                                    onClick = { confirmDelete = true },
                                    colors = ButtonDefaults.textButtonColors(
                                        contentColor = MaterialTheme.colorScheme.error
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text(stringResource(R.string.profile_delete_friend)) }
                            }
                        }
                    }
                    AnimatedVisibility(visible = state.relation == RelationState.NONE) {
                        Button(
                            onClick = {
                                runAction(
                                    { app.friends.sendRequest(profile.id) },
                                    requestSentText
                                )
                            },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(stringResource(R.string.profile_add_friend)) }
                    }
                    AnimatedVisibility(visible = state.relation == RelationState.OUTGOING_PENDING) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(
                                onClick = {},
                                enabled = false,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(stringResource(R.string.contacts_waiting)) }
                            OutlinedButton(
                                onClick = {
                                    runAction(
                                        { app.friends.removeRelation(profile.id) },
                                        withdrawnText
                                    )
                                },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(stringResource(R.string.profile_withdraw_request)) }
                        }
                    }
                    AnimatedVisibility(visible = state.relation == RelationState.INCOMING_PENDING) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(
                                onClick = {
                                    busy = true
                                    scope.launch {
                                        when (val outcome = app.friends.acceptRequest(profile.id)) {
                                            is RepoOutcome.Ok -> {
                                                // §66 F3: handled here, from
                                                // the profile side — the
                                                // request's notification is
                                                // stale now.
                                                app.interactionNotifier.cancel(
                                                    com.tuxunchat.android.util
                                                        .InteractionNotifier
                                                        .Kind.FRIEND_REQUEST,
                                                    profile.id
                                                )
                                                afterAction(
                                                    acceptedText, HapticLevel.L3
                                                )
                                            }
                                            is RepoOutcome.Failed -> {
                                                app.haptics.perform(HapticLevel.L4)
                                                toast(outcome.message)
                                            }
                                            RepoOutcome.NotConfigured -> toast(notConfiguredText)
                                        }
                                        busy = false
                                    }
                                },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(stringResource(R.string.profile_accept_request)) }
                            OutlinedButton(
                                onClick = {
                                    runAction(
                                        { app.friends.removeRelation(profile.id) },
                                        rejectedText
                                    )
                                },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(stringResource(R.string.contacts_reject)) }
                        }
                    }
                    AnimatedVisibility(visible = state.relation == RelationState.SELF) {
                        Text(
                            stringResource(R.string.profile_self_note),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (editTags) {
                    AlertDialog(
                        onDismissRequest = { editTags = false },
                        title = { Text(stringResource(R.string.tags_edit_title)) },
                        text = {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 420.dp)
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                for (tag in tagsData.tags) {
                                    androidx.compose.foundation.layout.Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickableRow {
                                                tagChecked = if (tag in tagChecked) {
                                                    tagChecked - tag
                                                } else {
                                                    tagChecked + tag
                                                }
                                            }
                                    ) {
                                        Checkbox(
                                            checked = tag in tagChecked,
                                            onCheckedChange = { checked ->
                                                tagChecked = if (checked) {
                                                    tagChecked + tag
                                                } else {
                                                    tagChecked - tag
                                                }
                                            }
                                        )
                                        Text(tag)
                                    }
                                }
                                androidx.compose.foundation.layout.Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    androidx.compose.material3.OutlinedTextField(
                                        value = newTagInput,
                                        onValueChange = {
                                            newTagInput = it
                                            newTagError = false
                                        },
                                        label = { Text(stringResource(R.string.tags_name_label)) },
                                        singleLine = true,
                                        isError = newTagError,
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(
                                        onClick = {
                                            val created = newTagInput.trim()
                                            if (app.tags.createTag(newTagInput)) {
                                                tagChecked = tagChecked + created
                                                newTagInput = ""
                                                app.haptics.perform(HapticLevel.L1)
                                            } else {
                                                newTagError = true
                                            }
                                        }
                                    ) { Text(stringResource(R.string.tags_new_inline)) }
                                }
                                if (newTagError) {
                                    Text(
                                        stringResource(R.string.tags_name_error),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                                Text(
                                    stringResource(R.string.tags_local_note),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    editTags = false
                                    app.tags.setFriendTags(userId, tagChecked)
                                    app.haptics.perform(HapticLevel.L2)
                                }
                            ) { Text(stringResource(R.string.common_save)) }
                        },
                        dismissButton = {
                            TextButton(onClick = { editTags = false }) {
                                Text(stringResource(R.string.common_cancel))
                            }
                        }
                    )
                }
                if (editRemark) {
                    AlertDialog(
                        onDismissRequest = { editRemark = false },
                        title = { Text(stringResource(R.string.profile_remark)) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                androidx.compose.material3.OutlinedTextField(
                                    value = remarkInput,
                                    onValueChange = { remarkInput = it },
                                    label = { Text(stringResource(R.string.profile_remark)) },
                                    singleLine = true,
                                    supportingText = {
                                        Text(
                                            "${remarkInput.length}/" +
                                                com.tuxunchat.android.data.DisplayNames.REMARK_MAX
                                        )
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Text(
                                    stringResource(R.string.profile_remark_dialog_note),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    editRemark = false
                                    app.remarks.setRemark(userId, remarkInput)
                                    app.haptics.perform(HapticLevel.L2)
                                    toast(remarkSavedText)
                                }
                            ) { Text(stringResource(R.string.common_save)) }
                        },
                        dismissButton = {
                            TextButton(onClick = { editRemark = false }) { Text(stringResource(R.string.common_cancel)) }
                        }
                    )
                }
                if (confirmDelete) {
                    AlertDialog(
                        onDismissRequest = { confirmDelete = false },
                        title = { Text(stringResource(R.string.profile_delete_title)) },
                        text = {
                            Text(
                                stringResource(R.string.profile_delete_body, displayName)
                            )
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    confirmDelete = false
                                    runAction(
                                        { app.friends.removeRelation(profile.id) },
                                        deletedText,
                                        pop = true
                                    )
                                }
                            ) {
                                Text(
                                    stringResource(R.string.common_delete),
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.profile_delete_cancel)) }
                        }
                    )
                }
            }
        }
    }
}
