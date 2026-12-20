package com.tuxunchat.android.ui.groups

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.ui.res.stringResource
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.GroupLogic
import com.tuxunchat.android.data.GroupMemberListLogic
import com.tuxunchat.android.data.GroupMemberRow
import com.tuxunchat.android.data.GroupRow
import com.tuxunchat.android.data.displayName
import com.tuxunchat.android.data.GroupsOutcome
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.longPressCopy
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.ui.common.GroupAvatar
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.ui.common.CardRowColors
import com.tuxunchat.android.ui.common.GroupDivider
import com.tuxunchat.android.util.HapticLevel
import kotlinx.coroutines.launch

/**
 * Group management (design card §10): info card, rename (owner),
 * member grid with invite tile, kick (owner, long-press), leave and
 * dissolve with honest confirm dialogs.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun GroupManageScreen(
    app: TuxunChatApp,
    myProfile: Profile,
    groupId: String,
    onOpenInvite: () -> Unit,
    onOpenChatFiles: () -> Unit,
    onOpenHistory: () -> Unit = {},
    onLeftGroup: () -> Unit,
    onBack: () -> Unit,
    // §92.5: the invite-link page (link + QR + pending
    // applications), next to the direct-invite picker.
    onOpenInviteLink: () -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val groupsFlow by app.groups.myGroups.collectAsState()
    // §172.3: bot member ids for the roster marker.
    val botMemberIdsByGroup by app.groups.botMemberIds.collectAsState()
    val botMemberIds = botMemberIdsByGroup[groupId] ?: emptySet()
    val groupConvStates by app.groupStore.convStates.collectAsState()
    var group by remember { mutableStateOf<GroupRow?>(null) }
    var members by remember { mutableStateOf<List<GroupMemberRow>>(emptyList()) }
    var profiles by remember { mutableStateOf<Map<String, Profile>>(emptyMap()) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf<String?>(null) }
    var needsUpgrade by remember { mutableStateOf(false) }

    var renameOpen by remember { mutableStateOf(false) }
    var announcementOpen by remember { mutableStateOf(false) }
    var nicknameOpen by remember { mutableStateOf(false) }
    // §92.5: pending link applications, for the owner/admin
    // badge on the invite-link entry (counted on load, only
    // when this account may review them).
    var pendingJoinCount by remember { mutableStateOf(0) }
    var clearOpen by remember { mutableStateOf(false) }
    var transferTarget by remember {
        mutableStateOf<Pair<GroupMemberRow, Profile>?>(null)
    }
    var kickTarget by remember { mutableStateOf<Profile?>(null) }
    var leaveOpen by remember { mutableStateOf(false) }
    var dissolveOpen by remember { mutableStateOf(false) }
    var dissolveConfirmOpen by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }

    val notConfiguredText = stringResource(com.tuxunchat.android.R.string.gmanage_not_configured)
    val loadFailedText = stringResource(com.tuxunchat.android.R.string.common_load_failed)
    val onlyOwnerRenameText = stringResource(com.tuxunchat.android.R.string.gmanage_only_owner_rename)
    val nameSavedText2 = stringResource(com.tuxunchat.android.R.string.gmanage_name_saved)
    val kickedText = stringResource(com.tuxunchat.android.R.string.gmanage_kicked)
    val announcementSavedText = stringResource(com.tuxunchat.android.R.string.gmanage_announcement_saved)
    val nicknameSavedText = stringResource(com.tuxunchat.android.R.string.gmanage_nickname_saved)
    val transferredText = stringResource(com.tuxunchat.android.R.string.gmanage_transferred)
    val clearedText = stringResource(com.tuxunchat.android.R.string.gmanage_cleared)

    // §92.5: the pending-application badge. Only the
    // owner/admin can read the rows server-side, so only
    // they pay for the query. §93.4: extracted so the
    // realtime tick can re-count it without a full reload.
    suspend fun refreshPendingCount() {
        val freshGroup = group
        pendingJoinCount = if (freshGroup != null &&
            GroupLogic.canReviewJoinRequests(freshGroup, members, myProfile.id)
        ) {
            when (val outcome = app.groups.loadJoinRequests(groupId)) {
                is GroupsOutcome.Ok -> outcome.value.count { it.isPending }
                else -> 0
            }
        } else {
            0
        }
    }

    suspend fun load(silent: Boolean = false) {
        // §168 P0: a membership tick re-reads without the
        // spinner — the page is already on screen and only its
        // permissions may have moved.
        if (!silent) loading = true
        failed = null
        // §169.3: judge permissions by the server row, not the
        // cache — the old owner on a second device (realtime
        // missed or never subscribed) must not keep owner
        // surfaces. One light row read before judging.
        runCatching { app.groups.refreshGroupRow(groupId) }
        group = app.groups.groupById(groupId)
        when (val outcome = app.groups.loadMembers(groupId)) {
            is GroupsOutcome.Ok -> {
                members = outcome.value
                val loaded = app.friends.loadProfiles(outcome.value.map { it.userId })
                if (loaded is RepoOutcome.Ok) profiles = loaded.value
                if (!silent) loading = false
            }
            is GroupsOutcome.Failed -> {
                failed = outcome.message
                if (!silent) loading = false
            }
            GroupsOutcome.NotConfigured -> {
                failed = notConfiguredText
                loading = false
            }
            GroupsOutcome.NeedsUpgrade -> {
                needsUpgrade = true
                loading = false
            }
        }
        if (group == null) {
            app.groups.refreshMyGroups()
            group = app.groups.groupById(groupId)
        }
        refreshPendingCount()
        // §172.2: opening the manage page is the other
        // rotation entry — owner/admin rotates a pending key
        // in the background, the page itself never waits.
        scope.launch {
            runCatching { app.groups.maybeRotatePendingKey(groupId) }
        }
    }

    // Audit U11: an Error (not just an Exception) escaping an entry
    // load used to crash the whole page; land in the failed state
    // with a retry instead (the moments page set this precedent).
    LaunchedEffect(groupId) {
        try {
            load()
        } catch (e: Throwable) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            failed = loadFailedText
            loading = false
        }
    }
    // Keep the header name fresh after a rename.
    LaunchedEffect(groupsFlow) {
        val fresh = groupsFlow.firstOrNull { it.id == groupId }
        if (fresh != null) group = fresh
    }
    // §93.4: the pending badge follows the realtime tick — a
    // decision or a new application elsewhere updates the
    // number without reopening the page. No full reload, no
    // spinner; the tick's first value (0) is skipped.
    val joinTick by app.groups.joinRequestsChanged.collectAsState()
    LaunchedEffect(joinTick) {
        if (joinTick != 0L && !loading) refreshPendingCount()
    }
    // §168 P0: my role moved server-side (ownership transfer,
    // admin grant/revoke, mute) — re-read members and the group
    // row silently so an already-open management page gains or
    // loses its owner/admin surfaces without re-entry. The
    // repository refreshed the cached group row before bumping
    // this tick, so iAmOwner below judges by the new owner.
    val membershipTick by app.groups.myMembershipChanged.collectAsState()
    LaunchedEffect(membershipTick) {
        if (membershipTick != 0L && !loading) {
            try {
                load(silent = true)
            } catch (e: Throwable) {
                if (e is kotlinx.coroutines.CancellationException) throw e
            }
        }
    }
    // §169.3: light poll while the page is open — ownership /
    // admin / mute changes that realtime missed still land
    // within 30 s. Leaving the page cancels the effect.
    LaunchedEffect(groupId) {
        while (true) {
            kotlinx.coroutines.delay(30_000)
            if (!loading) {
                try {
                    load(silent = true)
                } catch (e: Throwable) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                }
            }
        }
    }

    val needsUpgradeText = stringResource(com.tuxunchat.android.R.string.gmanage_needs_upgrade)
    val updatedText = stringResource(com.tuxunchat.android.R.string.gmanage_updated)
    val actionFailedText = stringResource(com.tuxunchat.android.R.string.gmanage_action_failed)
    val adminFailNetworkText = stringResource(com.tuxunchat.android.R.string.gmanage_fail_network)
    val adminFailPermissionText = stringResource(com.tuxunchat.android.R.string.gmanage_fail_permission)
    val adminFailNotMemberText = stringResource(com.tuxunchat.android.R.string.gmanage_fail_not_member)
    val adminFailServerStepText = stringResource(com.tuxunchat.android.R.string.group_bot_server_step)

    // Audit D2: a failed management RPC names its failure class
    // (the repository classified it) instead of one blanket line.
    fun adminFailedText(): String =
        when (app.groups.lastAdminFailure) {
            com.tuxunchat.android.data.GroupAdminFailure.NETWORK ->
                adminFailNetworkText
            com.tuxunchat.android.data.GroupAdminFailure.NO_PERMISSION ->
                adminFailPermissionText
            com.tuxunchat.android.data.GroupAdminFailure.NOT_MEMBER ->
                adminFailNotMemberText
            // §172.1: schema-v32 not run yet — say so plainly.
            com.tuxunchat.android.data.GroupAdminFailure.RPC_MISSING ->
                adminFailServerStepText
            else -> actionFailedText
        }

    fun reportFailed(message: String) {
        app.haptics.perform(HapticLevel.L4)
        scope.launch { snackbar.showSnackbar(message) }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(com.tuxunchat.android.R.string.gmanage_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(com.tuxunchat.android.R.string.gmanage_back))
                    }
                }
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when {
                needsUpgrade -> GroupNeedsUpgradeState()
                loading -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) { CircularProgressIndicator() }
                failed != null -> EmptyState(
                    icon = Icons.Filled.WifiOff,
                    title = failed!!,
                    subtitle = stringResource(com.tuxunchat.android.R.string.gmanage_load_sub),
                    buttonText = stringResource(com.tuxunchat.android.R.string.gmanage_retry),
                    onButton = { scope.launch { load() } }
                )
                else -> {
                    val current = group
                    if (current == null) {
                        EmptyState(
                            icon = Icons.Filled.Groups,
                            title = stringResource(com.tuxunchat.android.R.string.gmanage_gone),
                            subtitle = stringResource(com.tuxunchat.android.R.string.gmanage_gone_sub)
                        )
                    } else {
                        GroupManageBody(
                            app = app,
                            group = current,
                            members = members,
                            botMemberIds = botMemberIds,
                            profiles = profiles,
                            myId = myProfile.id,
                            muted = groupConvStates[groupId]?.muted == true,
                            onToggleMute = { checked ->
                                app.haptics.perform(HapticLevel.L2)
                                scope.launch {
                                    app.groupStore.updateConvState(groupId) {
                                        it.copy(muted = checked)
                                    }
                                }
                            },
                            onRenameClick = {
                                if (GroupLogic.canRename(current, myProfile.id)) {
                                    renameOpen = true
                                } else {
                                    scope.launch {
                                        snackbar.showSnackbar(onlyOwnerRenameText)
                                    }
                                }
                            },
                            onInviteClick = {
                                app.haptics.perform(HapticLevel.L1)
                                onOpenInvite()
                            },
                            pendingJoinCount = pendingJoinCount,
                            onOpenInviteLink = {
                                app.haptics.perform(HapticLevel.L1)
                                onOpenInviteLink()
                            },
                            onKickTarget = { kickTarget = it },
                            onLeaveClick = { leaveOpen = true },
                            onDissolveClick = { dissolveOpen = true },
                            onAnnouncementClick = { announcementOpen = true },
                            onNicknameClick = { nicknameOpen = true },
                            onToggleAllMuted = { checked ->
                                app.haptics.perform(HapticLevel.L2)
                                scope.launch {
                                    if (!app.groups.setAllMuted(groupId, checked)) {
                                        reportFailed(adminFailedText())
                                    }
                                }
                            },
                            onToggleBotJoinBlocked = { checked ->
                                app.haptics.perform(HapticLevel.L2)
                                scope.launch {
                                    // §172.1: success flips the
                                    // cached row (the switch
                                    // follows it); failure keeps
                                    // the switch where it was
                                    // and says why, including
                                    // the server-step case.
                                    if (!app.groups.setBotJoinBlocked(
                                            groupId, checked
                                        )
                                    ) {
                                        reportFailed(adminFailedText())
                                    }
                                }
                            },
                            onOpenChatFiles = onOpenChatFiles,
                            onOpenHistory = onOpenHistory,
                            onClearClick = { clearOpen = true },
                            onToggleAdmin = { member ->
                                scope.launch {
                                    val newRole = if (member.role ==
                                        GroupMemberRow.ROLE_ADMIN
                                    ) {
                                        GroupMemberRow.ROLE_MEMBER
                                    } else {
                                        GroupMemberRow.ROLE_ADMIN
                                    }
                                    if (app.groups.setMemberRole(
                                            groupId, member.userId, newRole
                                        )
                                    ) {
                                        snackbar.showSnackbar(updatedText)
                                        load()
                                    } else {
                                        reportFailed(adminFailedText())
                                    }
                                }
                            },
                            onToggleMuteMember = { member, until ->
                                // The display name for the mute line
                                // (§97.2) comes from the profile map
                                // this screen already holds; the
                                // in-group nickname is the fallback,
                                // an empty name the last resort (the
                                // member is listed, so their profile
                                // is in the map in practice).
                                val targetName = profiles[member.userId]?.shownName
                                    ?.takeIf { it.isNotBlank() }
                                    ?: member.nickname.trim().takeIf { it.isNotEmpty() }
                                    ?: ""
                                scope.launch {
                                    if (app.groups.setMemberMute(
                                            groupId, member.userId, until
                                        )
                                    ) {
                                        snackbar.showSnackbar(updatedText)
                                        load()
                                        // §97.2: the mute / unmute
                                        // line — best-effort, never
                                        // overturns the mute itself.
                                        app.groups.postMuteNotice(
                                            groupId, targetName, until != null
                                        )
                                    } else {
                                        reportFailed(adminFailedText())
                                    }
                                }
                            },
                            onTransferTarget = { pair -> transferTarget = pair }
                        )
                    }
                }
            }
        }
    }

    // ---- dialogs ----

    if (renameOpen && group != null) {
        var name by remember { mutableStateOf(group!!.name) }
        AlertDialog(
            onDismissRequest = { renameOpen = false },
            title = { Text(stringResource(com.tuxunchat.android.R.string.gmanage_rename)) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { if (it.length <= 30) name = it },
                    label = { Text(stringResource(com.tuxunchat.android.R.string.gmanage_name_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank() && !working,
                    onClick = {
                        working = true
                        scope.launch {
                            when (val outcome = app.groups.renameGroup(groupId, name.trim())) {
                                is GroupsOutcome.Ok -> {
                                    app.haptics.perform(HapticLevel.L2)
                                    renameOpen = false
                                    snackbar.showSnackbar(nameSavedText2)
                                }
                                is GroupsOutcome.Failed -> reportFailed(outcome.message)
                                GroupsOutcome.NotConfigured -> reportFailed(notConfiguredText)
                                GroupsOutcome.NeedsUpgrade -> reportFailed(needsUpgradeText)
                            }
                            working = false
                        }
                    }
                ) { Text(stringResource(com.tuxunchat.android.R.string.gmanage_save)) }
            },
            dismissButton = {
                TextButton(onClick = { renameOpen = false }) { Text(stringResource(com.tuxunchat.android.R.string.common_cancel)) }
            }
        )
    }

    val target = kickTarget
    if (target != null) {
        AlertDialog(
            onDismissRequest = { kickTarget = null },
            title = { Text(stringResource(com.tuxunchat.android.R.string.gmanage_kick_title)) },
            text = {
                Text(stringResource(com.tuxunchat.android.R.string.gmanage_kick_body).format(target.shownName))
            },
            confirmButton = {
                TextButton(
                    enabled = !working,
                    onClick = {
                        working = true
                        scope.launch {
                            when (val outcome = app.groups.kickMember(groupId, target.id)) {
                                is GroupsOutcome.Ok -> {
                                    app.haptics.perform(HapticLevel.L2)
                                    kickTarget = null
                                    snackbar.showSnackbar(kickedText)
                                    load()
                                }
                                is GroupsOutcome.Failed -> reportFailed(outcome.message)
                                GroupsOutcome.NotConfigured -> reportFailed(notConfiguredText)
                                GroupsOutcome.NeedsUpgrade -> reportFailed(needsUpgradeText)
                            }
                            working = false
                        }
                    }
                ) { Text(stringResource(com.tuxunchat.android.R.string.gmanage_kick)) }
            },
            dismissButton = {
                TextButton(onClick = { kickTarget = null }) { Text(stringResource(com.tuxunchat.android.R.string.common_cancel)) }
            }
        )
    }

    if (leaveOpen) {
        AlertDialog(
            onDismissRequest = { leaveOpen = false },
            title = { Text(stringResource(com.tuxunchat.android.R.string.gmanage_leave_title)) },
            text = {
                Text(stringResource(com.tuxunchat.android.R.string.gmanage_leave_body))
            },
            confirmButton = {
                TextButton(
                    enabled = !working,
                    onClick = {
                        working = true
                        scope.launch {
                            when (val outcome = app.groups.leaveGroup(groupId)) {
                                is GroupsOutcome.Ok -> {
                                    app.haptics.perform(HapticLevel.L2)
                                    leaveOpen = false
                                    onLeftGroup()
                                }
                                is GroupsOutcome.Failed -> reportFailed(outcome.message)
                                GroupsOutcome.NotConfigured -> reportFailed(notConfiguredText)
                                GroupsOutcome.NeedsUpgrade -> reportFailed(needsUpgradeText)
                            }
                            working = false
                        }
                    }
                ) { Text(stringResource(com.tuxunchat.android.R.string.gmanage_leave)) }
            },
            dismissButton = {
                TextButton(onClick = { leaveOpen = false }) { Text(stringResource(com.tuxunchat.android.R.string.common_cancel)) }
            }
        )
    }

    if (dissolveOpen) {
        AlertDialog(
            onDismissRequest = { dissolveOpen = false },
            title = { Text(stringResource(com.tuxunchat.android.R.string.gmanage_dissolve)) },
            text = {
                Text(stringResource(com.tuxunchat.android.R.string.gmanage_dissolve_body))
            },
            confirmButton = {
                TextButton(onClick = {
                    dissolveOpen = false
                    dissolveConfirmOpen = true
                }) { Text(stringResource(com.tuxunchat.android.R.string.gmanage_continue)) }
            },
            dismissButton = {
                TextButton(onClick = { dissolveOpen = false }) { Text(stringResource(com.tuxunchat.android.R.string.common_cancel)) }
            }
        )
    }

    if (dissolveConfirmOpen) {
        AlertDialog(
            onDismissRequest = { dissolveConfirmOpen = false },
            title = { Text(stringResource(com.tuxunchat.android.R.string.gmanage_dissolve_confirm_title)) },
            text = { Text(stringResource(com.tuxunchat.android.R.string.gmanage_dissolve_confirm_body)) },
            confirmButton = {
                TextButton(
                    enabled = !working,
                    onClick = {
                        working = true
                        scope.launch {
                            when (val outcome = app.groups.dissolveGroup(groupId)) {
                                is GroupsOutcome.Ok -> {
                                    app.haptics.perform(HapticLevel.L2)
                                    dissolveConfirmOpen = false
                                    onLeftGroup()
                                }
                                is GroupsOutcome.Failed -> reportFailed(outcome.message)
                                GroupsOutcome.NotConfigured -> reportFailed(notConfiguredText)
                                GroupsOutcome.NeedsUpgrade -> reportFailed(needsUpgradeText)
                            }
                            working = false
                        }
                    }
                ) {
                    Text(
                        stringResource(com.tuxunchat.android.R.string.gmanage_dissolve),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { dissolveConfirmOpen = false }) { Text(stringResource(com.tuxunchat.android.R.string.gmanage_think_again)) }
            }
        )
    }

    if (announcementOpen && group != null) {
        var text by remember { mutableStateOf(group!!.announcement) }
        AlertDialog(
            onDismissRequest = { announcementOpen = false },
            title = { Text(stringResource(com.tuxunchat.android.R.string.gmanage_announcement_title)) },
            text = {
                // §41 F1: scrollable dialog text, same shape as the
                // §39 F4 fixes — at fontScale 1.3 on a short window
                // the field + hint must not push the buttons out.
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState())
                ) {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { if (it.length <= 500) text = it },
                        label = { Text(stringResource(com.tuxunchat.android.R.string.gmanage_announcement_title)) },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3
                    )
                    Text(
                        stringResource(com.tuxunchat.android.R.string.gmanage_announcement_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !working,
                    onClick = {
                        working = true
                        scope.launch {
                            when (val outcome = app.groups.updateAnnouncement(
                                groupId, text
                            )) {
                                is GroupsOutcome.Ok -> {
                                    app.haptics.perform(HapticLevel.L2)
                                    announcementOpen = false
                                    snackbar.showSnackbar(announcementSavedText)
                                }
                                is GroupsOutcome.Failed -> reportFailed(outcome.message)
                                GroupsOutcome.NotConfigured ->
                                    reportFailed(notConfiguredText)
                                GroupsOutcome.NeedsUpgrade ->
                                    reportFailed(needsUpgradeText)
                            }
                            working = false
                        }
                    }
                ) { Text(stringResource(com.tuxunchat.android.R.string.gmanage_save)) }
            },
            dismissButton = {
                TextButton(onClick = { announcementOpen = false }) {
                    Text(stringResource(com.tuxunchat.android.R.string.common_cancel))
                }
            }
        )
    }

    if (nicknameOpen) {
        var text by remember {
            mutableStateOf(
                members.firstOrNull { it.userId == myProfile.id }?.nickname.orEmpty()
            )
        }
        AlertDialog(
            onDismissRequest = { nicknameOpen = false },
            title = { Text(stringResource(com.tuxunchat.android.R.string.gmanage_nickname_title)) },
            text = {
                Column {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { if (it.length <= 30) text = it },
                        label = { Text(stringResource(com.tuxunchat.android.R.string.gmanage_nickname_title)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        stringResource(com.tuxunchat.android.R.string.gmanage_nickname_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !working,
                    onClick = {
                        working = true
                        scope.launch {
                            when (val outcome = app.groups.setMyGroupNickname(
                                groupId, text
                            )) {
                                is GroupsOutcome.Ok -> {
                                    app.haptics.perform(HapticLevel.L2)
                                    nicknameOpen = false
                                    snackbar.showSnackbar(nicknameSavedText)
                                    load()
                                }
                                is GroupsOutcome.Failed -> reportFailed(outcome.message)
                                GroupsOutcome.NotConfigured ->
                                    reportFailed(notConfiguredText)
                                GroupsOutcome.NeedsUpgrade ->
                                    reportFailed(needsUpgradeText)
                            }
                            working = false
                        }
                    }
                ) { Text(stringResource(com.tuxunchat.android.R.string.gmanage_save)) }
            },
            dismissButton = {
                TextButton(onClick = { nicknameOpen = false }) {
                    Text(stringResource(com.tuxunchat.android.R.string.common_cancel))
                }
            }
        )
    }

    val transfer = transferTarget
    if (transfer != null) {
        AlertDialog(
            onDismissRequest = { transferTarget = null },
            title = { Text(stringResource(com.tuxunchat.android.R.string.gmanage_transfer_title)) },
            text = {
                Text(
                    stringResource(com.tuxunchat.android.R.string.gmanage_transfer_body).format(
                        // §117.1: management dialogs use the server
                        // name, never my local remark.
                        transfer.second.shownName
                    )
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !working,
                    onClick = {
                        working = true
                        scope.launch {
                            if (app.groups.transferOwnership(
                                    groupId, transfer.first.userId
                                )
                            ) {
                                app.haptics.perform(HapticLevel.L2)
                                transferTarget = null
                                snackbar.showSnackbar(transferredText)
                                app.groups.refreshMyGroups()
                                load()
                            } else {
                                reportFailed(adminFailedText())
                            }
                            working = false
                        }
                    }
                ) { Text(stringResource(com.tuxunchat.android.R.string.gmanage_transfer)) }
            },
            dismissButton = {
                TextButton(onClick = { transferTarget = null }) {
                    Text(stringResource(com.tuxunchat.android.R.string.common_cancel))
                }
            }
        )
    }

    if (clearOpen) {
        AlertDialog(
            onDismissRequest = { clearOpen = false },
            title = { Text(stringResource(com.tuxunchat.android.R.string.gmanage_clear)) },
            text = { Text(stringResource(com.tuxunchat.android.R.string.chat_info_clear_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        clearOpen = false
                        scope.launch {
                            app.groupStore.clearGroupMessages(groupId)
                            snackbar.showSnackbar(clearedText)
                            app.haptics.perform(HapticLevel.L2)
                        }
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) { Text(stringResource(com.tuxunchat.android.R.string.common_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { clearOpen = false }) {
                    Text(stringResource(com.tuxunchat.android.R.string.common_cancel))
                }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GroupManageBody(
    app: TuxunChatApp,
    group: GroupRow,
    members: List<GroupMemberRow>,
    // §172.3: bot member ids for the roster marker.
    botMemberIds: Set<String> = emptySet(),
    profiles: Map<String, Profile>,
    myId: String,
    muted: Boolean,
    onToggleMute: (Boolean) -> Unit,
    onRenameClick: () -> Unit,
    onInviteClick: () -> Unit,
    // §92.5: invite-link entry + pending-application badge.
    pendingJoinCount: Int = 0,
    onOpenInviteLink: () -> Unit = {},
    onKickTarget: (Profile) -> Unit,
    onLeaveClick: () -> Unit,
    onDissolveClick: () -> Unit,
    onAnnouncementClick: () -> Unit = {},
    onNicknameClick: () -> Unit = {},
    onToggleAllMuted: (Boolean) -> Unit = {},
    onToggleBotJoinBlocked: (Boolean) -> Unit = {},
    onOpenChatFiles: () -> Unit = {},
    onOpenHistory: () -> Unit = {},
    onClearClick: () -> Unit = {},
    onToggleAdmin: (GroupMemberRow) -> Unit = {},
    onToggleMuteMember: (GroupMemberRow, Long?) -> Unit = { _, _ -> },
    onTransferTarget: (Pair<GroupMemberRow, Profile>) -> Unit = {}
) {
    val iAmOwner = GroupLogic.isOwner(group, myId)
    val myMemberRow = members.firstOrNull { it.userId == myId }
    val myRole = myMemberRow?.role ?: GroupMemberRow.ROLE_MEMBER
    val myNickname = myMemberRow?.nickname?.trim().orEmpty()
    val canInvite = GroupLogic.canInvite(members, myId)
    val orderedProfiles = members.mapNotNull { member ->
        profiles[member.userId]?.let { member to it }
    }.sortedByDescending { it.first.isOwner }
    // §98.2: the member search box state — hoisted above the
    // LazyColumn, never remembered inside its LazyListScope.
    var memberQuery by remember { mutableStateOf("") }
    // §98.1: the loaded roster, filtered by the query and grouped
    // by role; the display name is the one the tile shows.
    val memberCells = members.mapNotNull { member ->
        profiles[member.userId]?.let { member to it }
    }
    val filteredCells = GroupMemberListLogic.filterMembers(
        memberCells, memberQuery
    ) { app.displayName(it.second) }
    val memberSections = GroupMemberListLogic.groupSections(
        filteredCells, myId
    ) { app.displayName(it.second) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        // §44 F3: contentPadding, not a modifier padding — the list
        // scrolls edge to edge like the other card lists (favorites,
        // chat files, chat history) instead of clipping at 16.dp.
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Card {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GroupAvatar(
                        members = orderedProfiles.map { it.second },
                        size = 56
                    )
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            group.displayName,
                            style = MaterialTheme.typography.titleLarge
                        )
                        Text(
                            stringResource(com.tuxunchat.android.R.string.gmanage_members_count).format(members.size),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            stringResource(com.tuxunchat.android.R.string.gmanage_group_no).format(group.id.take(8)),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            // §74.6: the row shows the short form;
                            // long-press copies the FULL group id.
                            modifier = Modifier.longPressCopy(group.id)
                        )
                    }
                }
            }
        }
        item {
            Card {
                ListItem(
                    colors = CardRowColors(),
                    headlineContent = { Text(stringResource(com.tuxunchat.android.R.string.gmanage_dnd)) },
                    supportingContent = {
                        Text(stringResource(com.tuxunchat.android.R.string.gmanage_dnd_sub))
                    },
                    trailingContent = {
                        Switch(
                            checked = muted,
                            onCheckedChange = onToggleMute
                        )
                    }
                )
            }
        }
        item {
            Card {
                Column {
                    ListItem(
                        colors = CardRowColors(),
                        headlineContent = { Text(stringResource(com.tuxunchat.android.R.string.gmanage_announcement)) },
                        supportingContent = {
                            // §74.6: the announcement is long
                            // text — selectable (partial copy)
                            // rather than all-or-nothing.
                            androidx.compose.foundation.text.selection
                                .SelectionContainer {
                                    Text(
                                        group.announcement.trim().ifEmpty {
                                            stringResource(com.tuxunchat.android.R.string.gmanage_announcement_none)
                                        },
                                        maxLines = 2,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                    )
                                }
                        },
                        trailingContent = {
                            if (iAmOwner || myRole == GroupMemberRow.ROLE_ADMIN) {
                                Icon(
                                    Icons.Filled.ChevronRight,
                                    contentDescription = null
                                )
                            }
                        },
                        modifier = if (iAmOwner ||
                            myRole == GroupMemberRow.ROLE_ADMIN
                        ) {
                            Modifier.clickableRow(onClick = onAnnouncementClick)
                        } else {
                            Modifier
                        }
                    )
                    GroupDivider(16.dp)
                    ListItem(
                        colors = CardRowColors(),
                        headlineContent = { Text(stringResource(com.tuxunchat.android.R.string.gmanage_my_nickname)) },
                        supportingContent = {
                            Text(
                                myNickname.ifEmpty {
                                    stringResource(com.tuxunchat.android.R.string.gmanage_my_nickname_none)
                                }
                            )
                        },
                        trailingContent = {
                            Icon(Icons.Filled.ChevronRight, contentDescription = null)
                        },
                        modifier = Modifier.clickableRow(onClick = onNicknameClick)
                    )
                }
            }
        }
        item {
            Card {
                Column {
                    ListItem(
                        colors = CardRowColors(),
                        headlineContent = { Text(stringResource(com.tuxunchat.android.R.string.gmanage_all_mute)) },
                        supportingContent = { Text(stringResource(com.tuxunchat.android.R.string.gmanage_all_mute_sub)) },
                        trailingContent = {
                            Switch(
                                checked = group.allMuted,
                                enabled = iAmOwner ||
                                    myRole == GroupMemberRow.ROLE_ADMIN,
                                onCheckedChange = onToggleAllMuted
                            )
                        }
                    )
                    GroupDivider(16.dp)
                    // §172.1: the owner switch "no AI bots may
                    // join", same card as all-member mute.
                    // Non-owners see it read-only; the switch
                    // follows the cached group row, which the
                    // repository flips only after the RPC lands.
                    ListItem(
                        colors = CardRowColors(),
                        headlineContent = {
                            Text(
                                stringResource(
                                    com.tuxunchat.android.R.string
                                        .group_bot_join_blocked_title
                                )
                            )
                        },
                        supportingContent = {
                            Text(
                                stringResource(
                                    com.tuxunchat.android.R.string
                                        .group_bot_join_blocked_sub
                                )
                            )
                        },
                        trailingContent = {
                            Switch(
                                checked = group.botJoinBlocked,
                                enabled = iAmOwner,
                                onCheckedChange = onToggleBotJoinBlocked
                            )
                        }
                    )
                    GroupDivider(16.dp)
                    ListItem(
                        colors = CardRowColors(),
                        headlineContent = {
                            Text(stringResource(com.tuxunchat.android.R.string.history_title))
                        },
                        trailingContent = {
                            Icon(Icons.Filled.ChevronRight, contentDescription = null)
                        },
                        modifier = Modifier.clickableRow(onClick = onOpenHistory)
                    )
                    GroupDivider(16.dp)
                    ListItem(
                        colors = CardRowColors(),
                        headlineContent = { Text(stringResource(com.tuxunchat.android.R.string.gmanage_files)) },
                        trailingContent = {
                            Icon(Icons.Filled.ChevronRight, contentDescription = null)
                        },
                        modifier = Modifier.clickableRow(onClick = onOpenChatFiles)
                    )
                    GroupDivider(16.dp)
                    ListItem(
                        colors = CardRowColors(),
                        headlineContent = { Text(stringResource(com.tuxunchat.android.R.string.group_manage_invite)) },
                        supportingContent = { Text(stringResource(com.tuxunchat.android.R.string.group_manage_invite_sub)) },
                        trailingContent = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (GroupLogic.canReviewJoinRequests(group, members, myId) &&
                                    pendingJoinCount > 0
                                ) {
                                    Text(
                                        pendingJoinCount.toString(),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.padding(end = 4.dp)
                                    )
                                }
                                Icon(Icons.Filled.ChevronRight, contentDescription = null)
                            }
                        },
                        modifier = Modifier.clickableRow(onClick = onOpenInviteLink)
                    )
                    ListItem(
                        colors = CardRowColors(),
                        headlineContent = {
                            Text(
                                stringResource(com.tuxunchat.android.R.string.gmanage_clear),
                                color = MaterialTheme.colorScheme.error
                            )
                        },
                        modifier = Modifier.clickableRow(onClick = onClearClick)
                    )
                }
            }
        }
        item {
            Card {
                GroupDivider(16.dp)
                ListItem(
                    colors = CardRowColors(),
                    headlineContent = { Text(stringResource(com.tuxunchat.android.R.string.gmanage_name)) },
                    supportingContent = { Text(group.displayName) },
                    trailingContent = {
                        Text(
                            if (iAmOwner) {
                                stringResource(com.tuxunchat.android.R.string.gmanage_owner_can_edit)
                            } else {
                                stringResource(com.tuxunchat.android.R.string.gmanage_only_owner)
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    },
                    modifier = Modifier.clickableRow(onClick = onRenameClick)
                )
            }
        }
        item {
            Card {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(stringResource(com.tuxunchat.android.R.string.gmanage_members_title), style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = memberQuery,
                        onValueChange = { memberQuery = it },
                        placeholder = { Text(stringResource(com.tuxunchat.android.R.string.gmanage_member_search_hint)) },
                        leadingIcon = {
                            Icon(
                                Icons.Filled.Search,
                                contentDescription = null
                            )
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(12.dp))
                    if (memberQuery.isNotBlank() && filteredCells.isEmpty()) {
                        Text(
                            stringResource(com.tuxunchat.android.R.string.gmanage_member_search_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)
                        )
                    } else if (memberSections.isEmpty() && canInvite) {
                        // Defensive: the roster loaded but no profile
                        // resolved for anyone — the invite tile still
                        // shows on its own row, as before.
                        MemberGridRow(
                            app = app,
                            group = group,
                            members = members,
                            myId = myId,
                            iAmOwner = iAmOwner,
                            botMemberIds = botMemberIds,
                            rowCells = listOf(null),
                            onInviteClick = onInviteClick,
                            onKickTarget = onKickTarget,
                            onToggleAdmin = onToggleAdmin,
                            onToggleMuteMember = onToggleMuteMember,
                            onTransferTarget = onTransferTarget
                        )
                    } else {
                        memberSections.forEachIndexed { sectionIndex, section ->
                            Text(
                                when (section.role) {
                                    GroupMemberRow.ROLE_OWNER -> stringResource(com.tuxunchat.android.R.string.gmanage_owner_badge)
                                    GroupMemberRow.ROLE_ADMIN -> stringResource(com.tuxunchat.android.R.string.gmanage_members_section_admin, section.cells.size)
                                    else -> stringResource(com.tuxunchat.android.R.string.gmanage_members_section_member, section.cells.size)
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(8.dp))
                            val cells: List<Pair<GroupMemberRow, Profile>?> =
                                section.cells.map { it.first to it.second } +
                                    if (canInvite && memberQuery.isBlank() && sectionIndex == memberSections.lastIndex) listOf(null) else emptyList()
                            cells.chunked(4).forEach { rowCells ->
                                MemberGridRow(
                                    app = app,
                                    group = group,
                                    members = members,
                                    myId = myId,
                                    iAmOwner = iAmOwner,
                                    botMemberIds = botMemberIds,
                                    rowCells = rowCells,
                                    onInviteClick = onInviteClick,
                                    onKickTarget = onKickTarget,
                                    onToggleAdmin = onToggleAdmin,
                                    onToggleMuteMember = onToggleMuteMember,
                                    onTransferTarget = onTransferTarget
                                )
                            }
                        }
                    }
                    Text(
                        stringResource(com.tuxunchat.android.R.string.gmanage_history_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (iAmOwner) {
                        Text(
                            stringResource(com.tuxunchat.android.R.string.gmanage_owner_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        item {
            when {
                GroupLogic.canDissolve(group, myId) -> Button(
                    onClick = onDissolveClick,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) { Text(stringResource(com.tuxunchat.android.R.string.gmanage_dissolve)) }
                GroupLogic.canLeave(group, members, myId) -> Button(
                    onClick = onLeaveClick,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) { Text(stringResource(com.tuxunchat.android.R.string.gmanage_leave)) }
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

/**
 * One row of the member grid (§98.2): up to four member tiles
 * (or the invite tile), padded with spacers when short. The
 * per-cell menu gates are unchanged — only the grouping around
 * the rows is new, so the row body moved here verbatim.
 */
