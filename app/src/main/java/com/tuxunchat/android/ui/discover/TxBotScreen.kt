package com.tuxunchat.android.ui.discover

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.crypto.PublicKeyFingerprint
import com.tuxunchat.android.data.TxBotRepository
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.util.HapticLevel
import com.tuxunchat.android.util.TxBotQrContent
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Honest copy for every TXBot failure class (§170.3). */
@Composable
private fun txBotFailureText(failure: TxBotRepository.Failure): String =
    stringResource(
        when (failure) {
            TxBotRepository.Failure.RPC_MISSING ->
                R.string.txbot_status_server_step_sub
            TxBotRepository.Failure.EXPIRED -> R.string.txbot_err_expired
            TxBotRepository.Failure.USED -> R.string.txbot_err_used
            TxBotRepository.Failure.INVALID -> R.string.txbot_err_invalid
            TxBotRepository.Failure.ALREADY_BOUND ->
                R.string.txbot_err_already_bound
            TxBotRepository.Failure.BOUND_OTHER ->
                R.string.txbot_err_bound_other
            TxBotRepository.Failure.RATE_LIMITED ->
                R.string.txbot_err_rate_limited
            TxBotRepository.Failure.NOT_OWNER -> R.string.txbot_err_not_owner
            TxBotRepository.Failure.NETWORK -> R.string.txbot_err_network
            TxBotRepository.Failure.SESSION_EXPIRED ->
                R.string.txbot_err_session
            TxBotRepository.Failure.UNKNOWN -> R.string.txbot_err_unknown
        }
    )

