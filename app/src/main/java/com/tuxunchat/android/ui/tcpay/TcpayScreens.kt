package com.tuxunchat.android.ui.tcpay

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.weight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.ChatLogic
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.data.TcpayLogic
import com.tuxunchat.android.data.TcpayRepository
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.ui.common.ScrollPage
import com.tuxunchat.android.util.QrBitmap
import com.tuxunchat.android.util.QrContent
import com.tuxunchat.android.util.QrSave
import com.tuxunchat.android.util.SafeLaunch
import com.tuxunchat.android.util.Str
import com.tuxunchat.android.util.TcpayQrContent
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * TCPay wallet (§85.1): the balance card on top (the WeChat
 * wallet-balance rhythm — coin mark, "我的余额", one big number,
 * "金币"), two equal buttons under it (转账 / 我的收款码 — v1 has
 * no red-packet button), then the ledger inline on the same page.
 *
 * States: loading skeleton → not-opened open card → balance +
 * ledger → load failure (honest empty-state card + retry, never a
 * fake balance) → server-pending fail-soft card when schema-v19
 * has not run yet. The balance always comes from a server read;
 * the client never computes it.
 */
@Composable
fun TcpayWalletScreen(
    app: TuxunChatApp,
    onBack: () -> Unit,
    onOpenTransfer: (String) -> Unit,
    onOpenReceiveCode: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var ui by remember { mutableStateOf<TcpayWalletUi>(TcpayWalletUi.Loading) }
    var refreshing by remember { mutableStateOf(false) }
    var showPicker by remember { mutableStateOf(false) }
    var detailRow by remember {
        mutableStateOf<com.tuxunchat.android.data.TcpayLedgerRow?>(null)
    }
    // §90.2: the check-in card's own state — it loads beside the
    // wallet and fails on its own, so a missing schema-v22 never
    // drags the balance and ledger down with it.
    var checkinUi by remember { mutableStateOf<TcpayCheckinUi>(TcpayCheckinUi.Loading) }
    var claiming by remember { mutableStateOf(false) }
    var checkinError by remember {
        mutableStateOf<TcpayRepository.Failure?>(null)
    }
    // §95.3: how many ledger rows the page holds — starts at the
    // server's first page (100); "load more" grows it by 100 and
    // the monthly summary is re-derived from the longer list.
    var ledgerLimit by remember { mutableStateOf(100) }
    // §95.2: which month groups are open — only the current month
    // starts open; the set survives reloads and "load more".
    var expandedMonths by remember {
        mutableStateOf(
            setOf(
                TcpayLogic.monthKeyOf(
                    java.time.Instant.ofEpochMilli(System.currentTimeMillis())
                        .toString()
                )
            )
        )
    }
    var loadingMore by remember { mutableStateOf(false) }
    var loadMoreError by remember {
        mutableStateOf<TcpayRepository.Failure?>(null)
    }
    // §95.4: the export is running (resolving counterparty names).
    var exporting by remember { mutableStateOf(false) }
    val context = LocalContext.current

    // §95.4: counterparty ids are user UUIDs — resolve them to
    // shown names in one batch. Best effort: a name that cannot be
    // resolved is left out of the export line, never invented.
    suspend fun resolveCounterpartyNames(
        rows: List<com.tuxunchat.android.data.TcpayLedgerRow>
    ): Map<String, String> {
        val ids = rows.mapNotNull { it.counterparty }.distinct()
        if (ids.isEmpty()) return emptyMap()
        return when (val profiles = app.friends.loadProfiles(ids)) {
            is RepoOutcome.Ok ->
                ids.mapNotNull { id ->
                    profiles.value[id]?.let { id to it.shownName }
                }.toMap()
            else -> emptyMap()
        }
    }

    // §95.4: exports exactly the rows already loaded on this page
    // — the header says the count, so the text never claims to be
    // the whole statement.
    fun exportLedger() {
        val current = ui as? TcpayWalletUi.Ready ?: return
        if (exporting || current.ledger.isEmpty()) return
        scope.launch {
            exporting = true
            val names = resolveCounterpartyNames(current.ledger)
            val lines = current.ledger.map { row ->
                TcpayLogic.exportLedgerLine(
                    date = TcpayLogic.formatExportDate(row.createdAt),
                    kind = context.getString(tcpayLedgerKindText(row.kind)),
                    counterparty = names[row.counterparty],
                    delta = row.delta,
                    note = row.note,
                    unit = context.getString(R.string.tcpay_coins_unit),
                    noteLabel = context.getString(R.string.tcpay_export_note_label)
                )
            }
            val text = TcpayLogic.buildLedgerExport(
                header = context.getString(
                    R.string.tcpay_export_header, current.ledger.size
                ),
                lines = lines
            )
            exporting = false
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            }
            SafeLaunch.startActivity(
                context,
                Intent.createChooser(
                    intent, context.getString(R.string.tcpay_export_button)
                )
            ) {
                Toast.makeText(
                    context,
                    Str.get(R.string.ext_open_failed),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    // §95.3: grows the loaded window by 100 and re-reads only the
    // ledger — the summary re-derives from the longer list.
    fun loadMore() {
        val current = ui as? TcpayWalletUi.Ready ?: return
        if (loadingMore) return
        scope.launch {
            loadingMore = true
            loadMoreError = null
            val nextLimit = ledgerLimit + 100
            when (val rows = app.tcpay.loadLedger(nextLimit)) {
                is TcpayRepository.Outcome.Ok -> {
                    ledgerLimit = nextLimit
                    ui = current.copy(ledger = rows.value)
                }
                is TcpayRepository.Outcome.Failed ->
                    loadMoreError = rows.failure
                TcpayRepository.Outcome.NotConfigured ->
                    loadMoreError = TcpayRepository.Failure.UNKNOWN
            }
            loadingMore = false
        }
    }

    // §90.2: reads today's check-in state from the server (the
    // server date is the gate — the client never decides from the
    // local clock whether today is claimed already).
    suspend fun loadCheckin() {
        checkinUi = TcpayCheckinUi.Loading
        when (val status = app.tcpay.checkinStatus()) {
            is TcpayRepository.Outcome.Ok ->
                checkinUi = TcpayCheckinUi.Ready(status.value)
            is TcpayRepository.Outcome.Failed ->
                checkinUi =
                    if (status.failure == TcpayRepository.Failure.RPC_MISSING) {
                        TcpayCheckinUi.ServerPending
                    } else {
                        TcpayCheckinUi.Failed(status.failure)
                    }
            TcpayRepository.Outcome.NotConfigured ->
                checkinUi = TcpayCheckinUi.Failed(
                    TcpayRepository.Failure.UNKNOWN
                )
        }
    }

    // §91.4: the ledger and the check-in state are independent
    // reads — fetch them together instead of two round trips.
    // The check-in read still runs when the ledger fails (its
    // card hides behind the wallet failure then), which costs
    // one wasted call on a rare failure path.
    suspend fun loadLedgerAndCheckin(
        limit: Int
    ): TcpayRepository.Outcome<List<com.tuxunchat.android.data.TcpayLedgerRow>> {
        return coroutineScope {
            val ledgerDeferred = async { app.tcpay.loadLedger(limit) }
            val checkinJob = launch { loadCheckin() }
            val ledger = ledgerDeferred.await()
            checkinJob.join()
            ledger
        }
    }

    // §88 F-T2: the loading body is a suspend function — the
    // pull-to-refresh handler awaits it, so the spinner spins
    // through the whole load instead of stopping the instant the
    // launch returns.
    suspend fun loadSuspend() {
        when (val wallet = app.tcpay.loadWallet()) {
            is TcpayRepository.Outcome.Ok -> {
                val row = wallet.value
                if (row == null) {
                    ui = TcpayWalletUi.NeedOpen
                } else {
                    // §91.4: ledger + check-in read together (§90.2's
                    // "rides along" now runs in parallel).
                    when (val ledger = loadLedgerAndCheckin(ledgerLimit)) {
                        is TcpayRepository.Outcome.Ok -> {
                            ui = TcpayWalletUi.Ready(row, ledger.value)
                        }
                        // §107.7: same RPC_MISSING → ServerPending
                        // mapping as the wallet branch above — a
                        // half-run v19 (wallets table in, ledger
                        // table out) must not fall back to the
                        // generic card.
                        is TcpayRepository.Outcome.Failed ->
                            ui = if (ledger.failure == TcpayRepository.Failure.RPC_MISSING) {
                                TcpayWalletUi.ServerPending
                            } else {
                                TcpayWalletUi.Failed(ledger.failure, ledger.detail)
                            }
                        TcpayRepository.Outcome.NotConfigured ->
                            ui = TcpayWalletUi.Failed(
                                TcpayRepository.Failure.UNKNOWN
                            )
                    }
                }
            }
            is TcpayRepository.Outcome.Failed ->
                ui = if (wallet.failure == TcpayRepository.Failure.RPC_MISSING) {
                    TcpayWalletUi.ServerPending
                } else {
                    TcpayWalletUi.Failed(wallet.failure, wallet.detail)
                }
            TcpayRepository.Outcome.NotConfigured ->
                ui = TcpayWalletUi.Failed(TcpayRepository.Failure.UNKNOWN)
        }
    }

    fun load() {
        scope.launch { loadSuspend() }
    }

    LaunchedEffect(Unit) { load() }
    BackHandler(enabled = showPicker) { showPicker = false }

    if (showPicker) {
        TcpayFriendPickerScreen(
            app = app,
            onPick = { peerId ->
                showPicker = false
                onOpenTransfer(peerId)
            },
            onBack = { showPicker = false }
        )
        return
    }

    DetailScaffold(
        title = stringResource(R.string.tcpay_wallet_title),
        onBack = onBack
    ) { padding ->
        when (val current = ui) {
            TcpayWalletUi.Loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            }
            TcpayWalletUi.ServerPending -> {
                ScrollPage(padding) {
                    TcpayServerPendingCard(onRetry = { load() })
                }
            }
            TcpayWalletUi.NeedOpen -> {
                ScrollPage(padding) {
                    TcpayOpenCard(
                        onOpen = {
                            scope.launch {
                                ui = TcpayWalletUi.Loading
                                when (val opened = app.tcpay.openWallet()) {
                                    is TcpayRepository.Outcome.Ok -> {
                                        // §91.4: same parallel read as
                                        // the first load, after opening.
                                        when (val ledger = loadLedgerAndCheckin(ledgerLimit)) {
                                            is TcpayRepository.Outcome.Ok -> {
                                                ui = TcpayWalletUi.Ready(
                                                    opened.value, ledger.value
                                                )
                                            }
                                            // §88 F-T3: a ledger read that
                                            // fails after a successful
                                            // open is a load failure,
                                            // not an empty ledger.
                                            // §107.7: RPC_MISSING maps to
                                            // ServerPending here too, same
                                            // as the first load's ledger
                                            // branch.
                                            is TcpayRepository.Outcome.Failed ->
                                                ui = if (ledger.failure == TcpayRepository.Failure.RPC_MISSING) {
                                                    TcpayWalletUi.ServerPending
                                                } else {
                                                    TcpayWalletUi.Failed(
                                                        ledger.failure, ledger.detail
                                                    )
                                                }
                                            TcpayRepository.Outcome.NotConfigured ->
                                                ui = TcpayWalletUi.Failed(
                                                    TcpayRepository.Failure.UNKNOWN
                                                )
                                        }
                                    }
                                    is TcpayRepository.Outcome.Failed ->
                                        ui = if (opened.failure == TcpayRepository.Failure.RPC_MISSING) {
                                            TcpayWalletUi.ServerPending
                                        } else {
                                            TcpayWalletUi.Failed(opened.failure, opened.detail)
                                        }
                                    TcpayRepository.Outcome.NotConfigured ->
                                        ui = TcpayWalletUi.Failed(
                                            TcpayRepository.Failure.UNKNOWN
                                        )
                                }
                            }
                        }
                    )
                }
            }
            is TcpayWalletUi.Failed -> {
                // §106: a bounded Box, not ScrollPage — EmptyState
                // scrolls itself, and a scrollable measured with an
                // infinite height throws on the first frame.
                // §117.7: the copy button lives on this card itself
                // (one tap copies the error detail) — never in the
                // About page. The Column does not scroll; EmptyState
                // stays the only scrollable, so the nested-scroll
                // ban still holds.
                val clipboard = LocalClipboardManager.current
                val context = LocalContext.current
                val copiedText = stringResource(R.string.me_fingerprint_copied)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        EmptyState(
                            icon = Icons.Filled.AccountBalanceWallet,
                            title = stringResource(R.string.tcpay_wallet_load_failed),
                            subtitle = stringResource(
                                tcpayFailureText(current.failure)
                            ),
                            buttonText = stringResource(R.string.common_retry),
                            onButton = { load() },
                            modifier = Modifier.weight(1f)
                        )
                        val detail = current.detail
                        if (detail != null) {
                            TextButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(detail))
                                    Toast.makeText(
                                        context, copiedText, Toast.LENGTH_SHORT
                                    ).show()
                                },
                                modifier = Modifier.padding(bottom = 16.dp)
                            ) {
                                Text(
                                    stringResource(R.string.tcpay_copy_error_detail)
                                )
                            }
                        }
                    }
                }
            }
            is TcpayWalletUi.Ready -> {
                // §95.2: the monthly grouping is derived from the
                // loaded ledger — computed here (a @Composable
                // context), not inside the LazyColumn scope, where
                // remember() is not allowed.
                val summaries = remember(current.ledger) {
                    TcpayLogic.monthlySummaries(current.ledger)
                }
                val rowsByMonth = remember(current.ledger) {
                    current.ledger.groupBy {
                        TcpayLogic.monthKeyOf(it.createdAt)
                    }
                }
                PullToRefreshBox(
                    isRefreshing = refreshing,
                    onRefresh = {
                        scope.launch {
                            refreshing = true
                            loadSuspend()
                            refreshing = false
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                ) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        item(key = "balance") {
                            TcpayBalanceCard(
                                balance = current.wallet.balance,
                                welcomed = current.wallet.welcomed,
                                granted = current.wallet.granted,
                                onTransfer = { showPicker = true },
                                onReceiveCode = onOpenReceiveCode
                            )
                        }
                        item(key = "checkin") {
                            TcpayCheckinCard(
                                ui = checkinUi,
                                claiming = claiming,
                                error = checkinError,
                                onClaim = {
                                    scope.launch {
                                        claiming = true
                                        checkinError = null
                                        when (val claimed = app.tcpay.claimCheckin()) {
                                            is TcpayRepository.Outcome.Ok -> loadSuspend()
                                            is TcpayRepository.Outcome.Failed ->
                                                checkinError = claimed.failure
                                            TcpayRepository.Outcome.NotConfigured ->
                                                checkinError =
                                                    TcpayRepository.Failure.UNKNOWN
                                        }
                                        claiming = false
                                    }
                                },
                                onRetry = { scope.launch { loadCheckin() } }
                            )
                        }
                        if (current.ledger.isEmpty()) {
                            item(key = "ledger-empty") {
                                TcpayLedgerEmptyCard()
                            }
                        } else {
                            // §95.4: export — only the rows already
                            // loaded, with the scope said plainly
                            // under the button.
                            item(key = "export") {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { exportLedger() },
                                        enabled = !exporting,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        if (exporting) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(18.dp),
                                                strokeWidth = 2.dp
                                            )
                                        } else {
                                            Text(
                                                stringResource(
                                                    R.string.tcpay_export_button
                                                )
                                            )
                                        }
                                    }
                                    Text(
                                        stringResource(R.string.tcpay_export_scope),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            // §95.2: the ledger grouped by month —
                            // one header per month (totals + arrow),
                            // tap to open that month's rows. Only
                            // the current month starts open; the
                            // same row never appears twice.
                            for (summary in summaries) {
                                val key = summary.monthKey
                                item(key = "month-$key") {
                                    TcpayMonthHeader(
                                        summary = summary,
                                        expanded = expandedMonths.contains(key),
                                        onToggle = {
                                            expandedMonths =
                                                if (expandedMonths.contains(key)) {
                                                    expandedMonths - key
                                                } else {
                                                    expandedMonths + key
                                                }
                                        }
                                    )
                                }
                                if (expandedMonths.contains(key)) {
                                    items(
                                        rowsByMonth[key].orEmpty(),
                                        key = { it.id }
                                    ) { row ->
                                        TcpayLedgerRowView(
                                            row = row,
                                            onClick = { detailRow = row }
                                        )
                                    }
                                }
                            }
                            // §95.3: load more — only while the
                            // last read came back full, which is the
                            // only sign there may be older rows.
                            if (current.ledger.size >= ledgerLimit) {
                                item(key = "load-more") {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            stringResource(
                                                R.string.tcpay_ledger_loaded_count,
                                                current.ledger.size
                                            ),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        if (loadMoreError != null) {
                                            Text(
                                                stringResource(
                                                    tcpayFailureText(loadMoreError!!)
                                                ),
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.error,
                                                textAlign = TextAlign.Center
                                            )
                                        }
                                        OutlinedButton(
                                            onClick = { loadMore() },
                                            enabled = !loadingMore,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            if (loadingMore) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(18.dp),
                                                    strokeWidth = 2.dp
                                                )
                                            } else {
                                                Text(
                                                    stringResource(
                                                        R.string.tcpay_ledger_load_more
                                                    )
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        item(key = "boundary") {
                            Text(
                                stringResource(R.string.tcpay_wallet_boundary),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }
        }
    }

    detailRow?.let { row ->
        TcpayLedgerDetailDialog(row = row, onDismiss = { detailRow = null })
    }
}

private sealed interface TcpayWalletUi {
    data object Loading : TcpayWalletUi
    data object ServerPending : TcpayWalletUi
    data object NeedOpen : TcpayWalletUi
    // §117.7: [detail] is the copyable one-line diagnosis from
    // the failed call (type name + short message, no accounts, no
    // keys, no tokens). Null when there is no exception to report.
    data class Failed(
        val failure: TcpayRepository.Failure,
        val detail: String? = null
    ) : TcpayWalletUi
    data class Ready(
        val wallet: TcpayRepository.WalletState,
        val ledger: List<com.tuxunchat.android.data.TcpayLedgerRow>
    ) : TcpayWalletUi
}

/** The plain-language string for a TCPay failure class (§85.2/§85.3). Shared by the wallet, the transfer page and the chat card. */
internal fun tcpayFailureText(failure: TcpayRepository.Failure): Int =
    when (failure) {
        TcpayRepository.Failure.NETWORK -> R.string.tcpay_error_network
        TcpayRepository.Failure.NOT_FRIEND -> R.string.tcpay_error_not_friend
        TcpayRepository.Failure.NOT_MEMBER -> R.string.tcpay_error_not_member
        TcpayRepository.Failure.INSUFFICIENT -> R.string.tcpay_error_insufficient
        TcpayRepository.Failure.LIMIT -> R.string.tcpay_error_limit
        TcpayRepository.Failure.RPC_MISSING -> R.string.tcpay_server_pending_body
        TcpayRepository.Failure.UNKNOWN -> R.string.tcpay_error_unknown
        // §117.7: the login is dead — say so in words, never the
        // generic failure. The login flow itself is v2.3.55's work.
        TcpayRepository.Failure.SESSION_EXPIRED -> R.string.tcpay_error_session_expired
        // §89.1: the wallet was never opened — the pages answer
        // with the open guide, never a generic failure.
        TcpayRepository.Failure.NOT_OPENED -> R.string.tcpay_error_not_opened
        // §90.4: the admin RPCs refused — only the stationmaster
        // may call them.
        TcpayRepository.Failure.NOT_ADMIN -> R.string.tcpay_error_not_admin
    }

/** The fail-soft card when schema-v19 has not run yet (§85.1): never a fake open. Shared with the packet pages (§86.2). */
@Composable
internal fun TcpayServerPendingCard(onRetry: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                stringResource(R.string.tcpay_server_pending_title),
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                stringResource(R.string.tcpay_server_pending_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedButton(onClick = onRetry) {
                Text(stringResource(R.string.common_retry))
            }
        }
    }
}

/**
 * The not-opened-wallet guide (§89.1): the transfer and packet
 * pages show this instead of a generic load failure when the
 * wallet row does not exist yet. It says where to open the wallet
 * and takes the user there in one tap; the secondary button
 * reloads in place for the trip back from the wallet page after
 * opening. Shared with the packet pages (§86.2).
 */
@Composable
internal fun TcpayNeedOpenCard(
    onOpenWallet: () -> Unit,
    onRetry: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                stringResource(R.string.tcpay_need_open_title),
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                stringResource(R.string.tcpay_need_open_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(onClick = onOpenWallet, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.tcpay_need_open_button))
            }
            TextButton(onClick = onRetry, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.tcpay_need_open_retry))
            }
        }
    }
}