@Composable
private fun MemberGridRow(
    app: TuxunChatApp,
    group: GroupRow,
    members: List<GroupMemberRow>,
    myId: String,
    iAmOwner: Boolean,
    // §172.3: bot member ids for the tile marker.
    botMemberIds: Set<String> = emptySet(),
    rowCells: List<Pair<GroupMemberRow, Profile>?>,
    onInviteClick: () -> Unit,
    onKickTarget: (Profile) -> Unit,
    onToggleAdmin: (GroupMemberRow) -> Unit,
    onToggleMuteMember: (GroupMemberRow, Long?) -> Unit,
    onTransferTarget: (Pair<GroupMemberRow, Profile>) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        for (cell in rowCells) {
            if (cell == null) {
                InviteTile(
                    modifier = Modifier.weight(1f),
                    onClick = onInviteClick
                )
            } else {
                MemberTile(
                    app = app,
                    member = cell.first,
                    profile = cell.second,
                    kickable = GroupLogic.canKick(
                        group, members, myId, cell.first.userId
                    ),
                    onKick = { onKickTarget(cell.second) },
                    // §72 F5: two separate gates.
                    // Setting roles is owner-only
                    // server-side (§18.7), so only
                    // the owner sees that item;
                    // muting follows the server
                    // table (§97.5: owner mutes
                    // anyone but themselves,
                    // admin mutes plain members).
                    canSetRole = iAmOwner &&
                        cell.first.userId != myId,
                    canMuteMember = com.tuxunchat.android.data.GroupLogic.canMute(
                        group, members, myId, cell.first.userId
                    ),
                    isAdminMember = cell.first.role ==
                        GroupMemberRow.ROLE_ADMIN,
                    isMe = cell.first.userId == myId,
                    isBot = cell.first.userId in botMemberIds,
                    memberMuted = cell.first.isMuted(
                        System.currentTimeMillis()
                    ),
                    // §97.3: a muted tile says
                    // until when (or "until
                    // lifted") under the name —
                    // the same wording the muted
                    // person reads in the chat.
                    mutedUntilText = run {
                        val row = cell.first
                        val nowMs = System.currentTimeMillis()
                        if (!row.isMuted(nowMs)) null
                        else when (val label = com.tuxunchat.android.data.GroupMuteLogic
                            .formatMutedUntil(row.mutedUntil, nowMs)
                        ) {
                            com.tuxunchat.android.data.GroupMuteLogic.MutedUntilLabel.Indefinite ->
                                stringResource(com.tuxunchat.android.R.string.gmanage_muted_indefinite)
                            is com.tuxunchat.android.data.GroupMuteLogic.MutedUntilLabel.Until ->
                                stringResource(
                                    com.tuxunchat.android.R.string.gmanage_muted_until,
                                    label.text
                                )
                            com.tuxunchat.android.data.GroupMuteLogic.MutedUntilLabel.Expired -> null
                        }
                    },
                    // §72 F6: transfer needs only
                    // membership server-side — the
                    // old admins-only gate was an
                    // extra UI invention.
                    canTransfer = iAmOwner &&
                        cell.first.userId != myId,
                    onToggleAdmin = { onToggleAdmin(cell.first) },
                    onToggleMuteMember = { until ->
                        onToggleMuteMember(cell.first, until)
                    },
                    onTransfer = {
                        onTransferTarget(cell.first to cell.second)
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }
        repeat(4 - rowCells.size) {
            Spacer(Modifier.weight(1f))
        }
    }
    Spacer(Modifier.height(12.dp))
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MemberTile(
    app: TuxunChatApp,
    member: GroupMemberRow,
    profile: Profile,
    kickable: Boolean,
    onKick: () -> Unit,
    modifier: Modifier = Modifier,
    canSetRole: Boolean = false,
    canMuteMember: Boolean = false,
    isAdminMember: Boolean = false,
    isMe: Boolean = false,
    memberMuted: Boolean = false,
    mutedUntilText: String? = null,
    // §172.3: registered AI bot — marker under the name.
    isBot: Boolean = false,
    canTransfer: Boolean = false,
    onToggleAdmin: () -> Unit = {},
    onToggleMuteMember: (Long?) -> Unit = {},
    onTransfer: () -> Unit = {}
) {
    var menuOpen by remember { mutableStateOf(false) }
    // §117.1: the tile shows my remark for this member; my own
    // tile keeps my nickname (a remark is how I name someone
    // else). The group nickname stays out of the grid (§98.1).
    val displayName = if (isMe) profile.shownName else app.displayName(profile)
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box {
            AvatarBlock(
                displayName = displayName,
                username = profile.username,
                size = 52,
                avatarPath = profile.avatarPath,
                modifier = if (kickable || canSetRole || canMuteMember || canTransfer) {
                    Modifier.combinedClickable(
                        onClick = {},
                        onLongClick = { menuOpen = true }
                    )
                } else {
                    Modifier
                }
            )
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                if (canSetRole) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                if (isAdminMember) {
                                    stringResource(com.tuxunchat.android.R.string.gmanage_unset_admin)
                                } else {
                                    stringResource(com.tuxunchat.android.R.string.gmanage_set_admin)
                                }
                            )
                        },
                        onClick = {
                            menuOpen = false
                            app.haptics.perform(HapticLevel.L1)
                            onToggleAdmin()
                        }
                    )
                }
                if (canMuteMember) {
                    if (memberMuted) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    stringResource(com.tuxunchat.android.R.string.gmanage_unmute)
                                )
                            },
                            onClick = {
                                menuOpen = false
                                app.haptics.perform(HapticLevel.L1)
                                onToggleMuteMember(null)
                            }
                        )
                    } else {
                        // §72 F7 (§18.7) + §97.1: the mute duration
                        // menu — 10 minutes / 1 hour / 1 day /
                        // until lifted — instead of the single fixed
                        // hour the tile used to offer. The three
                        // finite durations come from
                        // GroupMuteLogic.DURATIONS_MS (single
                        // source, pinned by unit test); the fourth
                        // sends the indefinite sentinel.
                        val durationLabels = listOf(
                            com.tuxunchat.android.data.GroupMuteLogic.DURATIONS_MS[0] to
                                com.tuxunchat.android.R.string.gmanage_mute_10m,
                            com.tuxunchat.android.data.GroupMuteLogic.DURATIONS_MS[1] to
                                com.tuxunchat.android.R.string.gmanage_mute_1h,
                            com.tuxunchat.android.data.GroupMuteLogic.DURATIONS_MS[2] to
                                com.tuxunchat.android.R.string.gmanage_mute_1d
                        )
                        for ((durationMs, labelRes) in durationLabels) {
                            DropdownMenuItem(
                                text = { Text(stringResource(labelRes)) },
                                onClick = {
                                    menuOpen = false
                                    app.haptics.perform(HapticLevel.L1)
                                    onToggleMuteMember(
                                        System.currentTimeMillis() + durationMs
                                    )
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = {
                                Text(
                                    stringResource(com.tuxunchat.android.R.string.gmanage_mute_forever)
                                )
                            },
                            onClick = {
                                menuOpen = false
                                app.haptics.perform(HapticLevel.L1)
                                onToggleMuteMember(
                                    com.tuxunchat.android.data.GroupMuteLogic.INDEFINITE_UNTIL_MS
                                )
                            }
                        )
                    }
                }
                if (canTransfer) {
                    DropdownMenuItem(
                        text = { Text(stringResource(com.tuxunchat.android.R.string.gmanage_transfer)) },
                        onClick = {
                            menuOpen = false
                            app.haptics.perform(HapticLevel.L1)
                            onTransfer()
                        }
                    )
                }
                if (kickable) {
                    DropdownMenuItem(
                        text = { Text(stringResource(com.tuxunchat.android.R.string.gmanage_kick_title)) },
                        onClick = {
                            menuOpen = false
                            app.haptics.perform(HapticLevel.L1)
                            onKick()
                        }
                    )
                }
            }
        }
        Text(
            if (isMe) {
                stringResource(
                    com.tuxunchat.android.R.string.gmanage_member_name_me,
                    profile.shownName
                )
            } else {
                displayName
            },
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
        // §98.3: the role chip lives here now, under the name —
        // the avatar-corner owner chip is gone, so the member list,
        // the group profile page and the chat bubble all render
        // the same badge in the same place.
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            GroupRoleBadge(member.role)
            if (isBot) {
                GroupBotBadge()
            }
        }
        if (mutedUntilText != null) {
            Text(
                mutedUntilText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun InviteTile(modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outline,
                    shape = RoundedCornerShape(12.dp)
                )
                .clickableRow(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Filled.Add, contentDescription = stringResource(com.tuxunchat.android.R.string.gmanage_members_title))
        }
        Text(stringResource(com.tuxunchat.android.R.string.gmanage_invite), style = MaterialTheme.typography.labelMedium)
    }
}

