package com.tuxunchat.android.ui.contacts

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.Female
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Male
import androidx.compose.material.icons.filled.MoreHoriz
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
    /** Friend settings page (§84.2b), wired by the nav host. */
    onOpenFriendSettings: () -> Unit = {},
    /** Mutual-groups page (§37.2), wired by the nav host. */
    onOpenCommonGroups: () -> Unit = {},
    /** This friend's moments page (§37.3), wired by the nav host. */
    onOpenFriendMoments: () -> Unit = {},
    /** Voice/video call entry (§36.2), wired by the nav host with the same permission gate as the chat page. */
    onStartCall: (peerId: String, video: Boolean) -> Unit = { _, _ -> },
    /** Homepage music (§87.4): opens the fullscreen player for this friend. */
    onOpenMusicPlayer: (String) -> Unit = {},
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val siteConfig by app.siteConfig.state.collectAsState()
    val remarksMap by app.remarks.remarks.collectAsState()
    val tagsData by app.tags.state.collectAsState()
    var ui by remember { mutableStateOf<FriendProfileUi>(FriendProfileUi.Loading) }
    var busy by remember { mutableStateOf(false) }
    // §84.2b: remark/tag editing, mute and delete live on the
    // friend settings page now; the profile keeps display + the
    // call chooser state.
    var callChooserOpen by remember { mutableStateOf(false) }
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
    val loadFailedText = stringResource(R.string.common_load_failed)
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

    // §120: a background profile refresh for this friend re-runs
    // the load (a pure cache hit now, zero network), so a changed
    // name or avatar appears without leaving the page. A failing
    // refresh never blanks the page — the stale profile stays and
    // the next open retries (same U11 shape as the entry load,
    // minus the Failed state: there is already content on screen).
    LaunchedEffect(Unit) {
        app.profileCache.updates.collect { ids ->
            if (userId in ids) {
                try {
                    load()
                } catch (e: Throwable) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                }
            }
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

    // §84.2: the reference's profile page has no title text —
    // the header block speaks for itself — and friends get the
    // "···" entry to the friend settings page in the top bar.
    DetailScaffold(
        title = "",
        onBack = onBack,
        actions = {
            val state = ui
            if (state is FriendProfileUi.Loaded &&
                state.relation == RelationState.FRIEND
            ) {
                androidx.compose.material3.IconButton(onClick = {
                    app.haptics.perform(HapticLevel.L1)
                    onOpenFriendSettings()
                }) {
                    Icon(
                        Icons.Filled.MoreHoriz,
                        contentDescription = stringResource(
                            R.string.friend_settings_title
                        )
                    )
                }
            }
        }
    ) { padding ->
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
                    // §84.2: header as a row block (reference
                    // 5405) — big avatar left, the text column
                    // right: name with the gender mark inline,
                    // TChatID line, region line; the bio spans
                    // the full width underneath.
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            androidx.compose.foundation.layout.Row {
                                AvatarBlock(
                                    displayName = displayName,
                                    username = profile.username,
                                    size = 76,
                                    avatarPath = profile.avatarPath
                                )
                                Column(
                                    modifier = Modifier.padding(start = 16.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    androidx.compose.foundation.layout.Row(
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            displayName,
                                            style = MaterialTheme.typography.headlineSmall
                                        )
                                        // Gender (§59.8) as the
                                        // reference's inline mark
                                        // next to the name.
                                        when (profile.gender) {
                                            Profile.GENDER_MALE -> Icon(
                                                Icons.Filled.Male,
                                                contentDescription = stringResource(
                                                    R.string.profile_gender_male
                                                ),
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier
                                                    .padding(start = 6.dp)
                                                    .size(20.dp)
                                            )
                                            Profile.GENDER_FEMALE -> Icon(
                                                Icons.Filled.Female,
                                                contentDescription = stringResource(
                                                    R.string.profile_gender_female
                                                ),
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier
                                                    .padding(start = 6.dp)
                                                    .size(20.dp)
                                            )
                                        }
                                    }
                                    if (remark != null) {
                                        Text(
                                            stringResource(
                                                R.string.profile_nickname_line,
                                                profile.shownName
                                            ),
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = MaterialTheme.colorScheme
                                                .onSurfaceVariant
                                        )
                                    }
                                    // §67 F9: exactly one TChatID line.
                                    Text(
                                        stringResource(
                                            R.string.me_tchatid_line,
                                            profile.shownTChatId
                                        ),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme
                                            .onSurfaceVariant,
                                        // §74.6: long-press copies
                                        // their TChatID.
                                        modifier = Modifier.longPressCopy(
                                            profile.shownTChatId
                                        )
                                    )
                                    profile.region?.takeIf { it.isNotBlank() }
                                        ?.let { region ->
                                            Text(
                                                stringResource(
                                                    R.string.profile_region_line, region
                                                ),
                                                style = MaterialTheme.typography.bodyLarge,
                                                color = MaterialTheme.colorScheme
                                                    .onSurfaceVariant
                                            )
                                        }
                                }
                            }
                            // Their description (§23.3): only when
                            // set — an unset bio shows no line at all.
                            profile.shownBio?.let { bio ->
                                // §74.6: a bio is long text — it
                                // takes a selection surface
                                // (partial copy), not all-or-nothing.
                                androidx.compose.foundation.text.selection
                                    .SelectionContainer {
                                        Text(
                                            bio,
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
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
                    // Their homepage music (§87.4): under the status
                    // row, above the action area — absent entirely
                    // when they never set a song.
                    if (profile.hasMusic) {
                        com.tuxunchat.android.ui.music.ProfileMusicCapsule(
                            app = app,
                            profile = profile,
                            onOpenPlayer = { onOpenMusicPlayer(userId) }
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
                    // §84.2: one 资料 group (reference 5405's
                    // grouped rows): remark and tags show their
                    // values and open the friend settings page to
                    // edit; permissions and mute live there too
                    // (§84.2b). "Friends since" (§36.2) stays a
                    // display row inside the same group, only when
                    // the server row carried a parseable stamp.
                    AnimatedVisibility(visible = state.relation == RelationState.FRIEND) {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column {
                                ListItem(
                                    colors = CardRowColors(),
                                    headlineContent = {
                                        Text(stringResource(R.string.profile_remark))
                                    },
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
                                            Icons.Filled.ChevronRight,
                                            contentDescription = null
                                        )
                                    },
                                    modifier = Modifier.clickableRow {
                                        app.haptics.perform(HapticLevel.L1)
                                        onOpenFriendSettings()
                                    }
                                )
                                GroupDivider()
                                ListItem(
                                    colors = CardRowColors(),
                                    headlineContent = {
                                        Text(stringResource(R.string.tags_title))
                                    },
                                    supportingContent = {
                                        val friendTags = tagsData.assignments[userId]
                                            ?: emptySet()
                                        Text(
                                            if (friendTags.isEmpty()) {
                                                stringResource(R.string.tags_unset)
                                            } else {
                                                friendTags.joinToString(
                                                    stringResource(
                                                        R.string.list_comma_separator
                                                    )
                                                )
                                            }
                                        )
                                    },
                                    trailingContent = {
                                        Icon(
                                            Icons.Filled.ChevronRight,
                                            contentDescription = null
                                        )
                                    },
                                    modifier = Modifier.clickableRow {
                                        app.haptics.perform(HapticLevel.L1)
                                        onOpenFriendSettings()
                                    }
                                )
                                if (state.friendSinceMs != null) {
                                    val sinceDate = java.time.Instant
                                        .ofEpochMilli(state.friendSinceMs)
                                        .atZone(java.time.ZoneId.systemDefault())
                                        .toLocalDate()
                                    GroupDivider()
                                    ListItem(
                                        colors = CardRowColors(),
                                        headlineContent = {
                                            Text(
                                                stringResource(
                                                    R.string.profile_friend_since
                                                )
                                            )
                                        },
                                        trailingContent = {
                                            Text(
                                                "${sinceDate.year}/${sinceDate.monthValue}/${sinceDate.dayOfMonth}",
                                                style = MaterialTheme.typography.bodyLarge,
                                                color = MaterialTheme.colorScheme
                                                    .onSurfaceVariant
                                            )
                                        }
                                    )
                                }
                            }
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
                    // §84.2: the action area is two centered
                    // full-width rows (reference 5405): send a
                    // message, and voice/video call — the call row
                    // opens a chooser, then runs the same gated
                    // onStartCall as before (§36.2). Delete moved
                    // to the friend settings page (§84.2b).
                    AnimatedVisibility(visible = state.relation == RelationState.FRIEND) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Card(modifier = Modifier.fillMaxWidth()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickableRow {
                                            app.haptics.perform(HapticLevel.L1)
                                            onOpenChat(profile.id)
                                        }
                                        .padding(vertical = 14.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        stringResource(R.string.profile_send_message),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            if (siteConfig.callsEnabled) {
                                Card(modifier = Modifier.fillMaxWidth()) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickableRow {
                                                app.haptics.perform(HapticLevel.L1)
                                                callChooserOpen = true
                                            }
                                            .padding(vertical = 14.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            stringResource(R.string.profile_call_action),
                                            style = MaterialTheme.typography.titleMedium
                                        )
                                    }
                                }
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
                if (callChooserOpen) {
                    AlertDialog(
                        onDismissRequest = { callChooserOpen = false },
                        title = {
                            Text(stringResource(R.string.profile_call_chooser_title))
                        },
                        text = {
                            Column {
                                ListItem(
                                    colors = CardRowColors(),
                                    headlineContent = {
                                        Text(stringResource(R.string.chat_call_voice))
                                    },
                                    modifier = Modifier.clickableRow {
                                        callChooserOpen = false
                                        app.haptics.perform(HapticLevel.L1)
                                        onStartCall(profile.id, false)
                                    }
                                )
                                ListItem(
                                    colors = CardRowColors(),
                                    headlineContent = {
                                        Text(stringResource(R.string.chat_call_video))
                                    },
                                    modifier = Modifier.clickableRow {
                                        callChooserOpen = false
                                        app.haptics.perform(HapticLevel.L1)
                                        onStartCall(profile.id, true)
                                    }
                                )
                            }
                        },
                        confirmButton = {},
                        dismissButton = {
                            TextButton(onClick = { callChooserOpen = false }) {
                                Text(stringResource(R.string.common_cancel))
                            }
                        }
                    )
                }
            }
        }
    }
}

/**
 * Friend settings (§84.2b, reference 5406): everything the
 * reference keeps behind its profile's "···" — remark and tags
 * editing (the same dialogs the profile used to host, logic
 * byte-identical), the permissions entry, the message mute
 * switch, and delete friend at the bottom. The profile page
 * itself now only displays values and navigates here.
 */
@Composable
fun FriendSettingsScreen(
    app: TuxunChatApp,
    userId: String,
    onOpenPermissions: () -> Unit = {},
    /** After delete succeeds — the nav host pops past the profile too. */
    onDeleted: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val remarksMap by app.remarks.remarks.collectAsState()
    val tagsData by app.tags.state.collectAsState()
    val convStates by app.chatStore.convStates.collectAsState()
    var shown by remember { mutableStateOf<Profile?>(null) }
    var failed by remember { mutableStateOf(false) }
    var editRemark by remember { mutableStateOf(false) }
    var remarkInput by remember { mutableStateOf("") }
    var editTags by remember { mutableStateOf(false) }
    var tagChecked by remember { mutableStateOf<Set<String>>(emptySet()) }
    var newTagInput by remember { mutableStateOf("") }
    var newTagError by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    fun toast(text: String) {
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }

    val remarkSavedText = stringResource(R.string.profile_remark_saved)
    val deletedText = stringResource(R.string.profile_deleted)
    val loadFailedText = stringResource(R.string.common_load_failed)
    val notConfiguredText = stringResource(R.string.contacts_not_configured)

    suspend fun load() {
        failed = false
        shown = (app.friends.profileById(userId) as? RepoOutcome.Ok)?.value
        if (shown == null) failed = true
    }

    LaunchedEffect(userId) {
        try {
            load()
        } catch (e: Throwable) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            failed = true
        }
    }

    DetailScaffold(
        title = stringResource(R.string.friend_settings_title),
        onBack = onBack
    ) { padding ->
        val profile = shown
        when {
            profile == null && !failed -> Box(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center
            ) { CircularProgressIndicator() }
            profile == null -> Box(modifier = Modifier.padding(padding)) {
                EmptyState(
                    icon = Icons.Filled.PersonOff,
                    title = loadFailedText,
                    subtitle = stringResource(R.string.contacts_check_network),
                    buttonText = stringResource(R.string.common_retry),
                    onButton = { scope.launch { load() } }
                )
            }
            else -> {
                val remark = remarksMap[userId]
                val displayName = com.tuxunchat.android.data.DisplayNames
                    .resolve(profile, remark)
                ScrollPage(padding) {
                    Text(
                        stringResource(R.string.friend_settings_profile_group),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column {
                            ListItem(
                                colors = CardRowColors(),
                                headlineContent = {
                                    Text(stringResource(R.string.profile_remark))
                                },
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
                                        Icons.Filled.ChevronRight,
                                        contentDescription = null
                                    )
                                },
                                modifier = Modifier.clickableRow {
                                    remarkInput = remark ?: ""
                                    editRemark = true
                                    app.haptics.perform(HapticLevel.L1)
                                }
                            )
                            GroupDivider()
                            ListItem(
                                colors = CardRowColors(),
                                headlineContent = {
                                    Text(stringResource(R.string.tags_title))
                                },
                                supportingContent = {
                                    val friendTags = tagsData.assignments[userId]
                                        ?: emptySet()
                                    Text(
                                        if (friendTags.isEmpty()) {
                                            stringResource(R.string.tags_unset)
                                        } else {
                                            friendTags.joinToString(
                                                stringResource(
                                                    R.string.list_comma_separator
                                                )
                                            )
                                        }
                                    )
                                },
                                trailingContent = {
                                    Icon(
                                        Icons.Filled.ChevronRight,
                                        contentDescription = null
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
                            GroupDivider()
                            ListItem(
                                colors = CardRowColors(),
                                headlineContent = {
                                    Text(stringResource(R.string.perm_title))
                                },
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
                    Text(
                        stringResource(R.string.friend_settings_mute_group),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Card(modifier = Modifier.fillMaxWidth()) {
                        ListItem(
                            colors = CardRowColors(),
                            headlineContent = {
                                Text(stringResource(R.string.profile_mute))
                            },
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
                    Card(modifier = Modifier.fillMaxWidth()) {
                        TextButton(
                            onClick = { confirmDelete = true },
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = MaterialTheme.colorScheme.error
                            ),
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(stringResource(R.string.profile_delete_friend)) }
                    }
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
                                // §117.1: a visible clear entry — blank
                                // save already clears, but nothing on
                                // screen said so. Only when a remark
                                // exists; clearing restores the nickname.
                                if (remark != null) {
                                    TextButton(
                                        onClick = {
                                            editRemark = false
                                            remarkInput = ""
                                            app.remarks.setRemark(userId, "")
                                            app.haptics.perform(HapticLevel.L1)
                                            toast(remarkSavedText)
                                        },
                                        modifier = Modifier.align(Alignment.Start)
                                    ) {
                                        Text(
                                            stringResource(R.string.profile_remark_clear)
                                        )
                                    }
                                }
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
                            TextButton(onClick = { editRemark = false }) {
                                Text(stringResource(R.string.common_cancel))
                            }
                        }
                    )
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
                                    busy = true
                                    scope.launch {
                                        when (val outcome = app.friends
                                            .removeRelation(profile.id)
                                        ) {
                                            is RepoOutcome.Ok -> {
                                                // §141.3 F3: deleting a friend
                                                // must also drop their tag
                                                // assignments — otherwise the
                                                // tag rows keep counting a
                                                // friend who no longer exists.
                                                app.tags.setFriendTags(profile.id, emptySet())
                                                app.haptics.perform(HapticLevel.L2)
                                                toast(deletedText)
                                                onDeleted()
                                            }
                                            is RepoOutcome.Failed -> {
                                                app.haptics.perform(HapticLevel.L4)
                                                toast(outcome.message)
                                            }
                                            RepoOutcome.NotConfigured ->
                                                toast(notConfiguredText)
                                        }
                                        busy = false
                                    }
                                }
                            ) {
                                Text(
                                    stringResource(R.string.common_delete),
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { confirmDelete = false }) {
                                Text(stringResource(R.string.profile_delete_cancel))
                            }
                        }
                    )
                }
            }
        }
    }
}