@Composable
private fun TxBotSectionCard(
    titleRes: Int,
    lines: List<Int>,
    footnoteRes: Int? = null
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                stringResource(titleRes),
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(Modifier.height(8.dp))
            for (line in lines) {
                Text(
                    stringResource(line),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(vertical = 3.dp)
                )
            }
            if (footnoteRes != null) {
                Spacer(Modifier.height(6.dp))
                Text(
                    stringResource(footnoteRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/**
 * TXBot introduction + status page (design card §170.2).
 * Full-screen, one scrolling container to the bottom, official
 * M3E components only. Status comes from txbot_status; while
 * schema-v31 has not run the status card says the server still
 * needs one step instead of pretending a binding can happen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TxBotScreen(
    app: TuxunChatApp,
    onBack: () -> Unit,
    onOpenScan: () -> Unit,
    onOpenChat: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember {
        mutableStateOf<TxBotRepository.Outcome<TxBotRepository.BotStatus>?>(null)
    }
    var reloadTick by remember { mutableIntStateOf(0) }
    var acting by remember { mutableStateOf(false) }
    var confirmUnbind by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val donePause = stringResource(R.string.txbot_action_done_pause)
    val doneResume = stringResource(R.string.txbot_action_done_resume)
    val doneUnbind = stringResource(R.string.txbot_action_done_unbind)
    val doneDelete = stringResource(R.string.txbot_action_done_delete)
    val actionFailed = stringResource(R.string.txbot_action_failed)

    LaunchedEffect(reloadTick) {
        status = app.txbot.status()
    }

    // Local function declared before the lambdas that use it.
    fun runAction(
        doneText: String,
        action: suspend () -> TxBotRepository.Outcome<Unit>
    ) {
        if (acting) return
        acting = true
        scope.launch {
            val result = action()
            acting = false
            if (result is TxBotRepository.Outcome.Ok) {
                app.haptics.perform(HapticLevel.L3)
                Toast.makeText(context, doneText, Toast.LENGTH_SHORT).show()
                reloadTick++
            } else {
                app.haptics.perform(HapticLevel.L4)
                Toast.makeText(context, actionFailed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(stringResource(R.string.txbot_title)) },
            navigationIcon = {
                IconButton(onClick = {
                    app.haptics.perform(HapticLevel.L1)
                    onBack()
                }) {
                    Icon(
                        Icons.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.common_back)
                    )
                }
            }
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Hero (§170.2).
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        Icons.Filled.SmartToy,
                        contentDescription = null,
                        modifier = Modifier.size(56.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        stringResource(R.string.txbot_hero_title),
                        style = MaterialTheme.typography.headlineSmall
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.txbot_hero_body),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            TxBotSectionCard(
                titleRes = R.string.txbot_what_title,
                lines = listOf(
                    R.string.txbot_what_1,
                    // §172.5: group @ is open — the old
                    // "not open yet" line is retired.
                    R.string.txbot_what_group,
                    R.string.txbot_what_3,
                    R.string.txbot_what_4
                )
            )
            TxBotSectionCard(
                titleRes = R.string.txbot_how_title,
                lines = listOf(
                    R.string.txbot_how_1,
                    R.string.txbot_how_2,
                    R.string.txbot_how_3,
                    R.string.txbot_how_4,
                    R.string.txbot_how_5
                ),
                footnoteRes = R.string.txbot_how_zip_note
            )
            TxBotSectionCard(
                titleRes = R.string.txbot_privacy_title,
                lines = listOf(
                    R.string.txbot_privacy_1,
                    R.string.txbot_privacy_2,
                    R.string.txbot_privacy_3,
                    R.string.txbot_privacy_4,
                    R.string.txbot_privacy_5,
                    // §172.5: owner block switch + unbind
                    // removes the bot from groups and rotates.
                    R.string.txbot_privacy_group_owner
                )
            )

            // Status card + actions (§170.2). Every state is
            // honest: loading, unbound, bound online/offline/
            // paused, server-not-ready, failed.
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        stringResource(R.string.txbot_status_title),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(Modifier.height(10.dp))
                    when (val current = status) {
                        null -> Row(
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                stringResource(R.string.txbot_status_loading),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(start = 12.dp)
                            )
                        }
                        is TxBotRepository.Outcome.Ok -> {
                            val bot = current.value
                            if (!bot.bound) {
                                Text(
                                    stringResource(R.string.txbot_status_unbound),
                                    style = MaterialTheme.typography.bodyLarge
                                )
                                Text(
                                    stringResource(
                                        R.string.txbot_status_unbound_sub
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme
                                        .onSurfaceVariant,
                                    modifier = Modifier.padding(top = 4.dp)
                                )
                                Spacer(Modifier.height(14.dp))
                                Button(
                                    onClick = {
                                        app.haptics.perform(HapticLevel.L1)
                                        onOpenScan()
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 52.dp)
                                ) {
                                    Text(stringResource(R.string.txbot_scan_bind))
                                }
                            } else {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    AvatarBlock(
                                        displayName = bot.displayName
                                            .ifBlank { bot.username },
                                        username = bot.username,
                                        size = 48,
                                        avatarPath = bot.avatarPath
                                    )
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(start = 12.dp)
                                    ) {
                                        Row(
                                            verticalAlignment =
                                                Alignment.CenterVertically
                                        ) {
                                            Text(
                                                bot.displayName
                                                    .ifBlank { bot.username },
                                                style = MaterialTheme
                                                    .typography.bodyLarge
                                            )
                                            SuggestionChip(
                                                onClick = {},
                                                label = {
                                                    Text(
                                                        stringResource(
                                                            R.string.txbot_bot_badge
                                                        )
                                                    )
                                                },
                                                modifier = Modifier
                                                    .padding(start = 8.dp)
                                            )
                                        }
                                        val handle = bot.tchatId
                                            ?.takeIf { it.isNotBlank() }
                                            ?: bot.username
                                        Text(
                                            handle,
                                            style = MaterialTheme
                                                .typography.bodyMedium,
                                            color = MaterialTheme.colorScheme
                                                .onSurfaceVariant
                                        )
                                    }
                                }
                                Spacer(Modifier.height(10.dp))
                                val online = bot.lastSeenMs > 0 &&
                                    System.currentTimeMillis() -
                                    bot.lastSeenMs < 90_000
                                Text(
                                    stringResource(
                                        when {
                                            bot.status == "paused" ->
                                                R.string.txbot_status_paused
                                            online ->
                                                R.string.txbot_status_online
                                            else ->
                                                R.string.txbot_status_offline
                                        }
                                    ),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                if (!online && bot.lastSeenMs > 0) {
                                    Text(
                                        stringResource(
                                            R.string.txbot_status_last_seen,
                                            DateFormat.getDateTimeInstance(
                                                DateFormat.MEDIUM,
                                                DateFormat.SHORT
                                            ).format(Date(bot.lastSeenMs))
                                        ),
                                        style = MaterialTheme
                                            .typography.bodySmall,
                                        color = MaterialTheme.colorScheme
                                            .onSurfaceVariant,
                                        modifier = Modifier.padding(top = 2.dp)
                                    )
                                }
                                Text(
                                    stringResource(
                                        // §172.5: scope wording
                                        // follows the binding —
                                        // group scope says so, a
                                        // private-only binding
                                        // says how to upgrade.
                                        if (bot.hasGroupScope) {
                                            R.string
                                                .txbot_status_scope_group
                                        } else {
                                            R.string
                                                .txbot_status_scope_dm_upgrade
                                        }
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme
                                        .onSurfaceVariant,
                                    modifier = Modifier.padding(top = 2.dp)
                                )
                                Spacer(Modifier.height(14.dp))
                                Button(
                                    onClick = {
                                        app.haptics.perform(HapticLevel.L1)
                                        onOpenChat(bot.botId)
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 52.dp)
                                ) {
                                    Text(stringResource(R.string.txbot_open_chat))
                                }
                                Spacer(Modifier.height(8.dp))
                                OutlinedButton(
                                    onClick = {
                                        app.haptics.perform(HapticLevel.L1)
                                        if (bot.status == "paused") {
                                            runAction(doneResume) {
                                                app.txbot.resume()
                                            }
                                        } else {
                                            runAction(donePause) {
                                                app.txbot.pause()
                                            }
                                        }
                                    },
                                    enabled = !acting,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                ) {
                                    Text(
                                        stringResource(
                                            if (bot.status == "paused") {
                                                R.string.txbot_resume
                                            } else {
                                                R.string.txbot_pause
                                            }
                                        )
                                    )
                                }
                                Spacer(Modifier.height(8.dp))
                                OutlinedButton(
                                    onClick = {
                                        app.haptics.perform(HapticLevel.L1)
                                        confirmUnbind = true
                                    },
                                    enabled = !acting,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                ) {
                                    Text(stringResource(R.string.txbot_unbind))
                                }
                                Spacer(Modifier.height(8.dp))
                                TextButton(
                                    onClick = {
                                        app.haptics.perform(HapticLevel.L1)
                                        confirmDelete = true
                                    },
                                    enabled = !acting,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                ) {
                                    Text(
                                        stringResource(R.string.txbot_delete),
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                        is TxBotRepository.Outcome.Failed -> {
                            if (current.failure ==
                                TxBotRepository.Failure.RPC_MISSING
                            ) {
                                Text(
                                    stringResource(
                                        R.string.txbot_status_server_step
                                    ),
                                    style = MaterialTheme.typography.bodyLarge
                                )
                                Text(
                                    stringResource(
                                        R.string.txbot_status_server_step_sub
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme
                                        .onSurfaceVariant,
                                    modifier = Modifier.padding(top = 4.dp)
                                )
                            } else {
                                Text(
                                    stringResource(R.string.txbot_status_failed),
                                    style = MaterialTheme.typography.bodyLarge
                                )
                                Text(
                                    txBotFailureText(current.failure),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme
                                        .onSurfaceVariant,
                                    modifier = Modifier.padding(top = 4.dp)
                                )
                            }
                            Spacer(Modifier.height(12.dp))
                            OutlinedButton(
                                onClick = {
                                    app.haptics.perform(HapticLevel.L1)
                                    status = null
                                    reloadTick++
                                },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text(stringResource(R.string.common_retry))
                            }
                        }
                        TxBotRepository.Outcome.NotConfigured -> {
                            Text(
                                stringResource(R.string.txbot_status_failed),
                                style = MaterialTheme.typography.bodyLarge
                            )
                            Text(
                                stringResource(R.string.txbot_status_failed_sub),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme
                                    .onSurfaceVariant,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }

    if (confirmUnbind) {
        AlertDialog(
            onDismissRequest = { confirmUnbind = false },
            title = { Text(stringResource(R.string.txbot_unbind_title)) },
            text = { Text(stringResource(R.string.txbot_unbind_body_group)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmUnbind = false
                    runAction(doneUnbind) { app.txbot.unbind() }
                }) { Text(stringResource(R.string.txbot_unbind)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmUnbind = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.txbot_delete_title)) },
            text = { Text(stringResource(R.string.txbot_delete_body_group)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    runAction(doneDelete) { app.txbot.delete() }
                }) {
                    Text(
                        stringResource(R.string.txbot_delete),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
}

/**
 * TXBot pairing confirmation page (design card §170.3). The
 * one-time code arrives only through the in-memory bus — never
 * a route argument, never logged, never persisted. Preview
 * information is all server-returned; confirming consumes the
 * code atomically server-side and is double-tap safe; cancel
 * consumes nothing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TxBotPairScreen(
    app: TuxunChatApp,
    pair: TxBotQrContent.Pair?,
    onBack: () -> Unit,
    onOpenChat: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var preview by remember {
        mutableStateOf<
            TxBotRepository.Outcome<TxBotRepository.PairPreview>?
            >(null)
    }
    var confirming by remember { mutableStateOf(false) }
    var boundBotId by remember { mutableStateOf<String?>(null) }
    var boundHasGroupScope by remember { mutableStateOf(false) }
    var confirmFailure by remember {
        mutableStateOf<TxBotRepository.Failure?>(null)
    }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(pair) {
        if (pair != null) {
            preview = app.txbot.pairPreview(pair.sid, pair.code)
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            nowMs = System.currentTimeMillis()
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(stringResource(R.string.txbot_pair_title)) },
            navigationIcon = {
                IconButton(onClick = {
                    app.haptics.perform(HapticLevel.L1)
                    onBack()
                }) {
                    Icon(
                        Icons.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.common_back)
                    )
                }
            }
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            when {
                pair == null -> Card(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        stringResource(R.string.txbot_pair_gone),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(16.dp)
                    )
                }
                boundBotId != null -> Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            stringResource(R.string.txbot_pair_done_title),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            stringResource(
                                if (boundHasGroupScope) {
                                    R.string.txbot_pair_done_body_group
                                } else {
                                    R.string.txbot_pair_done_body
                                }
                            ),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Spacer(Modifier.height(14.dp))
                        Button(
                            onClick = {
                                app.haptics.perform(HapticLevel.L1)
                                onOpenChat(boundBotId!!)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                        ) {
                            Text(stringResource(R.string.txbot_open_chat))
                        }
                    }
                }
                preview == null -> Row(
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp))
                    Text(
                        stringResource(R.string.txbot_pair_loading),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(start = 12.dp)
                    )
                }
                preview is TxBotRepository.Outcome.Ok -> {
                    val info =
                        (preview as TxBotRepository.Outcome.Ok).value
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                AvatarBlock(
                                    displayName = info.displayName
                                        .ifBlank { info.username },
                                    username = info.username,
                                    size = 56,
                                    avatarPath = info.avatarPath
                                )
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(start = 12.dp)
                                ) {
                                    Row(
                                        verticalAlignment =
                                            Alignment.CenterVertically
                                    ) {
                                        Text(
                                            info.displayName
                                                .ifBlank { info.username },
                                            style = MaterialTheme
                                                .typography.titleMedium
                                        )
                                        SuggestionChip(
                                            onClick = {},
                                            label = {
                                                Text(
                                                    stringResource(
                                                        R.string.txbot_bot_badge
                                                    )
                                                )
                                            },
                                            modifier = Modifier
                                                .padding(start = 8.dp)
                                        )
                                    }
                                    Text(
                                        info.tchatId
                                            ?.takeIf { it.isNotBlank() }
                                            ?: info.username,
                                        style = MaterialTheme
                                            .typography.bodyMedium,
                                        color = MaterialTheme.colorScheme
                                            .onSurfaceVariant
                                    )
                                }
                            }
                            Spacer(Modifier.height(14.dp))
                            Text(
                                stringResource(R.string.txbot_pair_not_login),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.height(10.dp))
                            Text(
                                stringResource(
                                    // §172.5: permission wording
                                    // follows the server scope —
                                    // a group-scope pairing says
                                    // group @ is included before
                                    // the owner confirms.
                                    if (info.hasGroupScope) {
                                        R.string.txbot_pair_scope_group
                                    } else {
                                        R.string.txbot_pair_scope_dm
                                    }
                                ),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            if (info.deviceLabel.isNotBlank()) {
                                Text(
                                    stringResource(
                                        R.string.txbot_pair_device,
                                        info.deviceLabel
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.padding(top = 6.dp)
                                )
                            }
                            val fingerprint =
                                PublicKeyFingerprint.ofBase64(info.publicKey)
                            if (fingerprint != null) {
                                Text(
                                    stringResource(
                                        R.string.txbot_pair_fingerprint,
                                        fingerprint
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme
                                        .onSurfaceVariant,
                                    modifier = Modifier.padding(top = 6.dp)
                                )
                            }
                            if (info.checkCode.isNotBlank()) {
                                Text(
                                    stringResource(
                                        R.string.txbot_pair_check_code,
                                        info.checkCode
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.padding(top = 6.dp)
                                )
                            }
                            val remainSec =
                                ((info.expiresAtMs - nowMs) / 1000)
                                    .coerceAtLeast(0)
                            if (info.expiresAtMs > 0) {
                                Text(
                                    stringResource(
                                        R.string.txbot_pair_expires,
                                        remainSec.toInt()
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (remainSec > 0) {
                                        MaterialTheme.colorScheme
                                            .onSurfaceVariant
                                    } else {
                                        MaterialTheme.colorScheme.error
                                    },
                                    modifier = Modifier.padding(top = 6.dp)
                                )
                            }
                            val failure = confirmFailure
                            if (failure != null) {
                                Text(
                                    txBotFailureText(failure),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.padding(top = 10.dp)
                                )
                            }
                            Spacer(Modifier.height(16.dp))
                            Button(
                                onClick = {
                                    if (confirming) return@Button
                                    confirming = true
                                    confirmFailure = null
                                    app.haptics.perform(HapticLevel.L2)
                                    scope.launch {
                                        val result = app.txbot.pairConfirm(
                                            pair.sid, pair.code
                                        )
                                        confirming = false
                                        when (result) {
                                            is TxBotRepository.Outcome.Ok -> {
                                                app.haptics.perform(
                                                    HapticLevel.L3
                                                )
                                                boundBotId =
                                                    result.value.botId
                                                boundHasGroupScope =
                                                    result.value
                                                        .hasGroupScope
                                            }
                                            is TxBotRepository
                                                .Outcome.Failed -> {
                                                app.haptics.perform(
                                                    HapticLevel.L4
                                                )
                                                confirmFailure =
                                                    result.failure
                                            }
                                            TxBotRepository
                                                .Outcome.NotConfigured ->
                                                confirmFailure =
                                                    TxBotRepository
                                                        .Failure.UNKNOWN
                                        }
                                    }
                                },
                                enabled = !confirming,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 52.dp)
                            ) {
                                Text(
                                    stringResource(
                                        if (confirming) {
                                            R.string.txbot_pair_confirming
                                        } else {
                                            R.string.txbot_pair_confirm
                                        }
                                    )
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = {
                                    app.haptics.perform(HapticLevel.L1)
                                    onBack()
                                },
                                enabled = !confirming,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                            ) {
                                Text(stringResource(R.string.common_cancel))
                            }
                        }
                    }
                }
                preview is TxBotRepository.Outcome.Failed -> {
                    val failure =
                        (preview as TxBotRepository.Outcome.Failed).failure
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                txBotFailureText(failure),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Spacer(Modifier.height(12.dp))
                            OutlinedButton(
                                onClick = {
                                    app.haptics.perform(HapticLevel.L1)
                                    onBack()
                                },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text(stringResource(R.string.common_back))
                            }
                        }
                    }
                }
                else -> Card(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        stringResource(R.string.txbot_err_unknown),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}
