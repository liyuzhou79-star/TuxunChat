package com.tuxunchat.android.ui.tcpay

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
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
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import androidx.compose.ui.draw.scale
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
import com.tuxunchat.android.data.TcpayCheckinReminder
import com.tuxunchat.android.data.TcpayLogic
import com.tuxunchat.android.data.TcpayRepository
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.ui.common.ScrollPage
import com.tuxunchat.android.util.HapticLevel
import com.tuxunchat.android.util.QrBitmap
import com.tuxunchat.android.util.QrContent
import com.tuxunchat.android.util.QrSave
import com.tuxunchat.android.util.SafeLaunch
import com.tuxunchat.android.util.SecureWindowFlag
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
    onOpenReceiveCode: () -> Unit,
    // §121: the wallet's new entries + the appreciation records
    // entry, which lands here pre-filtered to appreciation.
    initialFilter: TcpayLogic.LedgerFilter = TcpayLogic.LedgerFilter.ALL,
    onOpenPin: () -> Unit = {},
    onOpenStats: () -> Unit = {},
    onOpenCosmetics: () -> Unit = {},
    onOpenAppreciateQr: () -> Unit = {},
    // §167.4: the wallet's scan-to-pay entry — lands on the scan
    // page, which also reads order codes.
    onOpenScanPay: () -> Unit = {},
    onOpenChat: (String) -> Unit = {},
    onOpenGroup: (String) -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    var ui by remember { mutableStateOf<TcpayWalletUi>(TcpayWalletUi.Loading) }
    var refreshing by remember { mutableStateOf(false) }
    var showPicker by remember { mutableStateOf(false) }
    var detailRow by remember {
        mutableStateOf<com.tuxunchat.android.data.TcpayLedgerRow?>(null)
    }
    // §121.4: the ledger filter — client-side over the loaded
    // rows, so the count under the chips says what it is.
    var filter by remember { mutableStateOf(initialFilter) }
    // §121.3: balance hidden per account (eye toggle).
    val balanceHidden by app.settings.tcpayBalanceHidden.collectAsState(initial = false)
    // §121.14: the daily check-in reminder toggle (per account).
    val reminderOn by app.settings.tcpayCheckinReminder.collectAsState(initial = false)
    // §121.15: pending incoming + outgoing (best effort — a
    // failure hides the card, it never fails the page).
    var pending by remember {
        mutableStateOf<TcpayRepository.PendingIncoming?>(null)
    }
    // §121.7: the balance pulse — bumped after a claim or a
    // check-in lands, the card springs once and settles.
    var pulseKey by remember { mutableStateOf(0) }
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

    // §95.4: exports exactly the rows handed in — the header says
    // the count, so the text never claims to be the whole
    // statement. §121.4: the caller hands in the filtered list,
    // so the export follows the active filter.
    fun exportLedger(rows: List<com.tuxunchat.android.data.TcpayLedgerRow>) {
        if (ui !is TcpayWalletUi.Ready) return
        if (exporting || rows.isEmpty()) return
        scope.launch {
            exporting = true
            val names = resolveCounterpartyNames(rows)
            val lines = rows.map { row ->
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
                    R.string.tcpay_export_header, rows.size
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

    // §121.15: pending incoming + outgoing — best effort, beside
    // the ledger; a failure hides the card, never the page.
    suspend fun loadPending() {
        when (val result = app.tcpay.pendingIncoming()) {
            is TcpayRepository.Outcome.Ok -> pending = result.value
            else -> pending = null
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
            val pendingJob = launch { loadPending() }
            val ledger = ledgerDeferred.await()
            checkinJob.join()
            pendingJob.join()
            ledger
        }
    }

    // §88 F-T2: the loading body is a suspend function — the
    // pull-to-refresh handler awaits it, so the spinner spins
    // through the whole load instead of stopping the instant the
    // launch returns.
    suspend fun loadSuspend() {
        when (val wallet = app.tcpay.loadWalletEnsuringWelcome()) {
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
                // §121.4: the filter applies to the loaded rows
                // only — the chips, the chart, the months and the
                // export all read the filtered list, never the raw
                // one, so the counts always agree with the rows.
                val filtered = remember(current.ledger, filter) {
                    TcpayLogic.filterLedgerRows(current.ledger, filter)
                }
                val summaries = remember(filtered) {
                    TcpayLogic.monthlySummaries(filtered)
                }
                val rowsByMonth = remember(filtered) {
                    filtered.groupBy {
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
                                hidden = balanceHidden,
                                onToggleHidden = {
                                    scope.launch {
                                        app.settings.setTcpayBalanceHidden(!balanceHidden)
                                    }
                                },
                                pulseKey = pulseKey,
                                onTransfer = { showPicker = true },
                                onReceiveCode = onOpenReceiveCode
                            )
                        }
                        item(key = "checkin") {
                            TcpayCheckinCard(
                                ui = checkinUi,
                                claiming = claiming,
                                error = checkinError,
                                reminderOn = reminderOn,
                                onToggleReminder = { on ->
                                    scope.launch {
                                        app.settings.setTcpayCheckinReminder(on)
                                        val ctx = context
                                        if (on) {
                                            TcpayCheckinReminder.schedule(ctx)
                                        } else {
                                            TcpayCheckinReminder.cancel(ctx)
                                        }
                                    }
                                },
                                onClaim = {
                                    scope.launch {
                                        claiming = true
                                        checkinError = null
                                        when (val claimed = app.tcpay.claimCheckin()) {
                                            is TcpayRepository.Outcome.Ok -> {
                                                // §121.7: the balance
                                                // springs once and
                                                // the phone taps
                                                // once, right after
                                                // the coins land.
                                                pulseKey++
                                                app.haptics.perform(HapticLevel.L2)
                                                loadSuspend()
                                            }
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
                        item(key = "entries") {
                            TcpayWalletEntries(
                                onOpenPin = onOpenPin,
                                onOpenStats = onOpenStats,
                                onOpenCosmetics = onOpenCosmetics,
                                onOpenAppreciateQr = onOpenAppreciateQr,
                                onOpenScanPay = onOpenScanPay
                            )
                        }
                        // §121.15: pending incoming + outgoing —
                        // hidden when both lists are empty.
                        val pendingNow = pending
                        if (pendingNow != null &&
                            (pendingNow.incoming.isNotEmpty() ||
                                pendingNow.outgoing.isNotEmpty())
                        ) {
                            item(key = "pending") {
                                TcpayPendingCard(
                                    pending = pendingNow,
                                    onOpenChat = onOpenChat,
                                    onOpenGroup = onOpenGroup
                                )
                            }
                        }
                        if (current.ledger.isEmpty()) {
                            item(key = "ledger-empty") {
                                TcpayLedgerEmptyCard()
                            }
                        } else {
                            // §121.5: the monthly chart — last 6
                            // months, income vs expense, from the
                            // loaded rows only (the caption says so).
                            // §132.1 F1: the chart reads the
                            // FILTERED list like the months and the
                            // export do — it used to take the raw
                            // ledger, so an active type filter left
                            // the chart showing the filtered-out
                            // side as well.
                            item(key = "chart") {
                                TcpayMonthChartCard(rows = filtered)
                            }
                            // §121.4: the type filter chips.
                            item(key = "filters") {
                                TcpayLedgerFilterRow(
                                    filter = filter,
                                    onFilter = { filter = it },
                                    loadedCount = filtered.size
                                )
                            }
                            // §95.4: export — only the rows already
                            // loaded, with the scope said plainly
                            // under the button. §121.4: the export
                            // follows the active filter.
                            item(key = "export") {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { exportLedger(filtered) },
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
        // §121.1/§121.10/§121.9/§121.17: the v27–v29 verdicts.
        TcpayRepository.Failure.WRONG_PIN -> R.string.tcpay_error_wrong_pin
        TcpayRepository.Failure.PIN_LOCKED -> R.string.tcpay_error_pin_locked
        TcpayRepository.Failure.WRONG_PACKET_PASSWORD ->
            R.string.tcpay_error_wrong_packet_password
        TcpayRepository.Failure.FRESH_LOGIN -> R.string.tcpay_error_fresh_login
        TcpayRepository.Failure.ALREADY_DONE -> R.string.tcpay_error_already_done
        // §167.1: the order verdicts.
        TcpayRepository.Failure.ORDER_NOT_FOUND -> R.string.tcpay_error_order_not_found
        TcpayRepository.Failure.ORDER_EXPIRED -> R.string.tcpay_error_order_expired
        TcpayRepository.Failure.ORDER_PAID -> R.string.tcpay_error_order_paid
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
    reminderOn: Boolean,
    onToggleReminder: (Boolean) -> Unit,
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
                    // §121.13: the streak — counted by the server,
                    // never the local clock. The number counts up
                    // to the streak (a small spring in the card).
                    if (ui.status.streakDays > 0) {
                        val streakAnimated by animateIntAsState(
                            targetValue = ui.status.streakDays,
                            label = "tcpay-streak"
                        )
                        Text(
                            stringResource(
                                R.string.tcpay_checkin_streak, streakAnimated
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    if (!ui.status.checkedIn && ui.status.bonus > 0L) {
                        Text(
                            stringResource(
                                R.string.tcpay_checkin_bonus_today, ui.status.bonus
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    if (ui.status.checkedIn) {
                        Text(
                            stringResource(
                                R.string.tcpay_checkin_claimed,
                                ui.status.amount ?: TcpayLogic.CHECKIN_AMOUNT
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (ui.status.bonus > 0L) {
                            Text(
                                stringResource(
                                    R.string.tcpay_checkin_bonus_got, ui.status.bonus
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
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
                    // §121.14: the daily 20:00 reminder toggle —
                    // off by default, per account. The alarm does
                    // not check the server; the copy says "还没签
                    // 到的话" so it never claims what it cannot know.
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            stringResource(R.string.tcpay_checkin_reminder),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = reminderOn,
                            onCheckedChange = onToggleReminder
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
    hidden: Boolean,
    onToggleHidden: () -> Unit,
    pulseKey: Int,
    onTransfer: () -> Unit,
    onReceiveCode: () -> Unit
) {
    val animated by animateIntAsState(
        targetValue = balance.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
        label = "tcpay-balance"
    )
    // §121.7: the spring pulse after a claim or a check-in lands —
    // the card grows a little and settles back.
    val scale = remember { Animatable(1f) }
    LaunchedEffect(pulseKey) {
        if (pulseKey > 0) {
            scale.animateTo(
                1.06f,
                spring(dampingRatio = 0.4f, stiffness = 300f)
            )
            scale.animateTo(
                1f,
                spring(dampingRatio = 0.6f, stiffness = 300f)
            )
        }
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .padding(20.dp)
                .scale(scale.value),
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Text(
                    stringResource(R.string.tcpay_balance_label),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                IconButton(onClick = onToggleHidden) {
                    Icon(
                        if (hidden) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                        contentDescription = stringResource(
                            if (hidden) {
                                R.string.tcpay_balance_show
                            } else {
                                R.string.tcpay_balance_hide
                            }
                        ),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.Center
            ) {
                Text(
                    // §121.3: hidden means four stars, never the
                    // real number — the ledger rows stay visible,
                    // only the balance hides.
                    if (hidden) {
                        stringResource(R.string.tcpay_balance_hidden)
                    } else {
                        animated.toString()
                    },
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

/** The wallet's new entries (§121): PIN, packet stats, cosmetics, my appreciation code. §167.4 adds the scan-to-pay row. */
@Composable
private fun TcpayWalletEntries(
    onOpenPin: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenCosmetics: () -> Unit,
    onOpenAppreciateQr: () -> Unit,
    onOpenScanPay: () -> Unit = {}
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        OutlinedButton(
            onClick = onOpenPin,
            modifier = Modifier.weight(1f)
        ) {
            Text(stringResource(R.string.tcpay_wallet_pin_entry))
        }
        OutlinedButton(
            onClick = onOpenStats,
            modifier = Modifier.weight(1f)
        ) {
            Text(stringResource(R.string.tcpay_wallet_stats_entry))
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        OutlinedButton(
            onClick = onOpenCosmetics,
            modifier = Modifier.weight(1f)
        ) {
            Text(stringResource(R.string.tcpay_wallet_cosmetics_entry))
        }
        OutlinedButton(
            onClick = onOpenAppreciateQr,
            modifier = Modifier.weight(1f)
        ) {
            Text(stringResource(R.string.tcpay_wallet_appreciate_entry))
        }
    }
    OutlinedButton(
        onClick = onOpenScanPay,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(stringResource(R.string.tcpay_wallet_scan_pay_entry))
    }
}

/**
 * The pending card (§121.15): rows with a countdown ("快过期了"
 * under two hours), tap to jump to the chat or group. Hidden when
 * both lists are empty — the caller checks that, not this card.
 */
@Composable
private fun TcpayPendingCard(
    pending: TcpayRepository.PendingIncoming,
    onOpenChat: (String) -> Unit,
    onOpenGroup: (String) -> Unit
) {
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(30_000)
            nowMs = System.currentTimeMillis()
        }
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                stringResource(R.string.tcpay_pending_title),
                style = MaterialTheme.typography.titleMedium
            )
            if (pending.incoming.isNotEmpty()) {
                Text(
                    stringResource(R.string.tcpay_pending_incoming),
                    style = MaterialTheme.typography.titleSmall
                )
                for (item in pending.incoming) {
                    TcpayPendingRow(
                        item = item,
                        nowMs = nowMs,
                        onClick = {
                            if (item.groupId != null) {
                                onOpenGroup(item.groupId)
                            } else if (item.peerId != null) {
                                onOpenChat(item.peerId)
                            }
                        }
                    )
                }
            }
            if (pending.outgoing.isNotEmpty()) {
                Text(
                    stringResource(R.string.tcpay_pending_outgoing),
                    style = MaterialTheme.typography.titleSmall
                )
                for (item in pending.outgoing) {
                    TcpayPendingRow(
                        item = item,
                        nowMs = nowMs,
                        onClick = {
                            if (item.groupId != null) {
                                onOpenGroup(item.groupId)
                            } else if (item.peerId != null) {
                                onOpenChat(item.peerId)
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun TcpayPendingRow(
    item: TcpayRepository.PendingItem,
    nowMs: Long,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                stringResource(
                    when (item.kind) {
                        "packet" -> R.string.tcpay_pending_packet
                        "collection" -> R.string.tcpay_pending_collection
                        else -> R.string.tcpay_pending_transfer
                    }
                ),
                style = MaterialTheme.typography.bodyMedium
            )
            if (!item.note.isNullOrBlank()) {
                Text(
                    item.note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                "${item.amount} ${stringResource(R.string.tcpay_coins_unit)}",
                style = MaterialTheme.typography.bodyMedium
            )
            Text(
                TcpayLogic.countdownText(
                    item.expiresAtMs, nowMs,
                    stringResource(R.string.tcpay_collect_expired),
                    stringResource(R.string.tcpay_countdown_hour),
                    stringResource(R.string.tcpay_countdown_minute),
                    stringResource(R.string.tcpay_countdown_second)
                ),
                style = MaterialTheme.typography.bodySmall,
                color = if (TcpayLogic.isExpiringSoon(item.expiresAtMs, nowMs)) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
            if (TcpayLogic.isExpiringSoon(item.expiresAtMs, nowMs)) {
                Text(
                    stringResource(R.string.tcpay_pending_expiring),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

/** The ledger filter chips (§121.4): client-side over the loaded rows. */
@Composable
private fun TcpayLedgerFilterRow(
    filter: TcpayLogic.LedgerFilter,
    onFilter: (TcpayLogic.LedgerFilter) -> Unit,
    loadedCount: Int
) {
    val options = listOf(
        TcpayLogic.LedgerFilter.ALL to R.string.tcpay_filter_all,
        TcpayLogic.LedgerFilter.INCOME to R.string.tcpay_filter_income,
        TcpayLogic.LedgerFilter.OUTCOME to R.string.tcpay_filter_outcome,
        TcpayLogic.LedgerFilter.TRANSFER to R.string.tcpay_filter_transfer,
        TcpayLogic.LedgerFilter.PACKET to R.string.tcpay_filter_packet,
        TcpayLogic.LedgerFilter.GIFT to R.string.tcpay_filter_gift,
        TcpayLogic.LedgerFilter.CHECKIN to R.string.tcpay_filter_checkin,
        TcpayLogic.LedgerFilter.APPRECIATION to R.string.tcpay_filter_appreciation,
        TcpayLogic.LedgerFilter.REFUND to R.string.tcpay_filter_refund
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // A FlowRow wraps — nine chips in one Row would push the
        // last ones off-screen (the recurring overflow bug).
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            for ((option, label) in options) {
                FilterChip(
                    selected = filter == option,
                    onClick = { onFilter(option) },
                    label = { Text(stringResource(label)) }
                )
            }
        }
        Text(
            stringResource(R.string.tcpay_filter_loaded, loadedCount),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * The monthly chart (§121.5): the last 6 months as paired bars —
 * income in the theme's primary, expense in the error colour.
 * The geometry is pure ([TcpayLogic.monthChartBars]); this only
 * draws. The caption says the chart counts loaded rows only.
 */
@Composable
private fun TcpayMonthChartCard(rows: List<com.tuxunchat.android.data.TcpayLedgerRow>) {
    val (bars, maxValue) = remember(rows) {
        TcpayLogic.monthChartBars(rows)
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                stringResource(R.string.tcpay_chart_title),
                style = MaterialTheme.typography.titleMedium
            )
            if (maxValue <= 0L) {
                Text(
                    stringResource(R.string.tcpay_chart_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                val incomeColor = MaterialTheme.colorScheme.primary
                val expenseColor = MaterialTheme.colorScheme.error
                val axisColor = MaterialTheme.colorScheme.onSurfaceVariant
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                ) {
                    val barWidth = size.width / (bars.size * 3f)
                    val gap = barWidth * 0.5f
                    bars.forEachIndexed { index, bar ->
                        val groupX = index * barWidth * 3f
                        val incomeHeight =
                            (bar.income.toFloat() / maxValue) * size.height * 0.8f
                        val expenseHeight =
                            (bar.expense.toFloat() / maxValue) * size.height * 0.8f
                        drawRect(
                            color = incomeColor,
                            topLeft = androidx.compose.ui.geometry.Offset(
                                groupX + gap, size.height * 0.8f - incomeHeight
                            ),
                            size = androidx.compose.ui.geometry.Size(barWidth, incomeHeight)
                        )
                        drawRect(
                            color = expenseColor,
                            topLeft = androidx.compose.ui.geometry.Offset(
                                groupX + gap + barWidth * 1.5f,
                                size.height * 0.8f - expenseHeight
                            ),
                            size = androidx.compose.ui.geometry.Size(barWidth, expenseHeight)
                        )
                        drawLine(
                            color = axisColor,
                            start = androidx.compose.ui.geometry.Offset(
                                0f, size.height * 0.8f
                            ),
                            end = androidx.compose.ui.geometry.Offset(
                                size.width, size.height * 0.8f
                            ),
                            strokeWidth = 1.dp.toPx()
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    for (bar in bars) {
                        Text(
                            TcpayLogic.monthLabel(bar.monthKey),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                            textAlign = TextAlign.Center,
                            maxLines = 1
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .background(incomeColor)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            stringResource(R.string.tcpay_chart_income),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .background(expenseColor)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            stringResource(R.string.tcpay_chart_expense),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            Text(
                stringResource(R.string.tcpay_chart_loaded_only),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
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
        // §121: the v27–v29 kinds — check-in bonus, appreciation
        // both ways, collections both ways, cosmetic spending.
        "checkin_bonus" -> R.string.tcpay_ledger_checkin_bonus
        "appreciation_in" -> R.string.tcpay_ledger_appreciation_in
        "appreciation_out" -> R.string.tcpay_ledger_appreciation_out
        "collect_in" -> R.string.tcpay_ledger_collect_in
        "collect_out" -> R.string.tcpay_ledger_collect_out
        "cosmetic_out" -> R.string.tcpay_ledger_cosmetic_out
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
    onOpenWallet: () -> Unit = {},
    // §121.8: a fixed receive code pre-fills the amount and locks
    // it — the sender cannot change what the code fixed.
    fixedAmount: Long? = null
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

    val amount = fixedAmount ?: TcpayLogic.parseAmountInput(amountText)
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
            when (val wallet = app.tcpay.loadWalletEnsuringWelcome()) {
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
        title = stringResource(
            if (showConfirm) {
                R.string.tcpay_confirm_send_title
            } else {
                R.string.tcpay_transfer_title
            }
        ),
        onBack = {
            if (showConfirm && !sending) showConfirm = false else onBack()
        }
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
        // §121.17: the confirm page — a full page, not a dialog,
        // so going back keeps the filled form. A failed send stays
        // on this page (the PIN can be retried); a success leaves.
        if (showConfirm && amount != null && peer != null) {
            ScrollPage(padding) {
                TcpayConfirmContent(
                    app = app,
                    counterpartyName = peer!!.shownName,
                    amount = amount!!,
                    note = note.ifBlank { null },
                    blessing = null,
                    showReturnLine = true,
                    onSend = { pin ->
                        scope.launch {
                            sending = true
                            sendError = null
                            when (val result = app.tcpay.sendTransfer(
                                peerId, amount!!, note.ifBlank { null }, pin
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
                                    sendError = result.failure
                                }
                                TcpayRepository.Outcome.NotConfigured -> {
                                    sending = false
                                    sendError = TcpayRepository.Failure.UNKNOWN
                                }
                            }
                        }
                    },
                    sending = sending,
                    sendError = sendError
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
                value = fixedAmount?.toString() ?: amountText,
                onValueChange = { text ->
                    amountText = text.filter { it.isDigit() }.take(9)
                },
                label = { Text(stringResource(R.string.tcpay_amount_label)) },
                placeholder = { Text(stringResource(R.string.tcpay_amount_hint)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                enabled = fixedAmount == null,
                modifier = Modifier.fillMaxWidth()
            )
            if (fixedAmount != null) {
                Text(
                    stringResource(R.string.tcpay_receive_fixed_scan),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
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
    // §121.8: the fixed amount — empty means "any amount".
    var fixedAmountText by remember { mutableStateOf("") }
    val payloadId = QrContent.friendCodeId(profile.tchatId, profile.username)
    val fixedAmount = com.tuxunchat.android.data.TcpayLogic.parseAmountInput(
        fixedAmountText
    )?.takeIf { it in 1..1000 }
    val payload = if (fixedAmount != null) {
        TcpayQrContent.buildFixed(payloadId, fixedAmount)
    } else {
        TcpayQrContent.build(payloadId)
    }
    val qrBitmap = remember(payload) {
        QrBitmap.encode(payload, 720)
    }

    // §121.2: the receive-code page is one of the two
    // screenshot-blocked pages (the other is PIN entry).
    DisposableEffect(Unit) {
        SecureWindowFlag.acquire("tcpay-receive-code")
        onDispose { SecureWindowFlag.release("tcpay-receive-code") }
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
                    if (fixedAmount != null) {
                        Text(
                            stringResource(
                                R.string.tcpay_receive_fixed_amount, fixedAmount
                            ),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                            textAlign = TextAlign.Center
                        )
                    }
                    Text(
                        stringResource(R.string.tcpay_receive_code_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    OutlinedTextField(
                        value = fixedAmountText,
                        onValueChange = { text ->
                            fixedAmountText = text.filter { it.isDigit() }.take(9)
                        },
                        label = {
                            Text(stringResource(R.string.tcpay_receive_fixed_title))
                        },
                        placeholder = {
                            Text(stringResource(R.string.tcpay_receive_fixed_hint))
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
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
