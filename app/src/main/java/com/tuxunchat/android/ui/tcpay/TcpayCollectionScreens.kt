package com.tuxunchat.android.ui.tcpay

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.data.TcpayLogic
import com.tuxunchat.android.data.TcpayRepository
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.ScrollPage
import kotlinx.coroutines.launch

/**
 * The group-collection card in a group chat (§121.9): a centred
 * card with the group mark, the title, the per-person amount and
 * the paid count. Tapping opens the detail page; the card itself
 * never pays. Inert in the long-press menu like the packet card:
 * the card is the payment credential.
 */
@Composable
fun CollectionCard(
    title: String,
    amountEach: Long,
    paidCount: Int,
    memberCount: Int,
    status: String,
    onOpen: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer
            ),
            modifier = Modifier
                .fillMaxWidth(0.86f)
                .clickable(onClick = onOpen)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Filled.Groups,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            title.ifBlank {
                                stringResource(R.string.tcpay_collect_title)
                            },
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            stringResource(
                                R.string.tcpay_collect_paid_count,
                                paidCount, memberCount
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    Text(
                        "$amountEach ${stringResource(R.string.tcpay_coins_unit)}",
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                if (status == "closed") {
                    Text(
                        stringResource(R.string.tcpay_collect_closed),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
            }
        }
    }
}

/**
 * Start a group collection (§121.9): title + per-person amount.
 * The money goes straight to the organiser's wallet and expires
 * in 7 days; paid money is not refunded — the page says so
 * plainly before anything is sent.
 */
