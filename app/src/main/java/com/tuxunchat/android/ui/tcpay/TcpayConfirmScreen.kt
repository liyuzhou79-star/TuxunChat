package com.tuxunchat.android.ui.tcpay

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.TcpayRepository
import com.tuxunchat.android.util.SecureWindowFlag
import kotlinx.coroutines.launch

/**
 * The send-confirm page (§121.17): amount + counterparty + note /
 * blessing + the 24h-return line, then the PIN. It replaces the
 * AlertDialog confirms of the transfer, packet and gift pages —
 * a full page never loses the filled form behind it when the
 * user goes back.
 *
 * No PIN set yet: the page says so and sets one inline (two-step
 * pad), then the send button appears with the just-set PIN — a
 * passwordless send never happens from the UI. A wrong PIN
 * clears the pad and says so; a locked PIN says to wait.
 *
 * This is content only (no scaffold): the caller wraps it in its
 * own DetailScaffold titled "确认发送" and drives [onSend] with
 * the entered PIN. The page holds FLAG_SECURE while open (§121.2).
 */
@Composable
fun TcpayConfirmContent(
    app: TuxunChatApp,
    counterpartyName: String,
    amount: Long,
    note: String?,
    blessing: String?,
    showReturnLine: Boolean,
    onSend: (String) -> Unit,
    sending: Boolean,
    sendError: TcpayRepository.Failure?
) {
    val scope = rememberCoroutineScope()
    var pinStatus by remember { mutableStateOf<TcpayRepository.PayPinStatus?>(null) }
    var statusFailure by remember { mutableStateOf<TcpayRepository.Failure?>(null) }
    var pin by remember { mutableStateOf("") }
    var setStep by remember { mutableStateOf(0) }
    var firstPin by remember { mutableStateOf("") }
    var setPin by remember { mutableStateOf<String?>(null) }
    var setBusy by remember { mutableStateOf(false) }
    var setError by remember { mutableStateOf<TcpayRepository.Failure?>(null) }
    var mismatch by remember { mutableStateOf(false) }

    // §121.2: the PIN-entry page is one of the two
    // screenshot-blocked pages (the other is the receive code).
    DisposableEffect(Unit) {
        SecureWindowFlag.acquire("tcpay-pin")
        onDispose { SecureWindowFlag.release("tcpay-pin") }
    }

    LaunchedEffect(Unit) {
        when (val status = app.tcpay.payPasswordStatus()) {
            is TcpayRepository.Outcome.Ok -> pinStatus = status.value
            is TcpayRepository.Outcome.Failed -> statusFailure = status.failure
            TcpayRepository.Outcome.NotConfigured ->
                statusFailure = TcpayRepository.Failure.UNKNOWN
        }
    }

    // A wrong PIN from the send clears the pad for a fresh try;
    // any other send failure is shown under the pad as-is.
    LaunchedEffect(sendError) {
        if (sendError == TcpayRepository.Failure.WRONG_PIN) pin = ""
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        stringResource(R.string.tcpay_confirm_to),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        counterpartyName,
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        stringResource(R.string.tcpay_confirm_amount),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "$amount ${stringResource(R.string.tcpay_coins_unit)}",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                if (!note.isNullOrBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            stringResource(R.string.tcpay_confirm_note),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            note,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
                if (!blessing.isNullOrBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            stringResource(R.string.tcpay_confirm_blessing),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            blessing,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
                if (showReturnLine) {
                    Text(
                        stringResource(R.string.tcpay_confirm_return),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        when {
            statusFailure == TcpayRepository.Failure.RPC_MISSING -> {
                // §123.1: the server predates the payment PIN
                // (schema-v27 not run yet) — there is no PIN to ask
                // for, so the page offers a plain pay button instead
                // of the pending card; the send itself falls back
                // to the legacy RPC (§123.1). Newer send paths
                // (collection / appreciate) still fail honestly
                // with RPC_MISSING on the button — no money moves.
                Button(
                    onClick = { onSend("") },
                    enabled = !sending,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (sending) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(8.dp))
                    }
                    Text(stringResource(R.string.tcpay_confirm_pay))
                }
                if (sendError != null) {
                    Text(
                        stringResource(tcpayFailureText(sendError)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center
                    )
                }
            }
            statusFailure != null -> {
                Text(
                    stringResource(tcpayFailureText(statusFailure!!)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center
                )
            }
            pinStatus == null -> {
                CircularProgressIndicator(modifier = Modifier.size(20.dp))
            }
            pinStatus!!.hasPassword -> {
                val locked = pinStatus!!.lockedUntilMs > System.currentTimeMillis()
                Text(
                    stringResource(R.string.tcpay_confirm_enter_pin),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center
                )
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
                        enabled = !sending,
                        onComplete = { entered -> onSend(entered) }
                    )
                }
                if (sendError != null && sendError != TcpayRepository.Failure.WRONG_PIN) {
                    Text(
                        stringResource(tcpayFailureText(sendError)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center
                    )
                }
                if (sendError == TcpayRepository.Failure.WRONG_PIN) {
                    Text(
                        stringResource(R.string.tcpay_error_wrong_pin),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center
                    )
                }
            }
            setPin != null -> {
                Text(
                    stringResource(R.string.tcpay_pin_done),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.Center
                )
                Button(
                    onClick = { onSend(setPin!!) },
                    enabled = !sending,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (sending) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(8.dp))
                    }
                    Text(stringResource(R.string.tcpay_confirm_pay))
                }
                if (sendError != null) {
                    Text(
                        stringResource(tcpayFailureText(sendError)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center
                    )
                }
            }
            else -> {
                Text(
                    stringResource(R.string.tcpay_confirm_no_pin_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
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
                                when (val result = app.tcpay.setPayPassword(null, entered)) {
                                    is TcpayRepository.Outcome.Ok -> setPin = entered
                                    is TcpayRepository.Outcome.Failed ->
                                        setError = result.failure
                                    TcpayRepository.Outcome.NotConfigured ->
                                        setError = TcpayRepository.Failure.UNKNOWN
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
                if (setError != null) {
                    Text(
                        stringResource(tcpayFailureText(setError!!)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}