/** The check-in card's own states (§90.2): its own failure channel, never the wallet's. */
private sealed interface TcpayCheckinUi {
    data object Loading : TcpayCheckinUi
    data object ServerPending : TcpayCheckinUi
    data class Failed(val failure: TcpayRepository.Failure) : TcpayCheckinUi
    data class Ready(val status: TcpayRepository.CheckinStatus) : TcpayCheckinUi
}

/**
 * The daily check-in card (§90.2): one card under the balance,
 * one claim a day — the server date is the gate, so reinstalling
 * or switching devices cannot claim twice. A claimed day reads
 * as claimed text, never as a greyed-out button with no reason.
 */
@Composable
private fun TcpayCheckinCard(
    ui: TcpayCheckinUi,
    claiming: Boolean,
    error: TcpayRepository.Failure?,
    onClaim: () -> Unit,
    onRetry: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                stringResource(R.string.tcpay_checkin_title),
                style = MaterialTheme.typography.titleMedium
            )
            when (ui) {
                TcpayCheckinUi.Loading -> {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp))
                }
                TcpayCheckinUi.ServerPending -> {
                    Text(
                        stringResource(R.string.tcpay_server_pending_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(onClick = onRetry) {
                        Text(stringResource(R.string.common_retry))
                    }
                }
                is TcpayCheckinUi.Failed -> {
                    Text(
                        stringResource(tcpayFailureText(ui.failure)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(onClick = onRetry) {
                        Text(stringResource(R.string.common_retry))
                    }
                }
                is TcpayCheckinUi.Ready -> {
                    Text(
                        stringResource(
                            R.string.tcpay_checkin_body,
                            TcpayLogic.CHECKIN_AMOUNT
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (ui.status.checkedIn) {
                        Text(
                            stringResource(
                                R.string.tcpay_checkin_claimed,
                                ui.status.amount ?: TcpayLogic.CHECKIN_AMOUNT
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        Button(
                            onClick = onClaim,
                            enabled = !claiming,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (claiming) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp)
                                )
                            } else {
                                Text(stringResource(R.string.tcpay_checkin_button))
                            }
                        }
                    }
                    if (error != null) {
                        Text(
                            stringResource(tcpayFailureText(error)),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }
    }
}

/** The not-opened wallet: one tap opens it (and grants the welcome coins once). */
@Composable
private fun TcpayOpenCard(onOpen: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                stringResource(R.string.tcpay_open_title),
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                stringResource(R.string.tcpay_open_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                stringResource(
                    R.string.tcpay_open_welcome_hint,
                    com.tuxunchat.android.data.TcpayLogic.WELCOME_AMOUNT
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Button(onClick = onOpen, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.tcpay_open_button))
            }
        }
    }
}

/** The balance card: coin mark + "我的余额" + the big animated number + "金币". */
@Composable
private fun TcpayBalanceCard(
    balance: Long,
    welcomed: Boolean,
    granted: Long,
    onTransfer: () -> Unit,
    onReceiveCode: () -> Unit
) {
    val animated by animateIntAsState(
        targetValue = balance.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
        label = "tcpay-balance"
    )
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "￥",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.tcpay_balance_label),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.Center
            ) {
                Text(
                    animated.toString(),
                    style = MaterialTheme.typography.displayMedium
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    stringResource(R.string.tcpay_coins_unit),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
            }
            if (granted > 0L) {
                Text(
                    stringResource(R.string.tcpay_welcome_granted, granted),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            } else if (welcomed) {
                Text(
                    stringResource(R.string.tcpay_welcomed_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    onClick = onTransfer,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.tcpay_transfer_button))
                }
                OutlinedButton(
                    onClick = onReceiveCode,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.tcpay_receive_code_button))
                }
            }
        }
    }
}