@Composable
fun TcpayCollectionCreateScreen(
    app: TuxunChatApp,
    groupId: String,
    groupName: String,
    memberCount: Int,
    onBack: () -> Unit,
    onSent: () -> Unit,
    onOpenWallet: () -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    var balance by remember { mutableStateOf<Long?>(null) }
    var loading by remember { mutableStateOf(true) }
    var loadFailure by remember { mutableStateOf<TcpayRepository.Failure?>(null) }
    var titleText by remember { mutableStateOf("") }
    var amountText by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    var createError by remember { mutableStateOf<TcpayRepository.Failure?>(null) }
    var cardFailed by remember { mutableStateOf<TcpayRepository.CollectionCreated?>(null) }
    // §132.1 F2: the title + amount the collection was created
    // with — the card retry must send these, never the live form
    // fields (they stay editable above the retry card; the user
    // can change the title or clear the amount after the card
    // fails, and the retry would then disagree with the server
    // row). The transfer/packet pages fixed this same class with
    // snapshots in §88 F-T5; this page never got one.
    var cardFailedTitle by remember { mutableStateOf("") }
    var cardFailedAmount by remember { mutableStateOf(0L) }
    var cardRetrying by remember { mutableStateOf(false) }
    var reloadTick by remember { mutableStateOf(0) }

    val amount = TcpayLogic.parseAmountInput(amountText)
    val title = titleText.trim()
    val valid = TcpayLogic.isValidCollectionTitle(title) &&
        amount != null && TcpayLogic.isValidCollectionAmount(amount)

    LaunchedEffect(groupId, reloadTick) {
        scope.launch {
            when (val wallet = app.tcpay.loadWalletEnsuringWelcome()) {
                is TcpayRepository.Outcome.Ok -> {
                    balance = wallet.value?.balance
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
        title = stringResource(R.string.tcpay_collect_create_title),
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
        if (loadFailure == TcpayRepository.Failure.RPC_MISSING) {
            ScrollPage(padding) {
                TcpayServerPendingCard(
                    onRetry = { loading = true; loadFailure = null; reloadTick++ }
                )
            }
            return@DetailScaffold
        }
        if (loadFailure == TcpayRepository.Failure.NOT_OPENED) {
            ScrollPage(padding) {
                TcpayNeedOpenCard(
                    onOpenWallet = onOpenWallet,
                    onRetry = { loading = true; loadFailure = null; reloadTick++ }
                )
            }
            return@DetailScaffold
        }
        if (balance == null) {
            ScrollPage(padding) {
                Text(
                    stringResource(
                        tcpayFailureText(loadFailure ?: TcpayRepository.Failure.UNKNOWN)
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
            return@DetailScaffold
        }
        ScrollPage(padding) {
            Text(
                groupName,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                stringResource(
                    R.string.tcpay_packet_group_members, memberCount
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = titleText,
                onValueChange = { titleText = it.take(40) },
                label = { Text(stringResource(R.string.tcpay_collect_title_hint)) },
                singleLine = true,
                supportingText = {
                    Text("${titleText.length}/40")
                },
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = amountText,
                onValueChange = { text ->
                    amountText = text.filter { it.isDigit() }.take(9)
                },
                label = { Text(stringResource(R.string.tcpay_collect_amount_hint)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                stringResource(R.string.tcpay_collect_note),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (cardFailed != null) {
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
                                    val ok = app.groups.sendCollection(
                                        groupId, created.collectionId,
                                        cardFailedTitle, cardFailedAmount
                                    )
                                    cardRetrying = false
                                    if (ok) {
                                        cardFailed = null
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
                    onClick = {
                        scope.launch {
                            creating = true
                            createError = null
                            when (val result = app.tcpay.createCollection(
                                groupId, title, amount!!
                            )) {
                                is TcpayRepository.Outcome.Ok -> {
                                    val created = result.value
                                    val cardOk = app.groups.sendCollection(
                                        groupId, created.collectionId,
                                        title, amount!!
                                    )
                                    creating = false
                                    if (cardOk) {
                                        onSent()
                                    } else {
                                        // §132.1 F2: snapshot the
                                        // debited values with the
                                        // failed card, so the retry
                                        // above can never read the
                                        // live fields.
                                        cardFailedTitle = title
                                        cardFailedAmount = amount!!
                                        cardFailed = created
                                    }
                                }
                                is TcpayRepository.Outcome.Failed -> {
                                    creating = false
                                    createError = result.failure
                                }
                                TcpayRepository.Outcome.NotConfigured -> {
                                    creating = false
                                    createError = TcpayRepository.Failure.UNKNOWN
                                }
                            }
                        }
                    },
                    enabled = valid && !creating,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (creating) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(stringResource(R.string.tcpay_collect_create_button))
                }
            }
            if (createError != null) {
                Text(
                    stringResource(tcpayFailureText(createError!!)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

/**
 * One collection's detail (§121.9): title, per-person amount,
 * paid count, expiry countdown, who paid, and the pay button.
 * Paying goes through the confirm page (amount + organiser +
 * title) with the PIN — the same shape as transfers.
 */
@Composable
fun TcpayCollectionDetailScreen(
    app: TuxunChatApp,
    collectionId: String,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var detail by remember {
        mutableStateOf<TcpayRepository.CollectionDetail?>(null)
    }
    var loading by remember { mutableStateOf(true) }
    var loadFailure by remember { mutableStateOf<TcpayRepository.Failure?>(null) }
    var showConfirm by remember { mutableStateOf(false) }
    var paying by remember { mutableStateOf(false) }
    var payError by remember { mutableStateOf<TcpayRepository.Failure?>(null) }
    var paid by remember { mutableStateOf(false) }
    var names by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var creatorName by remember { mutableStateOf<String?>(null) }
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }

    fun load() {
        scope.launch {
            loading = true
            loadFailure = null
            when (val result = app.tcpay.collectionDetail(collectionId)) {
                is TcpayRepository.Outcome.Ok -> {
                    detail = result.value
                    val found = result.value
                    if (found != null) {
                        val ids = (found.payers.map { it.payerId } + found.creatorId)
                            .distinct()
                        if (ids.isNotEmpty()) {
                            when (val profiles = app.friends.loadProfiles(ids)) {
                                is RepoOutcome.Ok -> {
                                    names = ids.mapNotNull { id ->
                                        profiles.value[id]?.let { id to it.shownName }
                                    }.toMap()
                                    creatorName = profiles.value[found.creatorId]?.shownName
                                }
                                else -> Unit
                            }
                        }
                    }
                }
                is TcpayRepository.Outcome.Failed -> loadFailure = result.failure
                TcpayRepository.Outcome.NotConfigured ->
                    loadFailure = TcpayRepository.Failure.UNKNOWN
            }
            loading = false
        }
    }

    LaunchedEffect(collectionId) { load() }

    val current = detail
    val myId = app.chat.myId()
    val iPaid = current?.payers?.any { it.payerId == myId } == true
    val active = current != null && current.status == "active" &&
        current.expiresAtMs > nowMs
    if (active) {
        LaunchedEffect(Unit) {
            while (true) {
                kotlinx.coroutines.delay(30_000)
                nowMs = System.currentTimeMillis()
            }
        }
    }

    DetailScaffold(
        title = stringResource(
            if (showConfirm) {
                R.string.tcpay_confirm_send_title
            } else {
                R.string.tcpay_collect_title
            }
        ),
        onBack = {
            if (showConfirm && !paying) showConfirm = false else onBack()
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
        if (loadFailure == TcpayRepository.Failure.RPC_MISSING) {
            ScrollPage(padding) {
                TcpayServerPendingCard(onRetry = { load() })
            }
            return@DetailScaffold
        }
        if (current == null) {
            ScrollPage(padding) {
                Text(
                    stringResource(
                        tcpayFailureText(loadFailure ?: TcpayRepository.Failure.UNKNOWN)
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
            return@DetailScaffold
        }
        if (showConfirm) {
            ScrollPage(padding) {
                TcpayConfirmContent(
                    app = app,
                    counterpartyName = creatorName
                        ?: stringResource(R.string.tcpay_packet_unknown_person),
                    amount = current.amountEach,
                    note = current.title,
                    blessing = null,
                    showReturnLine = false,
                    onSend = { pin ->
                        scope.launch {
                            paying = true
                            payError = null
                            when (val result = app.tcpay.payCollection(collectionId, pin)) {
                                is TcpayRepository.Outcome.Ok -> {
                                    paying = false
                                    showConfirm = false
                                    paid = true
                                    load()
                                }
                                is TcpayRepository.Outcome.Failed -> {
                                    paying = false
                                    payError = result.failure
                                }
                                TcpayRepository.Outcome.NotConfigured -> {
                                    paying = false
                                    payError = TcpayRepository.Failure.UNKNOWN
                                }
                            }
                        }
                    },
                    sending = paying,
                    sendError = payError
                )
            }
            return@DetailScaffold
        }
        ScrollPage(padding) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        current.title,
                        style = MaterialTheme.typography.titleLarge
                    )
                    Text(
                        stringResource(
                            R.string.tcpay_collect_paid_count,
                            current.paidCount, current.memberCount
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "${
                            current.amountEach
                        } ${stringResource(R.string.tcpay_coins_unit)}",
                        style = MaterialTheme.typography.displaySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    val expired = current.expiresAtMs <= nowMs
                    Text(
                        if (current.status == "closed" || expired) {
                            stringResource(R.string.tcpay_collect_closed)
                        } else {
                            TcpayLogic.countdownText(
                                current.expiresAtMs, nowMs,
                                stringResource(R.string.tcpay_collect_expired),
                                stringResource(R.string.tcpay_countdown_hour),
                                stringResource(R.string.tcpay_countdown_minute),
                                stringResource(R.string.tcpay_countdown_second)
                            )
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (TcpayLogic.isExpiringSoon(current.expiresAtMs, nowMs)) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                    if (creatorName != null) {
                        Text(
                            creatorName!!,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            if (paid || iPaid) {
                Text(
                    stringResource(R.string.tcpay_collect_paid),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            } else if (active) {
                Button(
                    onClick = { showConfirm = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        stringResource(
                            R.string.tcpay_collect_pay_button, current.amountEach
                        )
                    )
                }
            }
            if (payError != null) {
                Text(
                    stringResource(tcpayFailureText(payError!!)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
            Text(
                stringResource(R.string.tcpay_collect_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (current.payers.isNotEmpty()) {
                Text(
                    stringResource(R.string.tcpay_collect_paid_count,
                        current.paidCount, current.memberCount),
                    style = MaterialTheme.typography.titleSmall
                )
                for (payer in current.payers) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        AvatarBlock(
                            displayName = names[payer.payerId] ?: "",
                            username = "",
                            size = 40,
                            avatarPath = null,
                            localAvatarFile = null
                        )
                        Column(modifier = Modifier.padding(start = 12.dp)) {
                            Text(
                                names[payer.payerId]
                                    ?: stringResource(
                                        R.string.tcpay_packet_unknown_person
                                    ),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                TcpayLogic.formatExportDate(
                                    java.time.Instant.ofEpochMilli(payer.paidAtMs)
                                        .toString()
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        Text(
                            "${payer.amount} ${stringResource(R.string.tcpay_coins_unit)}",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
        }
    }
}
