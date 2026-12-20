package com.tuxunchat.android.ui.tcpay

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.TcpayLogic
import com.tuxunchat.android.data.TcpayRepository
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.ScrollPage
import com.tuxunchat.android.util.SafeLaunch
import com.tuxunchat.android.util.SecureWindowFlag
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/**
 * The order-confirm page (§167.6/§167.7): merchant + item + the
 * locked amount, then a half-screen password sheet, then the
 * white "已支付" pill and the deep link back to the merchant app.
 *
 * What this page imitates from the WeChat lucky-packet recording
 * is what pops up at each step and what that popup looks like —
 * the dark loading card, the half-screen password sheet, the
 * white success pill — not the packet features. The amount is
 * locked: no amount input, no count, no blessing, no cover, no
 * numeric keyboard anywhere on this page.
 *
 * The sheet holds FLAG_SECURE while open (the recording goes
 * black there, like WeChat's password page). A failure never
 * closes the page pretending success: wrong PIN, short balance,
 * expired / already-paid orders all say so in red inside the
 * sheet, and the page re-reads the order when the sheet closes
 * after a terminal order error.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TcpayOrderPayScreen(
    app: TuxunChatApp,
    code: String,
    onBack: () -> Unit,
    onOpenForgotPin: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var detail by remember { mutableStateOf<TcpayRepository.OrderDetail?>(null) }
    var loadFailure by remember { mutableStateOf<TcpayRepository.Failure?>(null) }
    var loadDetailText by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var reloadTick by remember { mutableStateOf(0) }
    var walletBalance by remember { mutableStateOf<Long?>(null) }
    var pinStatus by remember { mutableStateOf<TcpayRepository.PayPinStatus?>(null) }
    var pinStatusFailure by remember { mutableStateOf<TcpayRepository.Failure?>(null) }
    var showSheet by remember { mutableStateOf(false) }
    var paying by remember { mutableStateOf(false) }
    var payFailure by remember { mutableStateOf<TcpayRepository.Failure?>(null) }
    // §169.2: one idempotency token per order on this page —
    // every retry reuses it instead of minting a fresh UUID.
    val payToken = remember(code) { java.util.UUID.randomUUID().toString() }
    // §169.4: the last pay attempt ended uncertain (timeout /
    // lost reply) and status polling could not settle it.
    var payUncertain by remember { mutableStateOf(false) }
    var paid by remember { mutableStateOf<TcpayRepository.PayOrderResult?>(null) }
    var showPaidPill by remember { mutableStateOf(false) }
    var returnFailed by remember { mutableStateOf(false) }
    // The sheet's PIN state lives here, not in the sheet: the
    // sheet unmounts while the loading card is up, and a fresh
    // mount must not resurrect a half-typed PIN.
    var pin by remember { mutableStateOf("") }
    var setStep by remember { mutableStateOf(0) }
    var firstPin by remember { mutableStateOf("") }
    var setPin by remember { mutableStateOf<String?>(null) }
    var setBusy by remember { mutableStateOf(false) }
    var setError by remember { mutableStateOf<TcpayRepository.Failure?>(null) }
    var mismatch by remember { mutableStateOf(false) }

    // Entry: the order detail + the wallet balance + the PIN
    // status, in parallel — the page needs the first, the other
    // two are best effort (a balance that fails to load hides
    // the hint line; the server still rules at pay time).
    LaunchedEffect(reloadTick) {
        loading = true
        loadFailure = null
        loadDetailText = null
        val detailDeferred = async { app.tcpay.orderDetail(code) }
        val walletDeferred = async { app.tcpay.loadWallet() }
        val pinDeferred = async { app.tcpay.payPasswordStatus() }
        when (val result = detailDeferred.await()) {
            is TcpayRepository.Outcome.Ok -> detail = result.value
            is TcpayRepository.Outcome.Failed -> {
                loadFailure = result.failure
                loadDetailText = result.detail
            }
            TcpayRepository.Outcome.NotConfigured -> {
                loadFailure = TcpayRepository.Failure.UNKNOWN
            }
        }
        when (val result = walletDeferred.await()) {
            is TcpayRepository.Outcome.Ok -> walletBalance = result.value?.balance
            else -> walletBalance = null
        }
        when (val result = pinDeferred.await()) {
            is TcpayRepository.Outcome.Ok -> pinStatus = result.value
            is TcpayRepository.Outcome.Failed -> pinStatusFailure = result.failure
            TcpayRepository.Outcome.NotConfigured ->
                pinStatusFailure = TcpayRepository.Failure.UNKNOWN
        }
        loading = false
    }

    // Pay: the sheet closes first (the loading card must be
    // visible — a bottom sheet lives in its own window above
    // it), the card shows while the RPC is in flight, and a
    // failure re-opens the sheet with the verdict in red. The
    // pad is always cleared on failure, so a re-opened sheet
    // never auto-sends a stale six digits.
    fun pay(enteredPin: String) {
        if (paying) return
        paying = true
        payFailure = null
        payUncertain = false
        showSheet = false
        scope.launch {
            when (val result = app.tcpay.payOrder(code, payToken, enteredPin)) {
                is TcpayRepository.Outcome.Ok -> {
                    paying = false
                    paid = result.value
                    showPaidPill = true
                }
                is TcpayRepository.Outcome.Failed -> {
                    // §169.4: an uncertain failure (timeout / lost
                    // reply) may still have landed server-side.
                    // Poll the order status a few times before
                    // reporting failure, so a landed payment is
                    // shown as paid and never paid twice.
                    var settledPaid = false
                    if (TcpayLogic.shouldPollOrderStatus(result.failure.name)) {
                        val orderId = detail?.orderId ?: ""
                        if (orderId.isNotEmpty()) {
                            repeat(3) {
                                if (!settledPaid) {
                                    kotlinx.coroutines.delay(2000)
                                    val status = app.tcpay.orderStatus(orderId)
                                    if (status is TcpayRepository.Outcome.Ok &&
                                        status.value == "paid"
                                    ) {
                                        settledPaid = true
                                    }
                                }
                            }
                        }
                        payUncertain = !settledPaid
                    }
                    paying = false
                    if (settledPaid) {
                        paid = TcpayRepository.PayOrderResult(
                            orderId = detail?.orderId ?: "",
                            status = "paid",
                            balance = walletBalance ?: 0L,
                            amount = detail?.amount ?: 0L
                        )
                        showPaidPill = true
                    } else {
                        payFailure = result.failure
                        pin = ""
                        showSheet = true
                    }
                }
                TcpayRepository.Outcome.NotConfigured -> {
                    paying = false
                    payFailure = TcpayRepository.Failure.UNKNOWN
                    pin = ""
                    showSheet = true
                }
            }
        }
    }

    // Success: the white pill shows for a beat, then the deep
    // link back to the merchant app fires. The link itself proves
    // nothing — the merchant unlocks only by asking the server
    // (tcpay_order_status) — but it is the ride home. A launch
    // failure leaves the paid state on this page instead.
    LaunchedEffect(paid) {
        val result = paid ?: return@LaunchedEffect
        kotlinx.coroutines.delay(1500)
        showPaidPill = false
        val scheme = detail?.returnScheme ?: ""
        val orderId = result.orderId
        if (scheme.matches(Regex("[a-z0-9]+")) && orderId.isNotEmpty()) {
            val intent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("$scheme://pay/result?order=$orderId")
            )
            val ok = SafeLaunch.startActivity(context, intent)
            if (ok) {
                onBack()
            } else {
                returnFailed = true
            }
        } else {
            returnFailed = true
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        DetailScaffold(
            title = stringResource(R.string.tcpay_order_pay_title),
            onBack = onBack
        ) { padding ->
            ScrollPage(padding) {
                when {
                    paid != null && returnFailed -> {
                        // Paid, but the ride home failed (the
                        // merchant app is not on this phone). The
                        // order is paid server-side — opening the
                        // merchant app later unlocks it the same way.
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    stringResource(R.string.tcpay_order_pay_paid),
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    stringResource(R.string.tcpay_order_pay_return_failed),
                                    style = MaterialTheme.typography.bodyMedium,
                                    textAlign = TextAlign.Center
                                )
                                OutlinedButton(onClick = onBack) {
                                    Text(stringResource(R.string.tcpay_order_pay_back_wallet))
                                }
                            }
                        }
                    }
                    loading -> {
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator()
                        }
                    }
                    loadFailure == TcpayRepository.Failure.RPC_MISSING -> {
                        TcpayServerPendingCard(
                            onRetry = { reloadTick++ }
                        )
                    }
                    loadFailure != null -> {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    stringResource(
                                        tcpayFailureText(
                                            loadFailure ?: TcpayRepository.Failure.UNKNOWN
                                        )
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error,
                                    textAlign = TextAlign.Center
                                )
                                if (loadDetailText != null) {
                                    TextButton(
                                        onClick = {
                                            clipboard.setText(
                                                AnnotatedString(loadDetailText!!)
                                            )
                                        }
                                    ) {
                                        Text(stringResource(R.string.tcpay_copy_error_detail))
                                    }
                                }
                                OutlinedButton(onClick = { reloadTick++ }) {
                                    Text(stringResource(R.string.common_retry))
                                }
                                OutlinedButton(onClick = onBack) {
                                    Text(stringResource(R.string.tcpay_order_pay_back_wallet))
                                }
                            }
                        }
                    }
                    detail != null -> {
                        val order = detail!!
                        when (order.status) {
                            "paid" -> {
                                Card(modifier = Modifier.fillMaxWidth()) {
                                    Column(
                                        modifier = Modifier.padding(20.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            stringResource(R.string.tcpay_error_order_paid),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.error,
                                            textAlign = TextAlign.Center
                                        )
                                        OutlinedButton(onClick = onBack) {
                                            Text(
                                                stringResource(R.string.tcpay_order_pay_back_wallet)
                                            )
                                        }
                                    }
                                }
                            }
                            "expired" -> {
                                Card(modifier = Modifier.fillMaxWidth()) {
                                    Column(
                                        modifier = Modifier.padding(20.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            stringResource(R.string.tcpay_error_order_expired),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.error,
                                            textAlign = TextAlign.Center
                                        )
                                        OutlinedButton(onClick = onBack) {
                                            Text(
                                                stringResource(R.string.tcpay_order_pay_back_wallet)
                                            )
                                        }
                                    }
                                }
                            }
                            else -> {
                                val balance = walletBalance
                                val shortfall =
                                    if (balance != null) order.amount - balance else null
                                // Merchant row: a generic app icon —
                                // the merchant's real icon is another
                                // app's asset and lives outside this
                                // repo. The name comes from the server.
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(CircleShape)
                                            .background(
                                                MaterialTheme.colorScheme.primaryContainer
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Filled.Apps,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.size(28.dp)
                                        )
                                    }
                                    Column {
                                        Text(
                                            order.merchantName,
                                            style = MaterialTheme.typography.titleMedium
                                        )
                                        Text(
                                            stringResource(R.string.tcpay_order_pay_method),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Text(
                                    order.item,
                                    style = MaterialTheme.typography.bodyLarge,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                // The locked amount, big and centred.
                                // No input anywhere on this page.
                                Text(
                                    "${order.amount} ${stringResource(R.string.tcpay_coins_unit)}",
                                    style = MaterialTheme.typography.displayMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                val expiresText =
                                    Instant.ofEpochMilli(order.expiresAtMs)
                                        .atZone(ZoneId.systemDefault())
                                        .format(DateTimeFormatter.ofPattern("HH:mm"))
                                Text(
                                    stringResource(
                                        R.string.tcpay_order_pay_code_line,
                                        "${code.take(4)}…${code.takeLast(4)}",
                                        expiresText
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                if (balance != null) {
                                    Text(
                                        stringResource(
                                            R.string.tcpay_order_pay_balance,
                                            balance
                                        ),
                                        style = MaterialTheme.typography.bodyMedium,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                } else {
                                    Text(
                                        stringResource(R.string.tcpay_order_pay_balance_unknown),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                if (shortfall != null && shortfall > 0) {
                                    Text(
                                        stringResource(
                                            R.string.tcpay_order_pay_insufficient_hint,
                                            shortfall
                                        ),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.error,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                // The one red main button in the app
                                // (the recording's red button is the
                                // authority); every other button stays
                                // the purple primary.
                                Button(
                                    onClick = { showSheet = true },
                                    enabled = !paying,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.error,
                                        contentColor = MaterialTheme.colorScheme.onError
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        stringResource(
                                            R.string.tcpay_order_pay_button,
                                            order.amount
                                        )
                                    )
                                }
                                Text(
                                    stringResource(R.string.tcpay_order_pay_note),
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

        if (showSheet && detail != null) {
            // The password sheet is screenshot-blocked while open
            // (the recording goes black there, like WeChat's).
            DisposableEffect(Unit) {
                SecureWindowFlag.acquire("tcpay-order-pin")
                onDispose { SecureWindowFlag.release("tcpay-order-pin") }
            }
            val order = detail!!
            val locked =
                (pinStatus?.lockedUntilMs ?: 0L) > System.currentTimeMillis()
            val sheetErrorText = when {
                payFailure == null && setError == null -> null
                payFailure == TcpayRepository.Failure.WRONG_PIN ->
                    stringResource(R.string.tcpay_error_wrong_pin)
                payFailure == TcpayRepository.Failure.PIN_LOCKED ->
                    stringResource(R.string.tcpay_error_pin_locked)
                payFailure == TcpayRepository.Failure.INSUFFICIENT &&
                    walletBalance != null ->
                    stringResource(
                        R.string.tcpay_order_pay_insufficient_sheet,
                        order.amount - walletBalance!!,
                        walletBalance!!
                    )
                payFailure == TcpayRepository.Failure.ORDER_EXPIRED ->
                    stringResource(R.string.tcpay_order_pay_expired_sheet)
                payFailure == TcpayRepository.Failure.ORDER_PAID ->
                    stringResource(R.string.tcpay_error_order_paid)
                payFailure == TcpayRepository.Failure.ORDER_NOT_FOUND ->
                    stringResource(R.string.tcpay_error_order_not_found)
                payFailure == TcpayRepository.Failure.RPC_MISSING ->
                    stringResource(R.string.tcpay_server_pending_body)
                payFailure == TcpayRepository.Failure.SESSION_EXPIRED ->
                    stringResource(R.string.tcpay_error_session_expired)
                payUncertain ->
                    stringResource(R.string.tcpay_order_pay_uncertain)
                payFailure == TcpayRepository.Failure.NETWORK ->
                    stringResource(R.string.tcpay_error_network)
                payFailure != null -> stringResource(tcpayFailureText(payFailure!!))
                setError != null -> stringResource(tcpayFailureText(setError!!))
                else -> null
            }
            ModalBottomSheet(
                onDismissRequest = {
                    showSheet = false
                    // A terminal order error means the page behind
                    // is stale — re-read the order on close.
                    if (payFailure == TcpayRepository.Failure.ORDER_EXPIRED ||
                        payFailure == TcpayRepository.Failure.ORDER_PAID ||
                        payFailure == TcpayRepository.Failure.ORDER_NOT_FOUND
                    ) {
                        reloadTick++
                    }
                },
                // The keypad must be fully visible on open — a
                // half-expanded sheet would cut it in two.
                sheetState = rememberModalBottomSheetState(
                    skipPartiallyExpanded = true
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        stringResource(
                            if (pinStatus?.hasPassword == true || setPin != null) {
                                R.string.tcpay_order_pay_pin_title
                            } else {
                                R.string.tcpay_order_pay_set_pin_title
                            }
                        ),
                        style = MaterialTheme.typography.titleLarge,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        "${order.amount} ${stringResource(R.string.tcpay_coins_unit)}",
                        style = MaterialTheme.typography.headlineMedium,
                        textAlign = TextAlign.Center
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            stringResource(R.string.tcpay_order_pay_method_label),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            stringResource(R.string.tcpay_order_pay_wallet_method),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    when {
                        pinStatusFailure != null -> {
                            Text(
                                stringResource(tcpayFailureText(pinStatusFailure!!)),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                                textAlign = TextAlign.Center
                            )
                        }
                        pinStatus == null -> {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp))
                        }
                        setPin != null -> {
                            Text(
                                stringResource(R.string.tcpay_order_pay_pin_done),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.primary,
                                textAlign = TextAlign.Center
                            )
                            Button(
                                onClick = { pay(setPin!!) },
                                enabled = !paying,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    stringResource(
                                        R.string.tcpay_order_pay_button,
                                        order.amount
                                    )
                                )
                            }
                        }
                        pinStatus!!.hasPassword -> {
                            if (locked) {
                                Text(
                                    stringResource(R.string.tcpay_pin_locked_hint),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error,
                                    textAlign = TextAlign.Center
                                )
                            } else {
                                TcpayPinPad(
                                    pin = pin,
                                    onPinChange = { pin = it },
                                    enabled = !paying,
                                    onComplete = { entered -> pay(entered) }
                                )
                            }
                        }
                        else -> {
                            // No PIN set yet: set one inline (two
                            // steps), then pay with it straight away
                            // — a passwordless payment never happens
                            // from the UI (§167.7).
                            Text(
                                if (setStep == 0) {
                                    stringResource(R.string.tcpay_pin_new_hint)
                                } else {
                                    stringResource(R.string.tcpay_pin_confirm_hint)
                                },
                                style = MaterialTheme.typography.titleMedium,
                                textAlign = TextAlign.Center
                            )
                            if (setBusy) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp))
                            }
                            TcpayPinPad(
                                pin = pin,
                                onPinChange = { pin = it },
                                enabled = !setBusy,
                                onComplete = { entered ->
                                    if (setStep == 0) {
                                        firstPin = entered
                                        pin = ""
                                        setStep = 1
                                    } else if (entered != firstPin) {
                                        mismatch = true
                                        pin = ""
                                        setStep = 0
                                        firstPin = ""
                                    } else {
                                        mismatch = false
                                        scope.launch {
                                            setBusy = true
                                            setError = null
                                            when (val result =
                                                app.tcpay.setPayPassword(null, entered)
                                            ) {
                                                is TcpayRepository.Outcome.Ok -> {
                                                    setPin = entered
                                                    pay(entered)
                                                }
                                                is TcpayRepository.Outcome.Failed ->
                                                    setError = result.failure
                                                TcpayRepository.Outcome.NotConfigured ->
                                                    setError =
                                                        TcpayRepository.Failure.UNKNOWN
                                            }
                                            setBusy = false
                                        }
                                    }
                                }
                            )
                            if (mismatch) {
                                Text(
                                    stringResource(R.string.tcpay_pin_mismatch),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                    if (pinStatus?.hasPassword == true) {
                        TextButton(
                            onClick = {
                                showSheet = false
                                onOpenForgotPin()
                            }
                        ) {
                            Text(stringResource(R.string.tcpay_order_pay_forgot_pin))
                        }
                    }
                    if (sheetErrorText != null) {
                        Text(
                            sheetErrorText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }

        // The dark loading card (recording frame 13): a dark
        // rounded card, centred, TCPay mark + spinner, gone in a
        // flash. The confirm page stays visible behind it.
        if (paying) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.32f)),
                contentAlignment = Alignment.Center
            ) {
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = androidx.compose.material3.CardDefaults.cardColors(
                        containerColor = Color(0xFF4A4A4A)
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(24.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "￥",
                                style = MaterialTheme.typography.titleLarge,
                                color = Color.White
                            )
                        }
                        Text(
                            "TCPay",
                            style = MaterialTheme.typography.titleLarge,
                            color = Color.White
                        )
                        CircularProgressIndicator(
                            color = Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
        }

        // The white "已支付" pill (recording frames 19–20).
        if (showPaidPill) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.BottomCenter
            ) {
                Card(
                    shape = RoundedCornerShape(50),
                    colors = androidx.compose.material3.CardDefaults.cardColors(
                        containerColor = Color.White
                    ),
                    modifier = Modifier.padding(bottom = 96.dp)
                ) {
                    Text(
                        stringResource(R.string.tcpay_order_pay_paid),
                        style = MaterialTheme.typography.bodyLarge,
                        color = Color(0xFF1A1A1A),
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
                    )
                }
            }
        }
    }
}
