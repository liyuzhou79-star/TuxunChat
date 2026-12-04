package com.tuxunchat.android.ui.tcpay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.data.TcpayLogic
import com.tuxunchat.android.data.TcpayRepository
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.ScrollPage
import com.tuxunchat.android.util.AppreciateQrContent
import com.tuxunchat.android.util.QrBitmap
import com.tuxunchat.android.util.QrSave
import kotlinx.coroutines.launch

/**
 * My appreciation settings (§121.18, WeChat reference #17): my
 * own copy + six amount tiers. The page starts EMPTY — no copy,
 * no amounts are ever pre-filled, and the stationmaster's own
 * copy and amounts are never defaults anywhere in the app.
 */
@Composable
fun TcpayAppreciateSettingsScreen(
    app: TuxunChatApp,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var copyText by remember { mutableStateOf("") }
    var amountsText by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var loadFailure by remember { mutableStateOf<TcpayRepository.Failure?>(null) }
    var saving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<TcpayRepository.Failure?>(null) }
    var saved by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf(false) }
    // §132.1 F4: the ServerPending card's retry reloads the
    // settings instead of leaving the page — it used to call
    // onBack(), so "retry" just went back.
    var reloadTick by remember { mutableStateOf(0) }

    val myId = app.chat.myId()

    LaunchedEffect(myId, reloadTick) {
        loading = true
        loadFailure = null
        if (myId == null) {
            loading = false
            loadFailure = TcpayRepository.Failure.SESSION_EXPIRED
            return@LaunchedEffect
        }
        when (val result = app.tcpay.loadAppreciationSettings(myId)) {
            is TcpayRepository.Outcome.Ok -> {
                val settings = result.value
                if (settings != null) {
                    copyText = settings.copy
                    amountsText = settings.amounts.joinToString(", ")
                }
            }
            is TcpayRepository.Outcome.Failed -> loadFailure = result.failure
            TcpayRepository.Outcome.NotConfigured ->
                loadFailure = TcpayRepository.Failure.UNKNOWN
        }
        loading = false
    }

    DetailScaffold(
        title = stringResource(R.string.tcpay_appreciate_settings_title),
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
        ScrollPage(padding) {
            Text(
                stringResource(R.string.tcpay_appreciate_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = copyText,
                onValueChange = { copyText = it.take(60) },
                label = { Text(stringResource(R.string.tcpay_appreciate_copy_hint)) },
                singleLine = true,
                supportingText = { Text("${copyText.length}/60") },
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = amountsText,
                onValueChange = { amountsText = it.take(60) },
                label = { Text(stringResource(R.string.tcpay_appreciate_amounts_hint)) },
                singleLine = false,
                modifier = Modifier.fillMaxWidth()
            )
            if (localError) {
                Text(
                    stringResource(R.string.tcpay_appreciate_amounts_invalid),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
            Button(
                onClick = {
                    val amounts = amountsText.split(",")
                        .mapNotNull { it.trim().takeIf { part -> part.isNotEmpty() } }
                        .mapNotNull { it.toLongOrNull() }
                    val typedOk = amountsText.isBlank() ||
                        (amounts.size == 6 &&
                            TcpayLogic.isValidAppreciationSettings(copyText.trim(), amounts))
                    if (!typedOk) {
                        localError = true
                        return@Button
                    }
                    localError = false
                    scope.launch {
                        saving = true
                        saveError = null
                        saved = false
                        when (val result = app.tcpay.setAppreciationSettings(
                            copyText.trim(), amounts
                        )) {
                            is TcpayRepository.Outcome.Ok -> saved = true
                            is TcpayRepository.Outcome.Failed ->
                                saveError = result.failure
                            TcpayRepository.Outcome.NotConfigured ->
                                saveError = TcpayRepository.Failure.UNKNOWN
                        }
                        saving = false
                    }
                },
                // §151 F2: the form is empty while the load failed
                // (the stored copy + tiers never arrived) and a blank
                // save is legal ("unset"), so saving here would wipe
                // the stored settings server-side — the button stays
                // off until a load succeeds. The failure line below
                // already says why; retry is re-entering the page.
                enabled = !saving && loadFailure == null,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (saving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.size(8.dp))
                }
                Text(stringResource(R.string.tcpay_appreciate_save))
            }
            if (saved) {
                Text(
                    stringResource(R.string.tcpay_appreciate_saved),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            if (saveError != null) {
                Text(
                    stringResource(tcpayFailureText(saveError!!)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
            if (loadFailure != null) {
                Text(
                    stringResource(tcpayFailureText(loadFailure!!)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

/**
 * My appreciation code (§121.18, WeChat reference #18): the white
 * card, the QR with my avatar in the middle, my copy, and the
 * settings + save + records entries at the bottom. The records
 * entry opens the wallet pre-filtered to appreciation.
 */
@Composable
fun TcpayAppreciateQrScreen(
    app: TuxunChatApp,
    profile: Profile,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenRecords: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var copy by remember { mutableStateOf("") }
    var saveResult by remember { mutableStateOf<Boolean?>(null) }
    val myId = profile.id
    val payload = AppreciateQrContent.build(myId)
    val qrBitmap = remember(payload) { QrBitmap.encode(payload, 720) }

    LaunchedEffect(myId) {
        when (val result = app.tcpay.loadAppreciationSettings(myId)) {
            is TcpayRepository.Outcome.Ok -> copy = result.value?.copy ?: ""
            else -> Unit
        }
    }

    DetailScaffold(
        title = stringResource(R.string.tcpay_appreciate_qr_title),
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
                    Box(
                        modifier = Modifier
                            .size(248.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color.White)
                            .padding(10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (qrBitmap != null) {
                            androidx.compose.foundation.Image(
                                bitmap = qrBitmap.asImageBitmap(),
                                contentDescription = stringResource(R.string.qr_image_desc),
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                    if (copy.isNotBlank()) {
                        Text(
                            copy,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            val bitmap = qrBitmap ?: return@OutlinedButton
                            scope.launch {
                                saveResult = QrSave.saveBitmap(
                                    context, bitmap, "tuxunchat-appreciate"
                                )
                            }
                        },
                        enabled = qrBitmap != null,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.tcpay_appreciate_qr_save))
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
                    OutlinedButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.tcpay_appreciate_settings_title))
                    }
                    OutlinedButton(
                        onClick = onOpenRecords,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.tcpay_appreciate_qr_records))
                    }
                }
            }
        }
    }
}

/**
 * Appreciate someone (§121.18): their copy on top, their six
 * tiers (or a free-amount input when they set none), then the
 * confirm page with the PIN. No chat card on success — quiet,
 * ledger-only, WeChat-style.
 */
@Composable
fun TcpayAppreciatePayScreen(
    app: TuxunChatApp,
    userId: String,
    onBack: () -> Unit,
    onDone: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var target by remember { mutableStateOf<Profile?>(null) }
    var settings by remember { mutableStateOf<TcpayRepository.AppreciationSettings?>(null) }
    var loading by remember { mutableStateOf(true) }
    var loadFailure by remember { mutableStateOf<TcpayRepository.Failure?>(null) }
    var amountText by remember { mutableStateOf("") }
    var chosenAmount by remember { mutableStateOf<Long?>(null) }
    var showConfirm by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var sendError by remember { mutableStateOf<TcpayRepository.Failure?>(null) }
    var done by remember { mutableStateOf(false) }
    // §132.1 F4: same as the settings screen — the ServerPending
    // card's retry reloads instead of leaving the page.
    var reloadTick by remember { mutableStateOf(0) }

    LaunchedEffect(userId, reloadTick) {
        loading = true
        loadFailure = null
        scope.launch {
            when (val profiles = app.friends.loadProfiles(listOf(userId))) {
                is RepoOutcome.Ok -> target = profiles.value[userId]
                else -> Unit
            }
            when (val result = app.tcpay.loadAppreciationSettings(userId)) {
                is TcpayRepository.Outcome.Ok -> settings = result.value
                is TcpayRepository.Outcome.Failed -> loadFailure = result.failure
                TcpayRepository.Outcome.NotConfigured ->
                    loadFailure = TcpayRepository.Failure.UNKNOWN
            }
            loading = false
        }
    }

    val tiers = settings?.amounts?.takeIf { it.size == 6 }
    val freeAmount = TcpayLogic.parseAmountInput(amountText)
    val amount = chosenAmount ?: freeAmount
    val amountOk = amount != null && amount in 1..1000

    DetailScaffold(
        title = stringResource(
            if (showConfirm) {
                R.string.tcpay_confirm_send_title
            } else {
                R.string.tcpay_appreciate_pay_title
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
        if (loadFailure == TcpayRepository.Failure.RPC_MISSING) {
            ScrollPage(padding) {
                TcpayServerPendingCard(
                    onRetry = { loading = true; loadFailure = null; reloadTick++ }
                )
            }
            return@DetailScaffold
        }
        val person = target
        if (person == null) {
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
        if (done) {
            ScrollPage(padding) {
                Text(
                    stringResource(R.string.tcpay_appreciate_done),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = onDone,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.common_confirm))
                }
            }
            return@DetailScaffold
        }
        if (showConfirm && amount != null) {
            ScrollPage(padding) {
                TcpayConfirmContent(
                    app = app,
                    counterpartyName = person.shownName,
                    amount = amount,
                    note = settings?.copy?.takeIf { it.isNotBlank() },
                    blessing = null,
                    showReturnLine = false,
                    onSend = { pin ->
                        scope.launch {
                            sending = true
                            sendError = null
                            when (val result = app.tcpay.appreciate(userId, amount, pin)) {
                                is TcpayRepository.Outcome.Ok -> {
                                    sending = false
                                    showConfirm = false
                                    done = true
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                AvatarBlock(
                    displayName = person.shownName,
                    username = person.username,
                    size = 56,
                    avatarPath = person.avatarPath,
                    localAvatarFile = null
                )
                Column(modifier = Modifier.padding(start = 12.dp)) {
                    Text(
                        person.shownName,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1
                    )
                    Text(
                        settings?.copy?.takeIf { it.isNotBlank() }
                            ?: stringResource(R.string.tcpay_appreciate_default_copy),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (tiers != null) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (row in tiers.chunked(3)) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            for (tier in row) {
                                OutlinedButton(
                                    onClick = {
                                        chosenAmount = tier
                                        amountText = ""
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(
                                        "$tier",
                                        color = if (chosenAmount == tier) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { text ->
                        amountText = text.filter { it.isDigit() }.take(9)
                        chosenAmount = null
                    },
                    label = { Text(stringResource(R.string.tcpay_appreciate_free_amount)) },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Number
                    ),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Button(
                onClick = { showConfirm = true },
                enabled = amountOk && !sending,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.tcpay_confirm_pay))
            }
            // §132.1 F3: a tier above the single-payment cap
            // (up to 10000 in settings, 1000 at pay time) leaves
            // the pay button disabled with no explanation — say
            // the limit out loud. Also covers a free amount typed
            // past 1000.
            if (TcpayLogic.appreciationExceedsSingleCap(amount)) {
                Text(
                    stringResource(R.string.tcpay_appreciate_over_limit),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
            if (sendError != null) {
                Text(
                    stringResource(tcpayFailureText(sendError!!)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}
