package com.tuxunchat.android.ui.me

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.BuildConfig
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.AdminUserRow
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.data.SearchLogic
import com.tuxunchat.android.data.SiteConfig
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.CardRowColors
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.GroupDivider
import com.tuxunchat.android.ui.common.ScrollPage
import com.tuxunchat.android.util.HapticLevel
import com.tuxunchat.android.util.UpdateCheckLogic
import kotlinx.coroutines.launch

/** Load state shared by the site-config sub-pages (§30.5). */
private sealed interface ConfigUi {
    data object Loading : ConfigUi
    data class Failed(val message: String) : ConfigUi
    data class Loaded(val config: SiteConfig) : ConfigUi
}

@Composable
private fun ConfigFailedCard(message: String, onRetry: () -> Unit) {
    Card {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error
            )
            Button(onClick = onRetry) {
                Text(stringResource(R.string.common_retry))
            }
        }
    }
}

@Composable
private fun AdminSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle) },
        colors = CardRowColors(),
        trailingContent = {
            Switch(
                checked = checked,
                enabled = enabled,
                onCheckedChange = onCheckedChange
            )
        }
    )
}

/** Loads the site config into a [ConfigUi] state; returns a reload trigger. */
@Composable
private fun rememberConfigUi(app: TuxunChatApp): Pair<ConfigUi, () -> Unit> {
    var ui by remember { mutableStateOf<ConfigUi>(ConfigUi.Loading) }
    var attempt by remember { mutableStateOf(0) }
    val notConfigured = stringResource(R.string.admin_not_configured)
    LaunchedEffect(attempt) {
        ui = ConfigUi.Loading
        ui = when (val outcome = app.siteConfig.loadOutcome()) {
            is RepoOutcome.Ok -> ConfigUi.Loaded(outcome.value)
            is RepoOutcome.Failed -> ConfigUi.Failed(outcome.message)
            RepoOutcome.NotConfigured -> ConfigUi.Failed(notConfigured)
        }
    }
    return ui to { attempt++ }
}

// ---------------------------------------------------------------- users

/**
 * User management (§30.5): the whole user list with deactivate /
 * restore. Deactivation is an app-level gate (design card §30.4
 * says so in plain words on this very page) — the server login
 * itself is not banned.
 */