/** One ledger row: direction icon, kind title, signed amount, time. */
@Composable
internal fun TcpayLedgerRowView(
    row: com.tuxunchat.android.data.TcpayLedgerRow,
    onClick: () -> Unit
) {
    val incoming = row.delta > 0
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center
            ) {
                androidx.compose.material3.Icon(
                    if (incoming) Icons.Filled.ArrowDownward else Icons.Filled.ArrowUpward,
                    contentDescription = null,
                    tint = if (incoming) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    stringResource(tcpayLedgerKindText(row.kind)),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    ChatLogic.separatorLabel(
                        TcpayLogic.parseIsoMs(row.createdAt),
                        java.time.ZoneId.systemDefault(),
                        System.currentTimeMillis()
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                (if (incoming) "+" else "") + row.delta.toString(),
                style = MaterialTheme.typography.titleMedium,
                color = if (incoming) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
            )
        }
    }
}

/** One month's header (§95.2): month label, in/out/net totals, expand arrow. */
@Composable
private fun TcpayMonthHeader(
    summary: TcpayLogic.MonthSummary,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    if (summary.monthKey.isBlank()) {
                        stringResource(R.string.tcpay_month_unknown)
                    } else {
                        TcpayLogic.monthLabel(summary.monthKey)
                    },
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    stringResource(
                        R.string.tcpay_month_income, summary.income
                    ) + " · " + stringResource(
                        R.string.tcpay_month_expense, summary.expense
                    ) + " · " + stringResource(
                        R.string.tcpay_month_balance, summary.balance
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            androidx.compose.material3.Icon(
                if (expanded) Icons.Filled.KeyboardArrowUp
                else Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

internal fun tcpayLedgerKindText(kind: String): Int =
    when (kind) {
        "welcome" -> R.string.tcpay_ledger_welcome
        "admin_grant" -> R.string.tcpay_ledger_admin_grant
        // §90.4: a check-in grant reads as its own kind once
        // schema-v22 has run; before that no such row exists.
        "checkin" -> R.string.tcpay_ledger_checkin
        "transfer_out" -> R.string.tcpay_ledger_transfer_out
        "transfer_in" -> R.string.tcpay_ledger_transfer_in
        "transfer_refund" -> R.string.tcpay_ledger_transfer_refund
        "packet_out" -> R.string.tcpay_ledger_packet_out
        "packet_in" -> R.string.tcpay_ledger_packet_in
        "packet_refund" -> R.string.tcpay_ledger_packet_refund
        "gift_in" -> R.string.tcpay_ledger_gift_in
        // §88 F-T6: gift sends record their own kind once
        // schema-v21 has run; before that the server still
        // writes packet_out, which maps above.
        "gift_out" -> R.string.tcpay_ledger_gift_out
        else -> R.string.tcpay_ledger_other
    }

/** The empty ledger: a real empty state, not a blank page. */
@Composable
private fun TcpayLedgerEmptyCard() {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                stringResource(R.string.tcpay_ledger_empty_title),
                style = MaterialTheme.typography.titleSmall
            )
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.tcpay_ledger_empty_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

/** The ledger detail dialog: kind, amount, balance after, time, note. */
@Composable
internal fun TcpayLedgerDetailDialog(
    row: com.tuxunchat.android.data.TcpayLedgerRow,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(stringResource(tcpayLedgerKindText(row.kind)))
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    stringResource(
                        R.string.tcpay_ledger_detail_amount,
                        (if (row.delta > 0) "+" else "") + row.delta.toString()
                    ),
                    style = MaterialTheme.typography.bodyLarge
                )
                Text(
                    stringResource(
                        R.string.tcpay_ledger_detail_balance,
                        row.balanceAfter
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    ChatLogic.separatorLabel(
                        TcpayLogic.parseIsoMs(row.createdAt),
                        java.time.ZoneId.systemDefault(),
                        System.currentTimeMillis()
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!row.note.isNullOrBlank()) {
                    Text(
                        row.note,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_close))
            }
        }
    )
}

/**
 * The friend picker for a wallet transfer (§85.2): accepted
 * friends only (the RPC refuses non-friends anyway, so the list
 * never offers a dead end). The wallet shows it inline and hands
 * the chosen peer to the transfer route.
 */
@Composable
private fun TcpayFriendPickerScreen(
    app: TuxunChatApp,
    onPick: (String) -> Unit,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var friends by remember { mutableStateOf<List<Profile>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        scope.launch {
            when (val fr = app.friends.loadFriendships()) {
                is RepoOutcome.Ok -> {
                    val me = app.chat.myId()
                    val ids = fr.value
                        .filter { it.status == com.tuxunchat.android.data.Friendship.STATUS_ACCEPTED }
                        .map { it.otherId(me ?: "") }
                    val profiles = app.friends.loadProfiles(ids)
                    friends = if (profiles is RepoOutcome.Ok) {
                        ids.mapNotNull { profiles.value[it] }
                    } else {
                        emptyList()
                    }
                }
                else -> friends = emptyList()
            }
            loading = false
        }
    }

    DetailScaffold(
        title = stringResource(R.string.tcpay_pick_friend_title),
        onBack = onBack
    ) { padding ->
        if (loading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator()
            }
        } else if (friends.isEmpty()) {
            // §106: a bounded Box, not ScrollPage — EmptyState
            // scrolls itself, and a scrollable measured with an
            // infinite height throws on the first frame.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                EmptyState(
                    icon = Icons.Filled.SwapHoriz,
                    title = stringResource(R.string.tcpay_pick_friend_empty),
                    subtitle = stringResource(R.string.tcpay_pick_friend_empty_body)
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(friends, key = { it.id }) { friend ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onPick(friend.id) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AvatarBlock(
                            displayName = friend.shownName,
                            username = friend.username,
                            size = 48,
                            avatarPath = friend.avatarPath,
                            localAvatarFile = null
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            friend.shownName,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

/**
 * The transfer page (§85.2): the receiver is fixed at the top
 * (avatar + name + TChatID, never changeable), one big integer
 * amount field, an optional note (40 chars), the "unclaimed in
 * 24 hours returns automatically" line, and a confirm dialog that
 * re-reads the amount and the name before any money moves.
 *
 * Failure classes, in plain words: not a friend any more, not
 * enough coins (with how much is short and where coins come
 * from), the daily cap, the network, the server not ready yet.
 * When the debit succeeded but the card send failed, the page
 * keeps "the coins were deducted but the card did not go out"
 * with a [retry the card] button — the retry sends only the card,
 * never a second debit.
 */
@Composable
fun TcpayTransferScreen(
    app: TuxunChatApp,
    peerId: String,
    onBack: () -> Unit,
    onSent: () -> Unit,
    // §89.1: a wallet that was never opened guides the user to
    // the wallet page instead of failing blindly.
    onOpenWallet: () -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    var peer by remember { mutableStateOf<Profile?>(null) }
    var balance by remember { mutableStateOf<Long?>(null) }
    var loading by remember { mutableStateOf(true) }
    var loadFailure by remember { mutableStateOf<TcpayRepository.Failure?>(null) }
    var amountText by remember { mutableStateOf("") }
    var noteText by remember { mutableStateOf("") }
    var showConfirm by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var sendError by remember { mutableStateOf<TcpayRepository.Failure?>(null) }
    var cardFailed by remember { mutableStateOf<TcpayRepository.TransferCreated?>(null) }
    // §88 F-T5: the amount the server actually debited — the
    // card-only retry sends this, never the live form field.
    var cardFailedAmount by remember { mutableStateOf<Long?>(null) }
    var cardRetrying by remember { mutableStateOf(false) }
    // §88 F-T4: the load-failure "retry" really reloads.
    var reloadTick by remember { mutableStateOf(0) }

    val amount = TcpayLogic.parseAmountInput(amountText)
    val note = TcpayLogic.sanitizeNote(noteText)
    val shortfall = if (amount != null && balance != null && amount > balance!!) {
        amount - balance!!
    } else {
        0L
    }

    LaunchedEffect(peerId, reloadTick) {
        scope.launch {
            val profiles = app.friends.loadProfiles(listOf(peerId))
            peer = if (profiles is RepoOutcome.Ok) profiles.value[peerId] else null
            when (val wallet = app.tcpay.loadWallet()) {
                is TcpayRepository.Outcome.Ok -> {
                    balance = wallet.value?.balance
                    // §89.1: a null wallet row means the wallet was
                    // never opened — guide, don't fail blindly.
                    if (wallet.value == null) {
                        loadFailure = TcpayRepository.Failure.NOT_OPENED
                    }
                }
                is TcpayRepository.Outcome.Failed -> loadFailure = wallet.failure
                TcpayRepository.Outcome.NotConfigured ->
                    loadFailure = TcpayRepository.Failure.UNKNOWN
            }
            loading = false
        }
    }

    DetailScaffold(
        title = stringResource(R.string.tcpay_transfer_title),
        onBack = onBack
    ) { padding ->
        if (loading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator()
            }
            return@DetailScaffold
        }
        // §91.1: the server still needs one step — the dedicated
        // pending card, like the packet page (the generic failure
        // card used to show here with the same honest text).
        if (loadFailure == TcpayRepository.Failure.RPC_MISSING) {
            ScrollPage(padding) {
                TcpayServerPendingCard(
                    onRetry = { loading = true; loadFailure = null; reloadTick++ }
                )
            }
            return@DetailScaffold
        }
        // §89.1: never opened — the open guide, not the generic
        // failure card (a retry alone could never fix this).
        if (loadFailure == TcpayRepository.Failure.NOT_OPENED) {
            ScrollPage(padding) {
                TcpayNeedOpenCard(
                    onOpenWallet = onOpenWallet,
                    onRetry = { loading = true; loadFailure = null; reloadTick++ }
                )
            }
            return@DetailScaffold
        }
        val receiver = peer
        if (receiver == null || balance == null) {
            // §106: a bounded Box, not ScrollPage — EmptyState
            // scrolls itself, and a scrollable measured with an
            // infinite height throws on the first frame.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                EmptyState(
                    icon = Icons.Filled.SwapHoriz,
                    title = stringResource(R.string.tcpay_transfer_load_failed),
                    subtitle = stringResource(
                        tcpayFailureText(loadFailure ?: TcpayRepository.Failure.UNKNOWN)
                    ),
                    buttonText = stringResource(R.string.common_retry),
                    onButton = { loading = true; loadFailure = null; reloadTick++ }
                )
            }
            return@DetailScaffold
        }
        ScrollPage(padding) {
            // The receiver, fixed (§85.2): no changing it mid-send.
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AvatarBlock(
                        displayName = receiver.shownName,
                        username = receiver.username,
                        size = 56,
                        avatarPath = receiver.avatarPath,
                        localAvatarFile = null
                    )
                    Column(modifier = Modifier.padding(start = 12.dp)) {
                        Text(
                            receiver.shownName,
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            stringResource(
                                R.string.me_tchatid_line, receiver.shownTChatId
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            OutlinedTextField(
                value = amountText,
                onValueChange = { text ->
                    amountText = text.filter { it.isDigit() }.take(9)
                },
                label = { Text(stringResource(R.string.tcpay_amount_label)) },
                placeholder = { Text(stringResource(R.string.tcpay_amount_hint)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                stringResource(R.string.tcpay_balance_now, balance!!),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (shortfall > 0L) {
                Text(
                    stringResource(R.string.tcpay_shortfall, shortfall),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
                Text(
                    stringResource(R.string.tcpay_shortfall_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            OutlinedTextField(
                value = noteText,
                onValueChange = { text ->
                    noteText = text.take(TcpayLogic.NOTE_MAX)
                },
                label = { Text(stringResource(R.string.tcpay_note_label)) },
                placeholder = { Text(stringResource(R.string.tcpay_note_hint)) },
                singleLine = true,
                supportingText = {
                    Text(
                        stringResource(
                            R.string.tcpay_note_count,
                            noteText.length, TcpayLogic.NOTE_MAX
                        )
                    )
                },
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                stringResource(R.string.tcpay_expiry_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (cardFailed != null) {
                // §85.2: the money already moved; only the card is
                // missing. Say so plainly and offer one retry that
                // sends only the card.
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            stringResource(R.string.tcpay_card_send_failed),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Button(
                            onClick = {
                                val created = cardFailed ?: return@Button
                                scope.launch {
                                    cardRetrying = true
                                    val ok = app.chat.sendTransfer(
                                        peerId, created.transferId,
                                        cardFailedAmount ?: amount ?: 0L,
                                        note.ifBlank { null }
                                    )
                                    cardRetrying = false
                                    if (ok) {
                                        cardFailed = null
                                        cardFailedAmount = null
                                        onSent()
                                    }
                                }
                            },
                            enabled = !cardRetrying,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (cardRetrying) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp
                                )
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(stringResource(R.string.tcpay_retry_card))
                        }
                    }
                }
            } else {
                Button(
                    onClick = { showConfirm = true },
                    enabled = amount != null &&
                        TcpayLogic.checkAmount(amount, balance) == TcpayLogic.AmountCheck.OK &&
                        !sending,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (sending) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(stringResource(R.string.tcpay_confirm_send))
                }
            }
            if (sendError != null) {
                Text(
                    stringResource(tcpayFailureText(sendError!!)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
            Text(
                stringResource(R.string.tcpay_transfer_boundary),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    if (showConfirm && amount != null && peer != null) {
        AlertDialog(
            onDismissRequest = { if (!sending) showConfirm = false },
            title = {
                Text(stringResource(R.string.tcpay_confirm_title))
            },
            text = {
                Text(
                    stringResource(
                        R.string.tcpay_confirm_body,
                        amount!!, peer!!.shownName
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch {
                            sending = true
                            sendError = null
                            when (val result = app.tcpay.sendTransfer(
                                peerId, amount!!, note.ifBlank { null }
                            )) {
                                is TcpayRepository.Outcome.Ok -> {
                                    val created = result.value
                                    val cardOk = app.chat.sendTransfer(
                                        peerId, created.transferId,
                                        amount!!, note.ifBlank { null }
                                    )
                                    sending = false
                                    showConfirm = false
                                    if (cardOk) {
                                        onSent()
                                    } else {
                                        cardFailed = created
                                        cardFailedAmount = amount!!
                                    }
                                }
                                is TcpayRepository.Outcome.Failed -> {
                                    sending = false
                                    showConfirm = false
                                    sendError = result.failure
                                }
                                TcpayRepository.Outcome.NotConfigured -> {
                                    sending = false
                                    showConfirm = false
                                    sendError = TcpayRepository.Failure.UNKNOWN
                                }
                            }
                        }
                    },
                    enabled = !sending
                ) {
                    Text(stringResource(R.string.tcpay_confirm_yes))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showConfirm = false },
                    enabled = !sending
                ) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
}

/**
 * My TCPay receive code (§85.4): the white card with the avatar,
 * the nickname, the TChatID and the big QR with viewfinder
 * corners — the reference's rhythm, our own white card (the
 * reference's yellow background is WeChat's, not ours). A friend
 * scanning it lands on the transfer-to-me page; the code itself
 * is only the plumbing.
 */
@Composable
fun TcpayReceiveCodeScreen(
    app: TuxunChatApp,
    profile: Profile,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var saveResult by remember { mutableStateOf<Boolean?>(null) }
    val payloadId = QrContent.friendCodeId(profile.tchatId, profile.username)
    val qrBitmap = remember(payloadId) {
        QrBitmap.encode(TcpayQrContent.build(payloadId), 720)
    }

    DetailScaffold(
        title = stringResource(R.string.tcpay_receive_code_title),
        onBack = onBack
    ) { padding ->
        ScrollPage(padding) {
            Card(
                shape = RoundedCornerShape(28.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        AvatarBlock(
                            displayName = profile.shownName,
                            username = profile.username,
                            size = 56,
                            avatarPath = profile.avatarPath,
                            localAvatarFile = if (profile.avatarPath == null) {
                                app.localAvatarFile()
                            } else {
                                null
                            }
                        )
                        Column(modifier = Modifier.padding(start = 12.dp)) {
                            Text(
                                profile.shownName,
                                style = MaterialTheme.typography.titleLarge
                            )
                            Text(
                                stringResource(
                                    R.string.me_tchatid_line, profile.shownTChatId
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    TcpayQrWithCorners(qrBitmap)
                    Text(
                        stringResource(R.string.tcpay_receive_code_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    OutlinedButton(
                        onClick = {
                            val bitmap = qrBitmap ?: return@OutlinedButton
                            scope.launch {
                                saveResult = QrSave.saveBitmap(
                                    context, bitmap, "tuxunchat-tcpay"
                                )
                            }
                        },
                        enabled = qrBitmap != null,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.tcpay_save_code))
                    }
                    if (saveResult == true) {
                        Text(
                            stringResource(R.string.qr_saved),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else if (saveResult == false) {
                        Text(
                            stringResource(R.string.qr_save_failed),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
            Text(
                stringResource(R.string.tcpay_receive_code_boundary),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/** The QR with viewfinder corners (the MyQrScreen pattern, reused for the receive code). */
@Composable
private fun TcpayQrWithCorners(bitmap: android.graphics.Bitmap?) {
    val corner = MaterialTheme.colorScheme.primary
    Box(
        modifier = Modifier
            .size(248.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White)
            .padding(10.dp),
        contentAlignment = Alignment.Center
    ) {
        if (bitmap != null) {
            androidx.compose.foundation.Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = stringResource(R.string.qr_image_desc),
                modifier = Modifier.fillMaxSize()
            )
        }
        androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxSize()) {
            val len = 28.dp.toPx()
            val stroke = 4.dp.toPx()
            val c = corner
            fun cornerLines(x0: Float, y0: Float, dx: Float, dy: Float) {
                drawLine(
                    c, androidx.compose.ui.geometry.Offset(x0, y0),
                    androidx.compose.ui.geometry.Offset(x0 + dx * len, y0),
                    strokeWidth = stroke
                )
                drawLine(
                    c, androidx.compose.ui.geometry.Offset(x0, y0),
                    androidx.compose.ui.geometry.Offset(x0, y0 + dy * len),
                    strokeWidth = stroke
                )
            }
            cornerLines(0f, 0f, 1f, 1f)
            cornerLines(size.width, 0f, -1f, 1f)
            cornerLines(0f, size.height, 1f, -1f)
            cornerLines(size.width, size.height, -1f, -1f)
        }
    }
}
