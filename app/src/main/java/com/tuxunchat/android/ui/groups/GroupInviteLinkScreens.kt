package com.tuxunchat.android.ui.groups

import android.widget.Toast
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.GroupInvitePreview
import com.tuxunchat.android.data.GroupJoinRequest
import com.tuxunchat.android.data.GroupLogic
import com.tuxunchat.android.data.GroupMemberRow
import com.tuxunchat.android.data.GroupRepository
import com.tuxunchat.android.data.GroupRow
import com.tuxunchat.android.data.GroupsOutcome
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.data.displayName
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.ui.common.GroupDivider
import com.tuxunchat.android.ui.common.ScrollPage
import com.tuxunchat.android.util.GroupInviteQrContent
import com.tuxunchat.android.util.HapticLevel
import com.tuxunchat.android.util.QrBitmap
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The group invite link page (design card §92.5): the link and
 * its QR code, copy / regenerate, and — for the owner and the
 * admins — the pending applications with approve / reject.
 *
 * Any member may share the link (generating it is not a
 * privilege); only the owner/admin reviews applications. The
 * honest line stays on the page, not in a sub-page: scanning is
 * only an application, and nobody sees a group message before
 * they are approved.
 */
@Composable
fun GroupInviteLinkScreen(
    app: TuxunChatApp,
    myProfile: Profile,
    groupId: String,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var groupName by remember { mutableStateOf("") }
    var linkToken by remember { mutableStateOf<String?>(null) }
    var canReview by remember { mutableStateOf(false) }
    var requests by remember { mutableStateOf<List<GroupJoinRequest>>(emptyList()) }
    var profiles by remember { mutableStateOf<Map<String, Profile>>(emptyMap()) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf<String?>(null) }
    var needsUpgrade by remember { mutableStateOf(false) }
    var regenOpen by remember { mutableStateOf(false) }
    var regenWorking by remember { mutableStateOf(false) }
    var decidingId by remember { mutableStateOf<String?>(null) }
    var keysPendingNote by remember { mutableStateOf(false) }

    val loadFailedText = stringResource(R.string.common_load_failed)
    val notConfiguredText = stringResource(R.string.gmanage_not_configured)
    val copiedText = stringResource(R.string.scan_copied)

    suspend fun loadRequests() {
        when (val outcome = app.groups.loadJoinRequests(groupId)) {
            is GroupsOutcome.Ok -> {
                requests = outcome.value
                val loaded = app.friends.loadProfiles(
                    outcome.value.map { it.userId }.distinct()
                )
                if (loaded is RepoOutcome.Ok) profiles = loaded.value
            }
            else -> Unit
        }
    }

    suspend fun load() {
        loading = true
        failed = null
        needsUpgrade = false
        keysPendingNote = false
        var group = app.groups.groupById(groupId)
        if (group == null) {
            app.groups.refreshMyGroups()
            group = app.groups.groupById(groupId)
        }
        groupName = group?.displayName.orEmpty()
        val members = when (val outcome = app.groups.loadMembers(groupId)) {
            is GroupsOutcome.Ok -> outcome.value
            else -> emptyList()
        }
        canReview = group != null &&
            GroupLogic.canReviewJoinRequests(group, members, myProfile.id)
        when (val outcome = app.groups.loadInviteLink(groupId)) {
            is GroupsOutcome.Ok -> {
                linkToken = outcome.value.token
                if (canReview) loadRequests()
                loading = false
            }
            is GroupsOutcome.Failed -> {
                failed = outcome.message
                loading = false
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
    }

    // §134.1: one approve/reject tap's outcome reporting — a
    // failed tap used to vanish silently (decide() collapsed
    // every failure to null), so the request just sat there
    // with no explanation. Each failure class says so now:
    // a refused/unknown tap toasts its message, a missing
    // backend toasts the not-configured line, a missing schema
    // flips the page to the upgrade state — the same shapes
    // the rest of this page already uses.
    fun reportDecide(outcome: GroupsOutcome<GroupRepository.JoinDecideResult>) {
        when (outcome) {
            is GroupsOutcome.Ok -> {
                if (!outcome.value.keysReady) keysPendingNote = true
            }
            is GroupsOutcome.Failed -> {
                app.haptics.perform(HapticLevel.L4)
                Toast.makeText(context, outcome.message, Toast.LENGTH_SHORT).show()
            }
            GroupsOutcome.NotConfigured -> {
                Toast.makeText(context, notConfiguredText, Toast.LENGTH_SHORT).show()
            }
            GroupsOutcome.NeedsUpgrade -> needsUpgrade = true
        }
    }

    LaunchedEffect(groupId) {
        try {
            load()
        } catch (e: Throwable) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            failed = loadFailedText
            loading = false
        }
    }

    val linkText = linkToken?.let { GroupInviteQrContent.build(it) }.orEmpty()
    val qrBitmap = remember(linkToken) {
        linkToken?.let {
            QrBitmap.encode(GroupInviteQrContent.build(it), 720)
        }
    }

    // §93.4: live refresh of the pending list. The realtime tick
    // (§93.3) reloads it the moment an application arrives or
    // changes state; the 20 s poll below is the fallback for
    // when realtime is not up yet (schema-v24 not run, or the
    // socket down). Both reloads are silent — no spinner, the
    // list just changes. Leaving the page cancels the poll.
    val joinTick by app.groups.joinRequestsChanged.collectAsState()
    LaunchedEffect(joinTick) {
        if (joinTick != 0L && canReview && !loading) {
            loadRequests()
        }
    }
    LaunchedEffect(canReview) {
        if (!canReview) return@LaunchedEffect
        while (true) {
            delay(GroupLogic.JOIN_REQUESTS_POLL_MS)
            if (canReview) loadRequests()
        }
    }

    DetailScaffold(
        title = stringResource(R.string.group_invite_link_title),
        onBack = onBack
    ) { padding ->
        when {
            loading -> Box(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center
            ) { CircularProgressIndicator() }
            needsUpgrade -> EmptyState(
                icon = Icons.Filled.WifiOff,
                title = stringResource(R.string.group_invite_needs_upgrade),
                subtitle = stringResource(R.string.gmanage_needs_upgrade),
                buttonText = stringResource(R.string.common_retry),
                onButton = { scope.launch { load() } },
                modifier = Modifier.padding(padding)
            )
            failed != null -> EmptyState(
                icon = Icons.Filled.WifiOff,
                title = failed!!,
                subtitle = stringResource(R.string.gmanage_load_sub),
                buttonText = stringResource(R.string.common_retry),
                onButton = { scope.launch { load() } },
                modifier = Modifier.padding(padding)
            )
            else -> ScrollPage(padding) {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (groupName.isNotEmpty()) {
                        Text(
                            groupName,
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Card {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            val bitmap = qrBitmap
                            if (bitmap != null) {
                                Image(
                                    bitmap = bitmap.asImageBitmap(),
                                    contentDescription = stringResource(
                                        R.string.group_invite_link_qr_title
                                    ),
                                    modifier = Modifier.size(240.dp)
                                )
                            } else {
                                Text(
                                    stringResource(R.string.group_invite_link_qr_failed),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            SelectionContainer {
                                Text(
                                    linkText,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Button(
                                    onClick = {
                                        app.haptics.perform(HapticLevel.L1)
                                        clipboard.setText(AnnotatedString(linkText))
                                        Toast.makeText(
                                            context, copiedText,
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(stringResource(R.string.group_invite_link_copy))
                                }
                                OutlinedButton(
                                    onClick = { regenOpen = true },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(stringResource(R.string.group_invite_link_regenerate))
                                }
                            }
                        }
                    }
                    Text(
                        stringResource(R.string.group_invite_honest),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (canReview) {
                        Card {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text(
                                    stringResource(R.string.group_invite_pending_title),
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Spacer(Modifier.height(8.dp))
                                val pending = requests.filter { it.isPending }
                                if (pending.isEmpty()) {
                                    Text(
                                        stringResource(R.string.group_invite_pending_empty),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                for (request in pending) {
                                    val applicant = profiles[request.userId]
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 8.dp)
                                    ) {
                                        AvatarBlock(
                                            displayName = applicant?.shownName
                                                ?: request.userId.take(8),
                                            username = applicant?.username.orEmpty(),
                                            size = 44
                                        )
                                        Column(
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(start = 12.dp)
                                        ) {
                                            Text(
                                                applicant?.shownName
                                                    ?: request.userId.take(8),
                                                style = MaterialTheme.typography.titleMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                stringResource(
                                                    R.string.group_invite_applied_at,
                                                    request.createdAt?.take(10).orEmpty()
                                                ),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        val busy = decidingId == request.id
                                        TextButton(
                                            enabled = !busy,
                                            onClick = {
                                                decidingId = request.id
                                                scope.launch {
                                                    decide(
                                                        app, request.id, true,
                                                        onDone = { outcome ->
                                                            decidingId = null
                                                            reportDecide(outcome)
                                                            scope.launch { loadRequests() }
                                                        }
                                                    )
                                                }
                                            }
                                        ) {
                                            Text(stringResource(R.string.group_invite_approve))
                                        }
                                        TextButton(
                                            enabled = !busy,
                                            onClick = {
                                                decidingId = request.id
                                                scope.launch {
                                                    decide(
                                                        app, request.id, false,
                                                        onDone = { outcome ->
                                                            decidingId = null
                                                            reportDecide(outcome)
                                                            scope.launch { loadRequests() }
                                                        }
                                                    )
                                                }
                                            }
                                        ) {
                                            Text(stringResource(R.string.group_invite_reject))
                                        }
                                    }
                                }
                                if (keysPendingNote) {
                                    Text(
                                        stringResource(R.string.group_invite_keys_pending),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(top = 8.dp)
                                    )
                                }
                            }
                        }
                        val decided = requests.filter { !it.isPending }
                            .sortedByDescending { it.decidedAt.orEmpty() }
                            .take(20)
                        if (decided.isNotEmpty()) {
                            Card {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text(
                                        stringResource(R.string.group_invite_decided_title),
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    for (request in decided) {
                                        val applicant = profiles[request.userId]
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 6.dp)
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    applicant?.shownName
                                                        ?: request.userId.take(8),
                                                    style = MaterialTheme.typography.bodyLarge,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    stringResource(
                                                        R.string.group_invite_decided_at,
                                                        request.decidedAt?.take(10).orEmpty()
                                                    ),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            Text(
                                                stringResource(
                                                    if (request.isApproved) {
                                                        R.string.group_invite_approved
                                                    } else {
                                                        R.string.group_invite_rejected
                                                    }
                                                ),
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        if (request != decided.last()) {
                                            GroupDivider(0.dp)
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        Text(
                            stringResource(R.string.group_invite_review_only),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }

    if (regenOpen) {
        AlertDialog(
            onDismissRequest = { if (!regenWorking) regenOpen = false },
            title = { Text(stringResource(R.string.group_invite_regen_title)) },
            text = { Text(stringResource(R.string.group_invite_regen_body)) },
            confirmButton = {
                TextButton(
                    enabled = !regenWorking,
                    onClick = {
                        regenWorking = true
                        scope.launch {
                            when (val outcome = app.groups.loadInviteLink(
                                groupId, regenerate = true
                            )) {
                                is GroupsOutcome.Ok -> {
                                    linkToken = outcome.value.token
                                    app.haptics.perform(HapticLevel.L2)
                                    regenOpen = false
                                }
                                is GroupsOutcome.Failed -> {
                                    failed = outcome.message
                                    regenOpen = false
                                }
                                GroupsOutcome.NotConfigured -> {
                                    failed = notConfiguredText
                                    regenOpen = false
                                }
                                GroupsOutcome.NeedsUpgrade -> {
                                    needsUpgrade = true
                                    regenOpen = false
                                }
                            }
                            regenWorking = false
                        }
                    }
                ) { Text(stringResource(R.string.group_invite_regen_confirm)) }
            },
            dismissButton = {
                TextButton(
                    enabled = !regenWorking,
                    onClick = { regenOpen = false }
                ) { Text(stringResource(R.string.common_cancel)) }
            }
        )
    }
}

/**
 * One approve/reject tap (§134.1): the outcome rides through
 * whole — it used to collapse every failure to null, so a
 * failed tap showed nothing at all. The caller reports each
 * failure class itself (see reportDecide).
 */
private suspend fun decide(
    app: TuxunChatApp,
    requestId: String,
    approve: Boolean,
    onDone: (GroupsOutcome<GroupRepository.JoinDecideResult>) -> Unit
) {
    onDone(app.groups.decideJoinRequest(requestId, approve))
}

/**
 * The application page a link or a scanned code lands on
 * (§92.5): the group name, the member count and the owner's
 * name first — the applicant sees what they are asking to join
 * before anything else — then one honest button. Approving is
 * the owner/admin's job, in the app, never automatic.
 */
@Composable
fun GroupJoinScreen(
    app: TuxunChatApp,
    myProfile: Profile,
    token: String,
    onOpenGroupChat: (String) -> Unit,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var preview by remember { mutableStateOf<GroupInvitePreview?>(null) }
    var invalid by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf<String?>(null) }
    var needsUpgrade by remember { mutableStateOf(false) }
    var applying by remember { mutableStateOf(false) }
    var appliedStatus by remember { mutableStateOf<String?>(null) }

    val loadFailedText = stringResource(R.string.common_load_failed)
    val notConfiguredText = stringResource(R.string.gmanage_not_configured)

    suspend fun load() {
        loading = true
        failed = null
        needsUpgrade = false
        invalid = false
        when (val outcome = app.groups.previewInvite(token)) {
            is GroupsOutcome.Ok -> {
                preview = outcome.value
                invalid = outcome.value == null
                appliedStatus = outcome.value?.myStatus
                loading = false
            }
            is GroupsOutcome.Failed -> {
                failed = outcome.message
                loading = false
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
    }

    LaunchedEffect(token) {
        try {
            load()
        } catch (e: Throwable) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            failed = loadFailedText
            loading = false
        }
    }

    DetailScaffold(
        title = stringResource(R.string.group_join_title),
        onBack = onBack
    ) { padding ->
        when {
            loading -> Box(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center
            ) { CircularProgressIndicator() }
            needsUpgrade -> EmptyState(
                icon = Icons.Filled.WifiOff,
                title = stringResource(R.string.group_invite_needs_upgrade),
                subtitle = stringResource(R.string.gmanage_needs_upgrade),
                buttonText = stringResource(R.string.common_retry),
                onButton = { scope.launch { load() } },
                modifier = Modifier.padding(padding)
            )
            failed != null -> EmptyState(
                icon = Icons.Filled.WifiOff,
                title = failed!!,
                subtitle = stringResource(R.string.gmanage_load_sub),
                buttonText = stringResource(R.string.common_retry),
                onButton = { scope.launch { load() } },
                modifier = Modifier.padding(padding)
            )
            invalid -> EmptyState(
                icon = Icons.Filled.LinkOff,
                title = stringResource(R.string.group_join_invalid_title),
                subtitle = stringResource(R.string.group_join_invalid_sub),
                modifier = Modifier.padding(padding)
            )
            else -> {
                val current = preview
                if (current == null) {
                    EmptyState(
                        icon = Icons.Filled.LinkOff,
                        title = stringResource(R.string.group_join_invalid_title),
                        subtitle = stringResource(R.string.group_join_invalid_sub),
                        modifier = Modifier.padding(padding)
                    )
                } else {
                    ScrollPage(padding) {
                        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            Card {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    androidx.compose.foundation.layout.Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.size(56.dp)
                                    ) {
                                        androidx.compose.material3.Icon(
                                            Icons.Filled.GroupAdd,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(32.dp)
                                        )
                                    }
                                    Column(modifier = Modifier.padding(start = 12.dp)) {
                                        Text(
                                            GroupRow(
                                                id = current.groupId,
                                                name = current.name,
                                                ownerId = ""
                                            ).displayName,
                                            style = MaterialTheme.typography.titleLarge,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            stringResource(
                                                R.string.group_join_members_count,
                                                current.memberCount
                                            ),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        // §98.3: the owner wears the
                                        // same chip here as in the
                                        // member list and the chat
                                        // bubble — no "Owner:" prefix
                                        // text alongside it.
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                current.ownerName,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            GroupRoleBadge(GroupMemberRow.ROLE_OWNER)
                                        }
                                    }
                                }
                            }
                            Text(
                                stringResource(R.string.group_invite_honest),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            when {
                                current.isMember ||
                                    appliedStatus == GroupJoinRequest.STATUS_APPROVED ||
                                    appliedStatus == "member" -> {
                                    Text(
                                        stringResource(R.string.group_join_member_already),
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    Button(
                                        onClick = {
                                            scope.launch {
                                                app.groups.refreshMyGroups()
                                            }
                                            onOpenGroupChat(current.groupId)
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(stringResource(R.string.group_join_enter))
                                    }
                                }
                                appliedStatus == GroupJoinRequest.STATUS_PENDING -> {
                                    Text(
                                        stringResource(R.string.group_join_applied),
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                }
                                appliedStatus == GroupJoinRequest.STATUS_REJECTED -> {
                                    Text(
                                        stringResource(R.string.group_join_rejected),
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    Button(
                                        onClick = {
                                            if (applying) return@Button
                                            applying = true
                                            scope.launch {
                                                when (val outcome = app.groups.applyToJoin(token)) {
                                                    is GroupsOutcome.Ok -> {
                                                        appliedStatus = outcome.value
                                                        app.haptics.perform(HapticLevel.L2)
                                                    }
                                                    is GroupsOutcome.Failed -> {
                                                        failed = outcome.message
                                                    }
                                                    GroupsOutcome.NotConfigured -> {
                                                        failed = notConfiguredText
                                                    }
                                                    GroupsOutcome.NeedsUpgrade -> {
                                                        needsUpgrade = true
                                                    }
                                                }
                                                applying = false
                                            }
                                        },
                                        enabled = !applying,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(stringResource(R.string.group_join_reapply))
                                    }
                                }
                                else -> {
                                    Button(
                                        onClick = {
                                            if (applying) return@Button
                                            applying = true
                                            scope.launch {
                                                when (val outcome = app.groups.applyToJoin(token)) {
                                                    is GroupsOutcome.Ok -> {
                                                        appliedStatus = outcome.value
                                                        app.haptics.perform(HapticLevel.L2)
                                                    }
                                                    is GroupsOutcome.Failed -> {
                                                        failed = outcome.message
                                                    }
                                                    GroupsOutcome.NotConfigured -> {
                                                        failed = notConfiguredText
                                                    }
                                                    GroupsOutcome.NeedsUpgrade -> {
                                                        needsUpgrade = true
                                                    }
                                                }
                                                applying = false
                                            }
                                        },
                                        enabled = !applying,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            stringResource(
                                                if (applying) {
                                                    R.string.group_join_applying
                                                } else {
                                                    R.string.group_join_apply
                                                }
                                            )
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