@Composable
fun AdminUsersScreen(
    app: TuxunChatApp,
    myProfile: Profile,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val notConfigured = stringResource(R.string.admin_not_configured)
    val doneDeactivated = stringResource(R.string.admin_users_done_deactivated)
    val doneRestored = stringResource(R.string.admin_users_done_restored)

    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var users by remember { mutableStateOf<List<AdminUserRow>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    var target by remember { mutableStateOf<AdminUserRow?>(null) }
    var acting by remember { mutableStateOf(false) }

    fun toast(text: String) {
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }

    suspend fun load() {
        loading = true
        loadError = null
        when (val outcome = app.admin.listUsers()) {
            is RepoOutcome.Ok -> users = outcome.value
            is RepoOutcome.Failed -> loadError = outcome.message
            RepoOutcome.NotConfigured -> loadError = notConfigured
        }
        loading = false
    }

    LaunchedEffect(Unit) { load() }

    val shown = users.filter { row ->
        // §56 F4: the shared search rule (trim, case, full/half width),
        // not a hand-rolled lowercase contains.
        val q = query.trim()
        q.isEmpty() || SearchLogic.matches(row.username, q) ||
            SearchLogic.matches(row.displayName, q) ||
            SearchLogic.matches(row.shownTChatId, q)
    }

    DetailScaffold(title = stringResource(R.string.admin_users_title), onBack = onBack) { padding ->
        ScrollPage(padding) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text(stringResource(R.string.admin_users_search)) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            when {
                loading -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator()
                    Text(stringResource(R.string.common_loading))
                }
                loadError != null -> ConfigFailedCard(loadError!!) {
                    scope.launch { load() }
                }
                users.isEmpty() -> Card {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            stringResource(R.string.admin_users_empty),
                            style = MaterialTheme.typography.titleSmall
                        )
                    }
                }
                shown.isEmpty() -> Card {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            stringResource(R.string.admin_users_no_match),
                            style = MaterialTheme.typography.titleSmall
                        )
                    }
                }
                else -> Card {
                    Column {
                        shown.forEachIndexed { index, row ->
                            AdminUserRowItem(
                                app = app,
                                row = row,
                                isSelf = row.id == myProfile.id,
                                onToggle = { target = row }
                            )
                            if (index < shown.lastIndex) {
                                GroupDivider(16.dp)
                            }
                        }
                    }
                }
            }
            Text(
                stringResource(R.string.admin_users_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    val pending = target
    if (pending != null) {
        val deactivating = !pending.deactivated
        AlertDialog(
            onDismissRequest = { if (!acting) target = null },
            title = {
                Text(
                    stringResource(
                        if (deactivating) {
                            R.string.admin_users_deactivate_title
                        } else {
                            R.string.admin_users_restore_title
                        }
                    )
                )
            },
            text = {
                Text(
                    stringResource(
                        if (deactivating) {
                            R.string.admin_users_deactivate_body
                        } else {
                            R.string.admin_users_restore_body
                        },
                        pending.shownName
                    )
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !acting,
                    onClick = {
                        acting = true
                        scope.launch {
                            when (val outcome = app.admin.setUserDeactivated(
                                pending.id, deactivating
                            )) {
                                is RepoOutcome.Ok -> {
                                    users = users.map {
                                        if (it.id == pending.id) {
                                            it.copy(deactivated = outcome.value)
                                        } else {
                                            it
                                        }
                                    }
                                    app.haptics.perform(HapticLevel.L2)
                                    toast(
                                        if (outcome.value) {
                                            doneDeactivated
                                        } else {
                                            doneRestored
                                        }
                                    )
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
                            acting = false
                            target = null
                        }
                    }
                ) {
                    Text(
                        stringResource(
                            if (deactivating) {
                                R.string.admin_users_deactivate
                            } else {
                                R.string.admin_users_restore
                            }
                        ),
                        color = if (deactivating) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        }
                    )
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !acting,
                    onClick = { target = null }
                ) { Text(stringResource(R.string.common_cancel)) }
            }
        )
    }
}

@Composable
private fun AdminUserRowItem(
    app: TuxunChatApp,
    row: AdminUserRow,
    isSelf: Boolean,
    onToggle: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AvatarBlock(
            displayName = row.shownName,
            username = row.username,
            size = 44
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    row.shownName,
                    style = MaterialTheme.typography.titleMedium
                )
                if (!row.activated) {
                    Text(
                        stringResource(R.string.admin_users_badge_inactive),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
                if (row.deactivated) {
                    Text(
                        stringResource(R.string.admin_users_badge_deactivated),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
            }
            // §59.22: the admin list identifies people by nickname
            // (headline) + TChatID — the internal login key is not
            // a user-facing identifier anymore.
            Text(
                "TChatID: " + row.shownTChatId,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            val created = row.createdAt?.take(10).orEmpty()
            if (created.isNotEmpty()) {
                Text(
                    stringResource(R.string.admin_users_registered, created),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (!isSelf) {
            TextButton(onClick = onToggle) {
                Text(
                    stringResource(
                        if (row.deactivated) {
                            R.string.admin_users_restore
                        } else {
                            R.string.admin_users_deactivate
                        }
                    ),
                    color = if (row.deactivated) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.error
                    }
                )
            }
        }
    }
}

// ---------------------------------------------------------------- announcement

/** The announcement editor (§30.5): one text field, save or clear. */
@Composable
fun AdminAnnouncementScreen(app: TuxunChatApp, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val notConfigured = stringResource(R.string.admin_not_configured)
    val savedText = stringResource(R.string.admin_announcement_saved)
    val tooLongText = stringResource(R.string.admin_announcement_too_long)
    val (ui, reload) = rememberConfigUi(app)

    var text by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val loaded = (ui as? ConfigUi.Loaded)?.config
    LaunchedEffect(loaded) {
        if (loaded != null && text == null) {
            text = loaded.announcement
        }
    }

    DetailScaffold(
        title = stringResource(R.string.admin_announcement_title),
        onBack = onBack
    ) { padding ->
        when (ui) {
            ConfigUi.Loading -> Box(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize(),
                contentAlignment = Alignment.Center
            ) { CircularProgressIndicator() }
            is ConfigUi.Failed -> ScrollPage(padding) {
                ConfigFailedCard(ui.message, reload)
            }
            is ConfigUi.Loaded -> ScrollPage(padding) {
                Card {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedTextField(
                            value = text.orEmpty(),
                            onValueChange = {
                                text = it
                                error = null
                            },
                            label = { Text(stringResource(R.string.admin_announcement_label)) },
                            minLines = 4,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                stringResource(R.string.admin_announcement_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                "${text.orEmpty().length} / 500",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (error != null) {
                            Text(
                                error!!,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        Button(
                            onClick = {
                                val value = text.orEmpty().trim()
                                if (value.length > 500) {
                                    error = tooLongText
                                    app.haptics.perform(HapticLevel.L4)
                                    return@Button
                                }
                                saving = true
                                error = null
                                scope.launch {
                                    when (val outcome = app.admin.setAnnouncement(value)) {
                                        is RepoOutcome.Ok -> {
                                            app.siteConfig.refresh()
                                            app.haptics.perform(HapticLevel.L2)
                                            Toast.makeText(
                                                context, savedText, Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                        is RepoOutcome.Failed -> {
                                            error = outcome.message
                                            app.haptics.perform(HapticLevel.L4)
                                        }
                                        RepoOutcome.NotConfigured -> {
                                            error = notConfigured
                                            app.haptics.perform(HapticLevel.L4)
                                        }
                                    }
                                    saving = false
                                }
                            },
                            enabled = !saving,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                if (saving) {
                                    stringResource(R.string.admin_saving)
                                } else {
                                    stringResource(R.string.admin_announcement_save)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- registration

/** Registration controls (§30.5): two switches, saved instantly with rollback. */
@Composable
fun AdminRegistrationScreen(app: TuxunChatApp, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val notConfigured = stringResource(R.string.admin_not_configured)
    val (ui, reload) = rememberConfigUi(app)
    var config by remember { mutableStateOf<SiteConfig?>(null) }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(ui) {
        if (ui is ConfigUi.Loaded && config == null) config = ui.config
    }

    fun apply(next: SiteConfig) {
        val previous = config ?: return
        if (saving) return
        config = next
        saving = true
        scope.launch {
            when (val outcome = app.admin.setRegistration(
                next.registrationOpen, next.inviteRequired
            )) {
                is RepoOutcome.Ok -> {
                    app.siteConfig.refresh()
                    app.haptics.perform(HapticLevel.L2)
                }
                is RepoOutcome.Failed -> {
                    config = previous
                    app.haptics.perform(HapticLevel.L4)
                    Toast.makeText(context, outcome.message, Toast.LENGTH_SHORT).show()
                }
                RepoOutcome.NotConfigured -> {
                    config = previous
                    app.haptics.perform(HapticLevel.L4)
                    Toast.makeText(context, notConfigured, Toast.LENGTH_SHORT).show()
                }
            }
            saving = false
        }
    }

    DetailScaffold(
        title = stringResource(R.string.admin_registration_title),
        onBack = onBack
    ) { padding ->
        val current = config
        when {
            ui is ConfigUi.Failed && current == null -> ScrollPage(padding) {
                ConfigFailedCard(ui.message, reload)
            }
            current == null -> Box(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize(),
                contentAlignment = Alignment.Center
            ) { CircularProgressIndicator() }
            else -> ScrollPage(padding) {
                Card {
                    Column {
                        AdminSwitchRow(
                            title = stringResource(R.string.admin_registration_open),
                            subtitle = stringResource(R.string.admin_registration_open_sub),
                            checked = current.registrationOpen,
                            enabled = !saving
                        ) { apply(current.copy(registrationOpen = it)) }
                        GroupDivider(16.dp)
                        AdminSwitchRow(
                            title = stringResource(R.string.admin_registration_invite),
                            subtitle = stringResource(R.string.admin_registration_invite_sub),
                            checked = current.inviteRequired,
                            enabled = !saving
                        ) { apply(current.copy(inviteRequired = it)) }
                    }
                }
                Text(
                    stringResource(R.string.admin_registration_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

// ---------------------------------------------------------------- features

/** Feature flags (§30.5): calls / moments / groups, instant save with rollback. */
@Composable
fun AdminFeaturesScreen(app: TuxunChatApp, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val notConfigured = stringResource(R.string.admin_not_configured)
    val (ui, reload) = rememberConfigUi(app)
    var config by remember { mutableStateOf<SiteConfig?>(null) }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(ui) {
        if (ui is ConfigUi.Loaded && config == null) config = ui.config
    }

    fun apply(next: SiteConfig) {
        val previous = config ?: return
        if (saving) return
        config = next
        saving = true
        scope.launch {
            when (val outcome = app.admin.setFeatureFlags(
                next.callsEnabled, next.momentsEnabled, next.groupsEnabled
            )) {
                is RepoOutcome.Ok -> {
                    app.siteConfig.refresh()
                    app.haptics.perform(HapticLevel.L2)
                }
                is RepoOutcome.Failed -> {
                    config = previous
                    app.haptics.perform(HapticLevel.L4)
                    Toast.makeText(context, outcome.message, Toast.LENGTH_SHORT).show()
                }
                RepoOutcome.NotConfigured -> {
                    config = previous
                    app.haptics.perform(HapticLevel.L4)
                    Toast.makeText(context, notConfigured, Toast.LENGTH_SHORT).show()
                }
            }
            saving = false
        }
    }

    DetailScaffold(
        title = stringResource(R.string.admin_features_title),
        onBack = onBack
    ) { padding ->
        val current = config
        when {
            ui is ConfigUi.Failed && current == null -> ScrollPage(padding) {
                ConfigFailedCard(ui.message, reload)
            }
            current == null -> Box(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize(),
                contentAlignment = Alignment.Center
            ) { CircularProgressIndicator() }
            else -> ScrollPage(padding) {
                Card {
                    Column {
                        AdminSwitchRow(
                            title = stringResource(R.string.admin_features_calls),
                            subtitle = stringResource(R.string.admin_features_calls_sub),
                            checked = current.callsEnabled,
                            enabled = !saving
                        ) { apply(current.copy(callsEnabled = it)) }
                        GroupDivider(16.dp)
                        AdminSwitchRow(
                            title = stringResource(R.string.admin_features_moments),
                            subtitle = stringResource(R.string.admin_features_moments_sub),
                            checked = current.momentsEnabled,
                            enabled = !saving
                        ) { apply(current.copy(momentsEnabled = it)) }
                        GroupDivider(16.dp)
                        AdminSwitchRow(
                            title = stringResource(R.string.admin_features_groups),
                            subtitle = stringResource(R.string.admin_features_groups_sub),
                            checked = current.groupsEnabled,
                            enabled = !saving
                        ) { apply(current.copy(groupsEnabled = it)) }
                    }
                }
                Text(
                    stringResource(R.string.admin_features_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

// ---------------------------------------------------------------- maintenance

/** Maintenance mode (§30.5): the switch saves at once; the message has its own save. */
@Composable
fun AdminMaintenanceScreen(app: TuxunChatApp, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val notConfigured = stringResource(R.string.admin_not_configured)
    val savedText = stringResource(R.string.admin_saved)
    val tooLongText = stringResource(R.string.admin_maintenance_too_long)
    val (ui, reload) = rememberConfigUi(app)

    var config by remember { mutableStateOf<SiteConfig?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(ui) {
        if (ui is ConfigUi.Loaded && config == null) {
            config = ui.config
            message = ui.config.maintenanceMessage
        }
    }

    fun save(nextOn: Boolean, nextMessage: String, rollbackTo: SiteConfig?) {
        if (saving) return
        if (nextMessage.length > 300) {
            error = tooLongText
            app.haptics.perform(HapticLevel.L4)
            return
        }
        saving = true
        error = null
        scope.launch {
            when (val outcome = app.admin.setMaintenance(nextOn, nextMessage)) {
                is RepoOutcome.Ok -> {
                    config = config?.copy(
                        maintenance = nextOn, maintenanceMessage = nextMessage
                    )
                    app.siteConfig.refresh()
                    app.haptics.perform(HapticLevel.L2)
                    Toast.makeText(context, savedText, Toast.LENGTH_SHORT).show()
                }
                is RepoOutcome.Failed -> {
                    if (rollbackTo != null) config = rollbackTo
                    error = outcome.message
                    app.haptics.perform(HapticLevel.L4)
                }
                RepoOutcome.NotConfigured -> {
                    if (rollbackTo != null) config = rollbackTo
                    error = notConfigured
                    app.haptics.perform(HapticLevel.L4)
                }
            }
            saving = false
        }
    }

    DetailScaffold(
        title = stringResource(R.string.admin_maintenance_title),
        onBack = onBack
    ) { padding ->
        val current = config
        when {
            ui is ConfigUi.Failed && current == null -> ScrollPage(padding) {
                ConfigFailedCard(ui.message, reload)
            }
            current == null -> Box(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize(),
                contentAlignment = Alignment.Center
            ) { CircularProgressIndicator() }
            else -> ScrollPage(padding) {
                Card {
                    Column {
                        AdminSwitchRow(
                            title = stringResource(R.string.admin_maintenance_switch),
                            subtitle = stringResource(R.string.admin_maintenance_switch_sub),
                            checked = current.maintenance,
                            enabled = !saving
                        ) { on ->
                            config = current.copy(maintenance = on)
                            save(on, message.orEmpty(), rollbackTo = current)
                        }
                    }
                }
                Card {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedTextField(
                            value = message.orEmpty(),
                            onValueChange = {
                                message = it
                                error = null
                            },
                            label = {
                                Text(stringResource(R.string.admin_maintenance_message_label))
                            },
                            minLines = 3,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            stringResource(R.string.admin_maintenance_message_hint),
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
                                save(current.maintenance, message.orEmpty(), rollbackTo = null)
                            },
                            enabled = !saving,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                if (saving) {
                                    stringResource(R.string.admin_saving)
                                } else {
                                    stringResource(R.string.admin_save)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- min version

/** The force-update floor (§30.5): a version field, save or clear. */
@Composable
fun AdminMinVersionScreen(app: TuxunChatApp, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val notConfigured = stringResource(R.string.admin_not_configured)
    val savedText = stringResource(R.string.admin_min_version_saved)
    val invalidText = stringResource(R.string.admin_min_version_invalid)
    val (ui, reload) = rememberConfigUi(app)

    var text by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val loaded = (ui as? ConfigUi.Loaded)?.config
    LaunchedEffect(loaded) {
        if (loaded != null && text == null) {
            text = loaded.minVersion
        }
    }

    fun save(value: String) {
        val cleaned = value.trim().removePrefix("v").removePrefix("V")
        if (cleaned.isNotEmpty() && UpdateCheckLogic.parseVersion(cleaned) == null) {
            error = invalidText
            app.haptics.perform(HapticLevel.L4)
            return
        }
        saving = true
        error = null
        scope.launch {
            when (val outcome = app.admin.setMinVersion(cleaned)) {
                is RepoOutcome.Ok -> {
                    text = cleaned
                    app.siteConfig.refresh()
                    app.haptics.perform(HapticLevel.L2)
                    Toast.makeText(context, savedText, Toast.LENGTH_SHORT).show()
                }
                is RepoOutcome.Failed -> {
                    error = outcome.message
                    app.haptics.perform(HapticLevel.L4)
                }
                RepoOutcome.NotConfigured -> {
                    error = notConfigured
                    app.haptics.perform(HapticLevel.L4)
                }
            }
            saving = false
        }
    }

    DetailScaffold(
        title = stringResource(R.string.admin_min_version_title),
        onBack = onBack
    ) { padding ->
        when (ui) {
            ConfigUi.Loading -> Box(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize(),
                contentAlignment = Alignment.Center
            ) { CircularProgressIndicator() }
            is ConfigUi.Failed -> ScrollPage(padding) {
                ConfigFailedCard(ui.message, reload)
            }
            is ConfigUi.Loaded -> ScrollPage(padding) {
                Card {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            stringResource(
                                R.string.admin_min_version_current,
                                BuildConfig.VERSION_NAME
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedTextField(
                            value = text.orEmpty(),
                            onValueChange = {
                                text = it
                                error = null
                            },
                            label = { Text(stringResource(R.string.admin_min_version_label)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            stringResource(R.string.admin_min_version_hint),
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
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Button(
                                onClick = { save(text.orEmpty()) },
                                enabled = !saving,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    if (saving) {
                                        stringResource(R.string.admin_saving)
                                    } else {
                                        stringResource(R.string.admin_save)
                                    }
                                )
                            }
                            TextButton(
                                onClick = { save("") },
                                enabled = !saving && text.orEmpty().isNotBlank()
                            ) {
                                Text(stringResource(R.string.admin_min_version_clear))
                            }
                        }
                    }
                }
            }
        }
    }
}
