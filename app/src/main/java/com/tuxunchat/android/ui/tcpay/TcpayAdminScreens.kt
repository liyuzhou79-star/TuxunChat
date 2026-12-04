package com.tuxunchat.android.ui.tcpay

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.AdminUserRow
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.data.TcpayLedgerRow
import com.tuxunchat.android.data.TcpayLogic
import com.tuxunchat.android.data.TcpayRepository
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.ui.common.ScrollPage
import kotlinx.coroutines.launch

/**
 * TCPay coin management for the stationmaster (§90.3): totals,
 * grants and per-user ledgers, behind the admin menu.
 *
 * The menu only renders after admin_am_i confirms the admin, but
 * that is only hiding — the real check lives inside the RPCs
 * (admin_tcpay_* refuse non-admins server-side), so opening this
 * page any other way still lands on the honest "not admin" state
 * instead of a working grant form.
 */
@Composable
fun TcpayAdminScreen(
    app: TuxunChatApp,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var overviewUi by remember { mutableStateOf<TcpayAdminOverviewUi>(TcpayAdminOverviewUi.Loading) }
    var users by remember { mutableStateOf<List<AdminUserRow>?>(null) }
    var usersError by remember { mutableStateOf<String?>(null) }
    var usersLoading by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<AdminUserRow?>(null) }
    var amountText by remember { mutableStateOf("") }
    var noteText by remember { mutableStateOf("") }
    var showConfirm by remember { mutableStateOf(false) }
    var granting by remember { mutableStateOf(false) }
    var grantResult by remember { mutableStateOf<String?>(null) }
    // The amount of the last successful grant (§90.3): the success
    // line must keep showing what was actually granted, even if the
    // amount field is edited afterwards.
    var grantedAmount by remember { mutableStateOf<Long?>(null) }
    var grantError by remember { mutableStateOf<TcpayRepository.Failure?>(null) }
    var ledgerUi by remember { mutableStateOf<TcpayAdminLedgerUi>(TcpayAdminLedgerUi.Idle) }
    var ledgerDetail by remember { mutableStateOf<TcpayLedgerRow?>(null) }

    suspend fun loadOverview() {
        overviewUi = TcpayAdminOverviewUi.Loading
        when (val outcome = app.tcpay.adminOverview()) {
            is TcpayRepository.Outcome.Ok ->
                overviewUi = TcpayAdminOverviewUi.Ready(outcome.value)
            is TcpayRepository.Outcome.Failed ->
                overviewUi = if (outcome.failure == TcpayRepository.Failure.RPC_MISSING) {
                    TcpayAdminOverviewUi.ServerPending
                } else {
                    TcpayAdminOverviewUi.Failed(outcome.failure)
                }
            TcpayRepository.Outcome.NotConfigured ->
                overviewUi = TcpayAdminOverviewUi.Failed(
                    TcpayRepository.Failure.UNKNOWN
                )
        }
    }

    suspend fun loadUsers() {
        usersLoading = true
        usersError = null
        when (val outcome = app.admin.listUsers()) {
            is RepoOutcome.Ok -> users = outcome.value
            is RepoOutcome.Failed -> usersError = outcome.message
            RepoOutcome.NotConfigured ->
                usersError = null
        }
        usersLoading = false
    }

    suspend fun loadLedger(userId: String) {
        ledgerUi = TcpayAdminLedgerUi.Loading
        when (val outcome = app.tcpay.adminLedger(userId)) {
            is TcpayRepository.Outcome.Ok ->
                ledgerUi = TcpayAdminLedgerUi.Ready(outcome.value)
            is TcpayRepository.Outcome.Failed ->
                ledgerUi = TcpayAdminLedgerUi.Failed(outcome.failure)
            TcpayRepository.Outcome.NotConfigured ->
                ledgerUi = TcpayAdminLedgerUi.Failed(
                    TcpayRepository.Failure.UNKNOWN
                )
        }
    }

    suspend fun doGrant(userId: String, amount: Long, note: String?) {
        granting = true
        grantError = null
        grantResult = null
        when (val outcome = app.tcpay.adminGrant(userId, amount, note)) {
            is TcpayRepository.Outcome.Ok -> {
                grantedAmount = amount
                loadOverview()
                // §91.3: the ledger on screen is now one row stale
                // — the grant just landed. Re-read it for the same
                // person (the userId argument, not `selected`, which
                // may have moved) when it is already open.
                if (ledgerUi is TcpayAdminLedgerUi.Ready) {
                    loadLedger(userId)
                }
                grantResult = "granted"
            }
            is TcpayRepository.Outcome.Failed -> grantError = outcome.failure
            TcpayRepository.Outcome.NotConfigured ->
                grantError = TcpayRepository.Failure.UNKNOWN
        }
        granting = false
    }

    fun load() {
        scope.launch {
            loadOverview()
            // §91.2: the user list is only useful once the overview
            // proves this account is the admin on a live schema —
            // a non-admin, or a schema not run yet, would fail the
            // list call too, so don't spend the round trip.
            if (overviewUi is TcpayAdminOverviewUi.Ready) {
                loadUsers()
            }
        }
    }

    LaunchedEffect(Unit) { load() }

    val amount = TcpayLogic.parseAmountInput(amountText)
    val grantCheck = TcpayLogic.checkGrantAmount(amount)
    val matches = remember(query, users) {
        val list = users ?: emptyList()
        val q = query.trim().lowercase()
        val filtered = if (q.isEmpty()) {
            list
        } else {
            list.filter {
                it.shownName.lowercase().contains(q) ||
                    it.shownTChatId.lowercase().contains(q)
            }
        }
        filtered.take(8)
    }

    DetailScaffold(
        title = stringResource(R.string.tcpay_admin_title),
        onBack = onBack
    ) { padding ->
        when (val current = overviewUi) {
            TcpayAdminOverviewUi.Loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            }
            TcpayAdminOverviewUi.ServerPending -> {
                ScrollPage(padding) {
                    TcpayServerPendingCard(onRetry = { load() })
                }
            }
            is TcpayAdminOverviewUi.Failed -> {
                if (current.failure == TcpayRepository.Failure.NOT_ADMIN) {
                    Box(modifier = Modifier.padding(padding)) {
                        EmptyState(
                            icon = Icons.Filled.AccountBalanceWallet,
                            title = stringResource(R.string.tcpay_admin_not_admin_title),
                            subtitle = stringResource(R.string.tcpay_admin_not_admin_body)
                        )
                    }
                } else {
                    // §106: a bounded Box, not ScrollPage — EmptyState
                    // scrolls itself, and a scrollable measured with an
                    // infinite height throws on the first frame.
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding)
                    ) {
                        EmptyState(
                            icon = Icons.Filled.AccountBalanceWallet,
                            title = stringResource(R.string.tcpay_admin_load_failed),
                            subtitle = stringResource(
                                tcpayFailureText(current.failure)
                            ),
                            buttonText = stringResource(R.string.common_retry),
                            onButton = { load() }
                        )
                    }
                }
            }
            is TcpayAdminOverviewUi.Ready -> {
                ScrollPage(padding) {
                    // ① Totals.
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                stringResource(R.string.tcpay_admin_overview_title),
                                style = MaterialTheme.typography.titleMedium
                            )
                            TcpayAdminTotalRow(
                                label = stringResource(R.string.tcpay_admin_overview_balance),
                                value = current.overview.totalBalance
                            )
                            TcpayAdminTotalRow(
                                label = stringResource(R.string.tcpay_admin_overview_welcome),
                                value = current.overview.totalWelcome
                            )
                            TcpayAdminTotalRow(
                                label = stringResource(R.string.tcpay_admin_overview_granted),
                                value = current.overview.totalAdminGranted
                            )
                            TcpayAdminTotalRow(
                                label = stringResource(R.string.tcpay_admin_overview_checkin),
                                value = current.overview.totalCheckin
                            )
                            // §151 F3: v29's overview returns
                            // total_cosmetic and the client parses it,
                            // but the page showed only five totals —
                            // once anyone buys a frame the numbers
                            // could not reconcile (balance + escrow +
                            // cosmetic = welcome + granted + checkin).
                            TcpayAdminTotalRow(
                                label = stringResource(R.string.tcpay_admin_overview_cosmetic),
                                value = current.overview.totalCosmetic
                            )
                            TcpayAdminTotalRow(
                                label = stringResource(R.string.tcpay_admin_overview_escrow),
                                value = current.overview.escrowPending
                            )
                        }
                    }
                    // ② Grant coins.
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                stringResource(R.string.tcpay_admin_grant_title),
                                style = MaterialTheme.typography.titleMedium
                            )
                            OutlinedTextField(
                                value = query,
                                onValueChange = { query = it },
                                label = {
                                    Text(stringResource(R.string.tcpay_admin_grant_search_hint))
                                },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (usersLoading) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp))
                            } else if (usersError != null) {
                                Text(
                                    usersError!!,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error
                                )
                                OutlinedButton(onClick = { scope.launch { loadUsers() } }) {
                                    Text(stringResource(R.string.common_retry))
                                }
                            } else if (matches.isEmpty()) {
                                Text(
                                    stringResource(R.string.tcpay_admin_grant_no_match),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    for (user in matches) {
                                        TcpayAdminUserRow(
                                            user = user,
                                            isSelected = selected?.id == user.id,
                                            onClick = {
                                                selected = user
                                                grantResult = null
                                                grantedAmount = null
                                                grantError = null
                                                ledgerUi = TcpayAdminLedgerUi.Idle
                                            }
                                        )
                                    }
                                }
                            }
                            OutlinedTextField(
                                value = amountText,
                                onValueChange = { amountText = it },
                                label = {
                                    Text(stringResource(R.string.tcpay_admin_grant_amount_label))
                                },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Number
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                            when (grantCheck) {
                                TcpayLogic.GrantCheck.OVER_MAX -> Text(
                                    stringResource(
                                        R.string.tcpay_admin_grant_over_max,
                                        TcpayLogic.ADMIN_GRANT_MAX
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error
                                )
                                TcpayLogic.GrantCheck.NOT_POSITIVE -> Text(
                                    stringResource(R.string.tcpay_admin_grant_too_small),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error
                                )
                                else -> Unit
                            }
                            OutlinedTextField(
                                value = noteText,
                                onValueChange = {
                                    noteText = TcpayLogic.sanitizeNote(it)
                                },
                                label = {
                                    Text(stringResource(R.string.tcpay_admin_grant_note_label))
                                },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (selected == null) {
                                Text(
                                    stringResource(R.string.tcpay_admin_grant_no_user),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            val granted = grantedAmount
                            val grantedTo = selected
                            if (grantResult != null && grantedTo != null && granted != null) {
                                Text(
                                    stringResource(
                                        R.string.tcpay_admin_grant_success,
                                        granted,
                                        grantedTo.shownName
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            if (grantError != null) {
                                Text(
                                    stringResource(tcpayFailureText(grantError!!)),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                            Button(
                                onClick = { showConfirm = true },
                                enabled = selected != null &&
                                    grantCheck == TcpayLogic.GrantCheck.OK &&
                                    !granting,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (granting) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp)
                                    )
                                } else {
                                    Text(stringResource(R.string.tcpay_admin_grant_button))
                                }
                            }
                        }
                    }
                    // ③ One user's ledger, for the same selected person.
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                stringResource(R.string.tcpay_admin_ledger_title),
                                style = MaterialTheme.typography.titleMedium
                            )
                            if (selected == null) {
                                Text(
                                    stringResource(R.string.tcpay_admin_ledger_hint),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                OutlinedButton(
                                    onClick = {
                                        scope.launch { loadLedger(selected!!.id) }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(stringResource(R.string.tcpay_admin_ledger_button))
                                }
                            }
                            when (val ledger = ledgerUi) {
                                TcpayAdminLedgerUi.Idle -> Unit
                                TcpayAdminLedgerUi.Loading -> {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                is TcpayAdminLedgerUi.Failed -> {
                                    Text(
                                        stringResource(
                                            tcpayFailureText(ledger.failure)
                                        ),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                    OutlinedButton(
                                        onClick = {
                                            val user = selected
                                            if (user != null) {
                                                scope.launch { loadLedger(user.id) }
                                            }
                                        }
                                    ) {
                                        Text(stringResource(R.string.common_retry))
                                    }
                                }
                                is TcpayAdminLedgerUi.Ready -> {
                                    if (ledger.rows.isEmpty()) {
                                        Text(
                                            stringResource(R.string.tcpay_admin_ledger_empty),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    } else {
                                        Column(
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            for (row in ledger.rows) {
                                                TcpayLedgerRowView(
                                                    row = row,
                                                    onClick = { ledgerDetail = row }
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
    }

    if (showConfirm && selected != null && amount != null) {
        val target = selected!!
        val grantAmount = amount!!
        AlertDialog(
            onDismissRequest = { showConfirm = false },
            title = {
                Text(stringResource(R.string.tcpay_admin_grant_confirm_title))
            },
            text = {
                Text(
                    stringResource(
                        R.string.tcpay_admin_grant_confirm_body,
                        target.shownName,
                        grantAmount
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showConfirm = false
                        scope.launch {
                            doGrant(
                                target.id,
                                grantAmount,
                                TcpayLogic.sanitizeNote(noteText)
                                    .takeIf { it.isNotEmpty() }
                            )
                        }
                    }
                ) {
                    Text(stringResource(R.string.tcpay_admin_grant_button))
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirm = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }

    ledgerDetail?.let { row ->
        TcpayLedgerDetailDialog(row = row, onDismiss = { ledgerDetail = null })
    }
}

private sealed interface TcpayAdminOverviewUi {
    data object Loading : TcpayAdminOverviewUi
    data object ServerPending : TcpayAdminOverviewUi
    data class Failed(val failure: TcpayRepository.Failure) : TcpayAdminOverviewUi
    data class Ready(val overview: TcpayRepository.TcpayAdminOverview) : TcpayAdminOverviewUi
}

private sealed interface TcpayAdminLedgerUi {
    data object Idle : TcpayAdminLedgerUi
    data object Loading : TcpayAdminLedgerUi
    data class Failed(val failure: TcpayRepository.Failure) : TcpayAdminLedgerUi
    data class Ready(val rows: List<TcpayLedgerRow>) : TcpayAdminLedgerUi
}

@Composable
private fun TcpayAdminTotalRow(label: String, value: Long) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(12.dp))
        Text(
            value.toString(),
            style = MaterialTheme.typography.titleMedium
        )
    }
}

@Composable
private fun TcpayAdminUserRow(
    user: AdminUserRow,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            Icons.Filled.Person,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                user.shownName,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                user.shownTChatId,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (isSelected) {
            Text(
                stringResource(R.string.tcpay_admin_grant_selected),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}
