package com.tuxunchat.android.ui.me

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Construction
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.HowToReg
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.SystemUpdateAlt
import androidx.compose.material.icons.filled.ToggleOn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.AdminCheck
import com.tuxunchat.android.data.AdminFailureKind
import com.tuxunchat.android.data.AdminOverview
import com.tuxunchat.android.data.InviteCodeRow
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.ui.common.ScrollPage
import com.tuxunchat.android.ui.common.longPressCopy
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.ui.common.CardRowColors
import com.tuxunchat.android.ui.common.GroupDivider
import com.tuxunchat.android.util.ByteSize
import com.tuxunchat.android.util.HapticLevel
import com.tuxunchat.android.util.Validation
import kotlinx.coroutines.launch

/** §48.3: sizes go through the one shared formatter (util/ByteSize). */
internal fun adminFormatBytes(bytes: Long): String = ByteSize.label(bytes)

/** Server timestamps arrive as ISO strings; show date + hh:mm, nothing fancier. */
private fun shortTime(raw: String?): String =
    raw?.take(16)?.replace('T', ' ').orEmpty()

/**
 * The server storage card shared by the admin tools page and the
 * storage settings page. [usage] is null while loading or after a
 * failed load; [loaded] tells the two apart.
 */
@Composable
internal fun ServerStorageCard(usage: Pair<Long, Long>?, loaded: Boolean) {
    Card {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.Storage,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(end = 12.dp)
                )
                Text(
                    stringResource(R.string.admin_storage_title),
                    style = MaterialTheme.typography.titleMedium
                )
            }
            when {
                !loaded -> Text(
                    stringResource(R.string.admin_storage_loading),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                usage == null -> Text(
                    stringResource(R.string.admin_storage_failed),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                else -> {
                    Text(
                        stringResource(
                            R.string.admin_storage_db, adminFormatBytes(usage.first)
                        ),
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Text(
                        stringResource(
                            R.string.admin_storage_files, adminFormatBytes(usage.second)
                        ),
                        style = MaterialTheme.typography.bodyLarge
                    )
                }
            }
            Text(
                stringResource(R.string.admin_storage_estimate_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * The admin menu (§30.5): a three-state shell around the menu
 * content. A failed identity check is its own state with a reason
 * and a retry (audit U4) — it is never silently read as "not
 * admin", and the menu content below is only composed in the
 * confirmed-admin state.
 */
@Composable
fun AdminToolsScreen(
    app: TuxunChatApp,
    onOpenInviteCodes: () -> Unit,
    onOpenUsers: () -> Unit,
    onOpenAnnouncement: () -> Unit,
    onOpenRegistration: () -> Unit,
    onOpenFeatures: () -> Unit,
    onOpenMaintenance: () -> Unit,
    onOpenMinVersion: () -> Unit,
    // §90.3: the TCPay coin-management page (totals, grants,
    // per-user ledgers) — the menu itself is already admin-gated;
    // the RPCs re-check the admin identity server-side.
    onOpenTcpayAdmin: () -> Unit,
    onBack: () -> Unit
) {
    var check by remember { mutableStateOf<AdminCheck?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var overview by remember { mutableStateOf<AdminOverview?>(null) }
    var overviewFailed by remember { mutableStateOf(false) }

    LaunchedEffect(attempt) {
        // Audit U11: same Throwable-level entry guard as the other
        // pages — a check that dies with an Error lands in the
        // Failed state (which has a retry), never in a crash.
        try {
            val result = app.admin.adminCheck()
            check = result
            if (result == AdminCheck.Admin) {
                overviewFailed = false
                when (val outcome = app.admin.overview()) {
                    is RepoOutcome.Ok -> overview = outcome.value
                    else -> overviewFailed = true
                }
            }
        } catch (e: Throwable) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            check = AdminCheck.Failed(
                com.tuxunchat.android.data.AdminFailureKind.UNKNOWN
            )
        }
    }

    DetailScaffold(title = stringResource(R.string.admin_tools_title), onBack = onBack) { padding ->
        when (val state = check) {
            null -> Box(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator()
            }
            is AdminCheck.Failed -> ScrollPage(padding) {
                Card {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            stringResource(R.string.admin_check_failed_title),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            stringResource(
                                when (state.kind) {
                                    AdminFailureKind.NETWORK ->
                                        R.string.admin_check_failed_network
                                    AdminFailureKind.NEEDS_UPGRADE ->
                                        R.string.admin_check_failed_upgrade
                                    else -> R.string.admin_check_failed_unknown
                                }
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(onClick = {
                            check = null
                            attempt++
                        }) {
                            Text(stringResource(R.string.common_retry))
                        }
                    }
                }
            }
            AdminCheck.NotAdmin -> Box(modifier = Modifier.padding(padding)) {
                EmptyState(
                    icon = Icons.Filled.Lock,
                    title = stringResource(R.string.admin_not_admin_title),
                    subtitle = stringResource(R.string.admin_not_admin_sub)
                )
            }
            AdminCheck.Admin -> AdminMenuContent(
                app = app,
                padding = padding,
                overview = overview,
                overviewFailed = overviewFailed,
                onOpenInviteCodes = onOpenInviteCodes,
                onOpenUsers = onOpenUsers,
                onOpenAnnouncement = onOpenAnnouncement,
                onOpenRegistration = onOpenRegistration,
                onOpenFeatures = onOpenFeatures,
                onOpenMaintenance = onOpenMaintenance,
                onOpenMinVersion = onOpenMinVersion,
                onOpenTcpayAdmin = onOpenTcpayAdmin
            )
        }
    }
}

/**
 * The menu itself — overview card plus the section rows. Only
 * ever composed after the admin check confirmed Admin (§30.2);
 * StructureGuardTest pins that call order in AdminScreens.kt.
 */
@Composable
private fun AdminMenuContent(
    app: TuxunChatApp,
    padding: androidx.compose.foundation.layout.PaddingValues,
    overview: AdminOverview?,
    overviewFailed: Boolean,
    onOpenInviteCodes: () -> Unit,
    onOpenUsers: () -> Unit,
    onOpenAnnouncement: () -> Unit,
    onOpenRegistration: () -> Unit,
    onOpenFeatures: () -> Unit,
    onOpenMaintenance: () -> Unit,
    onOpenMinVersion: () -> Unit,
    onOpenTcpayAdmin: () -> Unit
) {
    ScrollPage(padding) {
        Card {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Filled.Storage,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(end = 12.dp)
                    )
                    Text(
                        stringResource(R.string.admin_overview_title),
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                when {
                    overview != null -> {
                        Text(
                            stringResource(
                                R.string.admin_overview_users,
                                overview.usersTotal, overview.usersActivated
                            ),
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Text(
                            stringResource(
                                R.string.admin_overview_codes,
                                overview.codesUnused, overview.codesUsed
                            ),
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Text(
                            stringResource(
                                R.string.admin_storage_db,
                                adminFormatBytes(overview.dbBytes)
                            ),
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Text(
                            stringResource(
                                R.string.admin_storage_files,
                                adminFormatBytes(overview.storageBytes)
                            ),
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Text(
                            stringResource(R.string.admin_storage_estimate_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    overviewFailed -> Text(
                        stringResource(R.string.admin_overview_failed),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    else -> Text(
                        stringResource(R.string.admin_storage_loading),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        Card {
            Column {
                AdminMenuRow(
                    icon = Icons.Filled.Key,
                    title = stringResource(R.string.admin_invite_codes),
                    subtitle = stringResource(R.string.admin_invite_codes_sub)
                ) {
                    app.haptics.perform(HapticLevel.L1)
                    onOpenInviteCodes()
                }
                GroupDivider(56.dp)
                AdminMenuRow(
                    icon = Icons.Filled.People,
                    title = stringResource(R.string.admin_users_title),
                    subtitle = stringResource(R.string.admin_users_sub)
                ) {
                    app.haptics.perform(HapticLevel.L1)
                    onOpenUsers()
                }
                GroupDivider(56.dp)
                AdminMenuRow(
                    icon = Icons.Filled.Campaign,
                    title = stringResource(R.string.admin_announcement_title),
                    subtitle = stringResource(R.string.admin_announcement_sub)
                ) {
                    app.haptics.perform(HapticLevel.L1)
                    onOpenAnnouncement()
                }
                GroupDivider(56.dp)
                AdminMenuRow(
                    icon = Icons.Filled.HowToReg,
                    title = stringResource(R.string.admin_registration_title),
                    subtitle = stringResource(R.string.admin_registration_sub)
                ) {
                    app.haptics.perform(HapticLevel.L1)
                    onOpenRegistration()
                }
                GroupDivider(56.dp)
                AdminMenuRow(
                    icon = Icons.Filled.ToggleOn,
                    title = stringResource(R.string.admin_features_title),
                    subtitle = stringResource(R.string.admin_features_sub)
                ) {
                    app.haptics.perform(HapticLevel.L1)
                    onOpenFeatures()
                }
                GroupDivider(56.dp)
                AdminMenuRow(
                    icon = Icons.Filled.Construction,
                    title = stringResource(R.string.admin_maintenance_title),
                    subtitle = stringResource(R.string.admin_maintenance_sub)
                ) {
                    app.haptics.perform(HapticLevel.L1)
                    onOpenMaintenance()
                }
                GroupDivider(56.dp)
                AdminMenuRow(
                    icon = Icons.Filled.SystemUpdateAlt,
                    title = stringResource(R.string.admin_min_version_title),
                    subtitle = stringResource(R.string.admin_min_version_sub)
                ) {
                    app.haptics.perform(HapticLevel.L1)
                    onOpenMinVersion()
                }
                GroupDivider(56.dp)
                AdminMenuRow(
                    icon = Icons.Filled.AccountBalanceWallet,
                    title = stringResource(R.string.tcpay_admin_menu_title),
                    subtitle = stringResource(R.string.tcpay_admin_menu_sub)
                ) {
                    app.haptics.perform(HapticLevel.L1)
                    onOpenTcpayAdmin()
                }
            }
        }
    }
}

@Composable
private fun AdminMenuRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle) },
        leadingContent = { Icon(icon, contentDescription = null) },
        colors = CardRowColors(),
        trailingContent = {
            Icon(Icons.Filled.ChevronRight, contentDescription = null)
        },
        modifier = Modifier.clickableRow(onClick)
    )
}

@Composable
fun InviteCodesScreen(app: TuxunChatApp, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val notConfigured = stringResource(R.string.admin_not_configured)
    val loadFailedText = stringResource(R.string.common_load_failed)
    val copiedText = stringResource(R.string.admin_copied)
    val revokeDoneText = stringResource(R.string.admin_revoke_done)
    val operationFailedText = stringResource(R.string.admin_operation_failed)

    var count by remember { mutableIntStateOf(5) }
    var note by remember { mutableStateOf("") }
    var generating by remember { mutableStateOf(false) }
    var generated by remember { mutableStateOf<List<String>>(emptyList()) }
    var generateError by remember { mutableStateOf<String?>(null) }
    var copiedCode by remember { mutableStateOf<String?>(null) }

    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var codes by remember { mutableStateOf<List<InviteCodeRow>>(emptyList()) }
    var revokeTarget by remember { mutableStateOf<InviteCodeRow?>(null) }
    var revoking by remember { mutableStateOf(false) }

    fun toast(text: String) {
        android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_SHORT).show()
    }

    suspend fun loadCodes() {
        loading = true
        loadError = null
        when (val outcome = app.admin.listInviteCodes()) {
            is RepoOutcome.Ok -> codes = outcome.value
            is RepoOutcome.Failed -> loadError = outcome.message
            RepoOutcome.NotConfigured -> loadError = notConfigured
        }
        loading = false
    }

    // Audit U11: an Error (not just an Exception) escaping an entry
    // load used to crash the whole page; land in the failed state
    // with a retry instead (the moments page set this precedent).
    LaunchedEffect(Unit) {
        try {
            loadCodes()
        } catch (e: Throwable) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            loadError = loadFailedText
            loading = false
        }
    }

    DetailScaffold(title = stringResource(R.string.admin_invite_title), onBack = onBack) { padding ->
        ScrollPage(padding) {
            Card {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        stringResource(R.string.admin_generate_title),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            stringResource(R.string.admin_count_label),
                            style = MaterialTheme.typography.bodyLarge
                        )
                        IconButton(
                            onClick = { if (count > 1) count-- },
                            enabled = !generating && count > 1
                        ) {
                            Icon(
                                Icons.Filled.Remove,
                                contentDescription = stringResource(R.string.admin_count_decrease)
                            )
                        }
                        Text(
                            count.toString(),
                            style = MaterialTheme.typography.titleLarge
                        )
                        IconButton(
                            onClick = { if (count < 50) count++ },
                            enabled = !generating && count < 50
                        ) {
                            Icon(
                                Icons.Filled.Add,
                                contentDescription = stringResource(R.string.admin_count_increase)
                            )
                        }
                    }
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it },
                        label = { Text(stringResource(R.string.admin_note_label)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (generateError != null) {
                        Text(
                            generateError!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    Button(
                        onClick = {
                            generating = true
                            generateError = null
                            scope.launch {
                                when (val outcome = app.admin.createInviteCodes(count, note)) {
                                    is RepoOutcome.Ok -> {
                                        generated = outcome.value
                                        copiedCode = null
                                        app.haptics.perform(HapticLevel.L2)
                                        loadCodes()
                                    }
                                    is RepoOutcome.Failed -> {
                                        generateError = outcome.message
                                        app.haptics.perform(HapticLevel.L4)
                                    }
                                    RepoOutcome.NotConfigured -> {
                                        generateError = notConfigured
                                        app.haptics.perform(HapticLevel.L4)
                                    }
                                }
                                generating = false
                            }
                        },
                        enabled = !generating,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (generating) {
                                stringResource(R.string.admin_generating)
                            } else {
                                stringResource(R.string.admin_generate)
                            }
                        )
                    }
                    if (generated.isNotEmpty()) {
                        Text(
                            stringResource(R.string.admin_generated_title),
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            stringResource(R.string.admin_generated_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        generated.forEach { code ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    code,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = {
                                    clipboard.setText(AnnotatedString(code))
                                    copiedCode = code
                                    app.haptics.perform(HapticLevel.L2)
                                    toast(copiedText)
                                }) {
                                    Icon(
                                        Icons.Filled.ContentCopy,
                                        contentDescription = null,
                                        modifier = Modifier.padding(end = 6.dp)
                                    )
                                    Text(
                                        if (copiedCode == code) {
                                            stringResource(R.string.admin_copied)
                                        } else {
                                            stringResource(R.string.admin_copy)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Text(
                stringResource(R.string.admin_all_title),
                style = MaterialTheme.typography.titleMedium
            )
            when {
                loading -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator()
                    Text(stringResource(R.string.common_loading))
                }
                loadError != null -> Card {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            loadError!!,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                        Button(onClick = { scope.launch { loadCodes() } }) {
                            Text(stringResource(R.string.common_retry))
                        }
                    }
                }
                codes.isEmpty() -> Card {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            stringResource(R.string.admin_empty_title),
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            stringResource(R.string.admin_empty_sub),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                else -> Card {
                    Column {
                        codes.forEachIndexed { index, row ->
                            InviteCodeRowItem(
                                row = row,
                                onRevoke = { revokeTarget = row }
                            )
                            if (index < codes.lastIndex) {
                                GroupDivider(16.dp)
                            }
                        }
                    }
                }
            }
        }
    }

    if (revokeTarget != null) {
        val target = revokeTarget!!
        AlertDialog(
            onDismissRequest = { if (!revoking) revokeTarget = null },
            title = { Text(stringResource(R.string.admin_revoke_title)) },
            text = { Text(stringResource(R.string.admin_revoke_body, target.code)) },
            confirmButton = {
                TextButton(
                    enabled = !revoking,
                    onClick = {
                        revoking = true
                        scope.launch {
                            when (val outcome = app.admin.revokeInviteCode(target.code)) {
                                is RepoOutcome.Ok -> {
                                    if (outcome.value) {
                                        codes = codes.filterNot { it.code == target.code }
                                        generated = generated.filterNot { it == target.code }
                                        app.haptics.perform(HapticLevel.L2)
                                        toast(revokeDoneText)
                                    } else {
                                        app.haptics.perform(HapticLevel.L4)
                                        toast(operationFailedText)
                                        loadCodes()
                                    }
                                }
                                is RepoOutcome.Failed -> {
                                    app.haptics.perform(HapticLevel.L4)
                                    toast(outcome.message)
                                }
                                RepoOutcome.NotConfigured -> {
                                    app.haptics.perform(HapticLevel.L4)
                                    toast(notConfigured)
                                }
                            }
                            revoking = false
                            revokeTarget = null
                        }
                    }
                ) {
                    Text(
                        stringResource(R.string.admin_revoke),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !revoking,
                    onClick = { revokeTarget = null }
                ) { Text(stringResource(R.string.common_cancel)) }
            }
        )
    }
}

@Composable
private fun InviteCodeRowItem(row: InviteCodeRow, onRevoke: () -> Unit) {
    Column(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                row.code,
                style = MaterialTheme.typography.titleMedium,
                fontFamily = FontFamily.Monospace,
                // §74.6: long-press copies the code (the
                // generated-list rows above already carry copy
                // buttons; the inventory rows now match).
                modifier = Modifier
                    .weight(1f)
                    .longPressCopy(row.code)
            )
            Text(
                if (row.used) {
                    stringResource(R.string.admin_status_used)
                } else {
                    stringResource(R.string.admin_status_unused)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (row.used) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.primary
                }
            )
        }
        if (row.note.isNotBlank()) {
            Text(
                row.note,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (shortTime(row.createdAt).isNotEmpty()) {
            Text(
                stringResource(R.string.admin_created_at, shortTime(row.createdAt)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (row.used) {
            Text(
                stringResource(
                    R.string.admin_used_by,
                    row.usedByName?.takeIf { it.isNotBlank() } ?: row.usedBy.orEmpty()
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (shortTime(row.usedAt).isNotEmpty()) {
                Text(
                    stringResource(R.string.admin_used_at, shortTime(row.usedAt)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onRevoke) {
                    Text(
                        stringResource(R.string.admin_revoke),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

@Composable
fun ChangePasswordScreen(
    app: TuxunChatApp,
    profile: Profile,
    onDone: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val notConfigured = stringResource(R.string.admin_not_configured)
    val mismatchText = stringResource(R.string.account_password_mismatch)
    val doneText = stringResource(R.string.account_change_done)

    var current by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var submitting by remember { mutableStateOf(false) }

    DetailScaffold(
        title = stringResource(R.string.account_change_password),
        onBack = onBack
    ) { padding ->
        ScrollPage(padding) {
            Card {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedTextField(
                        value = current,
                        onValueChange = {
                            current = it
                            error = null
                        },
                        label = { Text(stringResource(R.string.account_current_password)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = newPassword,
                        onValueChange = {
                            newPassword = it
                            error = null
                        },
                        label = { Text(stringResource(R.string.account_new_password)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = confirm,
                        onValueChange = {
                            confirm = it
                            error = null
                        },
                        label = { Text(stringResource(R.string.account_confirm_password)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        stringResource(R.string.account_change_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (error != null) {
                        Text(
                            error!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    Button(
                        onClick = {
                            val passwordProblem = Validation.passwordError(newPassword)
                            when {
                                passwordProblem != null -> {
                                    error = passwordProblem
                                    app.haptics.perform(HapticLevel.L4)
                                }
                                newPassword != confirm -> {
                                    error = mismatchText
                                    app.haptics.perform(HapticLevel.L4)
                                }
                                else -> {
                                    submitting = true
                                    error = null
                                    scope.launch {
                                        when (val outcome = app.admin.changePassword(
                                            profile.username, current, newPassword
                                        )) {
                                            is RepoOutcome.Ok -> {
                                                app.haptics.perform(HapticLevel.L2)
                                                android.widget.Toast.makeText(
                                                    context,
                                                    doneText,
                                                    android.widget.Toast.LENGTH_SHORT
                                                ).show()
                                                submitting = false
                                                onDone()
                                            }
                                            is RepoOutcome.Failed -> {
                                                error = outcome.message
                                                app.haptics.perform(HapticLevel.L4)
                                                submitting = false
                                            }
                                            RepoOutcome.NotConfigured -> {
                                                error = notConfigured
                                                app.haptics.perform(HapticLevel.L4)
                                                submitting = false
                                            }
                                        }
                                    }
                                }
                            }
                        },
                        enabled = !submitting && current.isNotEmpty() &&
                            newPassword.isNotEmpty() && confirm.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (submitting) {
                                stringResource(R.string.account_changing)
                            } else {
                                stringResource(R.string.account_change_submit)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun DeleteAccountScreen(
    app: TuxunChatApp,
    profile: Profile,
    onDeleted: () -> Unit,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val notConfigured = stringResource(R.string.admin_not_configured)

    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var submitting by remember { mutableStateOf(false) }
    var confirmOpen by remember { mutableStateOf(false) }

    DetailScaffold(
        title = stringResource(R.string.account_delete_title),
        onBack = onBack
    ) { padding ->
        ScrollPage(padding) {
            Card {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        stringResource(R.string.account_delete_points_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                    Text(
                        stringResource(R.string.account_delete_point_account),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        stringResource(R.string.account_delete_point_friends),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        stringResource(R.string.account_delete_point_peer),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        stringResource(R.string.account_delete_point_local),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        stringResource(R.string.account_delete_point_irreversible),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
            Card {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedTextField(
                        value = password,
                        onValueChange = {
                            password = it
                            error = null
                        },
                        label = { Text(stringResource(R.string.account_delete_password_label)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (error != null) {
                        Text(
                            error!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    Button(
                        onClick = { confirmOpen = true },
                        enabled = !submitting && password.isNotEmpty(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (submitting) {
                                stringResource(R.string.account_deleting)
                            } else {
                                stringResource(R.string.account_delete_button)
                            }
                        )
                    }
                }
            }
        }
    }

    if (confirmOpen) {
        AlertDialog(
            onDismissRequest = { if (!submitting) confirmOpen = false },
            title = { Text(stringResource(R.string.account_delete_confirm_title)) },
            text = { Text(stringResource(R.string.account_delete_confirm_body)) },
            confirmButton = {
                TextButton(
                    enabled = !submitting,
                    onClick = {
                        submitting = true
                        error = null
                        scope.launch {
                            when (val outcome =
                                app.admin.deleteAccount(profile.username, password)) {
                                is RepoOutcome.Ok -> {
                                    app.haptics.perform(HapticLevel.L3)
                                    confirmOpen = false
                                    submitting = false
                                    onDeleted()
                                }
                                is RepoOutcome.Failed -> {
                                    error = outcome.message
                                    app.haptics.perform(HapticLevel.L4)
                                    confirmOpen = false
                                    submitting = false
                                }
                                RepoOutcome.NotConfigured -> {
                                    error = notConfigured
                                    app.haptics.perform(HapticLevel.L4)
                                    confirmOpen = false
                                    submitting = false
                                }
                            }
                        }
                    }
                ) {
                    Text(
                        stringResource(R.string.account_delete_confirm_button),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !submitting,
                    onClick = { confirmOpen = false }
                ) { Text(stringResource(R.string.common_cancel)) }
            }
        )
    }
}