/** Invite page: friend picker minus the people already in the group. */
@Composable
fun GroupInviteScreen(
    app: TuxunChatApp,
    myProfile: Profile,
    groupId: String,
    onDone: () -> Unit,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var memberIds by remember { mutableStateOf<Set<String>?>(null) }
    var working by remember { mutableStateOf(false) }
    // §34.3 F1: this picker was fully hardcoded Chinese (the create
    // side in GroupPickers already goes through resources) — hoist
    // the texts once, mirroring that pattern.
    val inviteTitle = stringResource(com.tuxunchat.android.R.string.picker_invite_title)
    val invitingText = stringResource(com.tuxunchat.android.R.string.picker_inviting)
    val invitePickText = stringResource(com.tuxunchat.android.R.string.picker_invite_pick)
    val inviteConfirmText = stringResource(com.tuxunchat.android.R.string.picker_invite_confirm)
    val notConfiguredText = stringResource(com.tuxunchat.android.R.string.contacts_not_configured)
    val groupsNotReadyText = stringResource(com.tuxunchat.android.R.string.picker_groups_not_ready)

    LaunchedEffect(groupId) {
        val outcome = app.groups.loadMembers(groupId)
        memberIds = if (outcome is GroupsOutcome.Ok) {
            outcome.value.map { it.userId }.toSet()
        } else {
            emptySet()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        FriendMultiPicker(
            app = app,
            myProfile = myProfile,
            title = inviteTitle,
            excludeIds = memberIds ?: emptySet(),
            minSelection = 1,
            confirmLabel = { count ->
                when {
                    working -> invitingText
                    count == 0 -> invitePickText
                    else -> inviteConfirmText.format(count)
                }
            },
            onConfirm = { picked ->
                if (working) return@FriendMultiPicker
                working = true
                scope.launch {
                    when (val outcome = app.groups.inviteMembers(groupId, picked)) {
                        is GroupsOutcome.Ok -> {
                            app.haptics.perform(HapticLevel.L2)
                            onDone()
                        }
                        is GroupsOutcome.Failed -> {
                            working = false
                            app.haptics.perform(HapticLevel.L4)
                            snackbar.showSnackbar(outcome.message)
                        }
                        GroupsOutcome.NotConfigured -> {
                            working = false
                            app.haptics.perform(HapticLevel.L4)
                            snackbar.showSnackbar(notConfiguredText)
                        }
                        GroupsOutcome.NeedsUpgrade -> {
                            working = false
                            app.haptics.perform(HapticLevel.L4)
                            snackbar.showSnackbar(groupsNotReadyText)
                        }
                    }
                }
            },
            onBack = onBack
        )
        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier.align(Alignment.BottomCenter)
        )
    }
}
