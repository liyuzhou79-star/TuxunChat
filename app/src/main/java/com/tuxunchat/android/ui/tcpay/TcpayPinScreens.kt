package com.tuxunchat.android.ui.tcpay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backspace
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.TcpayRepository
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.ScrollPage
import com.tuxunchat.android.util.SecureWindowFlag
import kotlinx.coroutines.launch

/**
 * The payment-PIN keypad (§121.1): six dots on top, the 1–9 / 0
 * grid under them, backspace at the bottom right. No digit is ever
 * shown — the dots are the only feedback. Shared by the PIN
 * settings page and the send-confirm page.
 */
@Composable
internal fun TcpayPinPad(
    pin: String,
    onPinChange: (String) -> Unit,
    enabled: Boolean,
    onComplete: (String) -> Unit
) {
    LaunchedEffect(pin) {
        if (pin.length == 6) onComplete(pin)
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(24.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            for (i in 0 until 6) {
                Box(
                    modifier = Modifier
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(
                            if (i < pin.length) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHighest
                            }
                        )
                )
            }
        }
        val rows = listOf(
            listOf("1", "2", "3"),
            listOf("4", "5", "6"),
            listOf("7", "8", "9")
        )
        for (row in rows) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(24.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                for (digit in row) {
                    TextButton(
                        onClick = {
                            if (pin.length < 6) onPinChange(pin + digit)
                        },
                        enabled = enabled
                    ) {
                        Text(
                            digit,
                            style = MaterialTheme.typography.headlineLarge
                        )
                    }
                }
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Spacer(Modifier.size(48.dp))
            TextButton(
                onClick = { if (pin.length < 6) onPinChange(pin + "0") },
                enabled = enabled
            ) {
                Text("0", style = MaterialTheme.typography.headlineLarge)
            }
            IconButton(
                onClick = { if (pin.isNotEmpty()) onPinChange(pin.dropLast(1)) },
                enabled = enabled && pin.isNotEmpty()
            ) {
                Icon(
                    Icons.Filled.Backspace,
                    contentDescription = null,
                    modifier = Modifier.size(28.dp)
                )
            }
        }
    }
}

/** Which PIN flow this page runs (§121.1). */
enum class TcpayPinMode {
    SET, CHANGE, FORGOT
}

/**
 * Set / change / forgot the payment PIN (§121.1): a stepped PIN
 * pad — old PIN first when changing, then the new PIN twice.
 * The page holds FLAG_SECURE while it is open (§121.2): the PIN
 * dots must never appear in a screenshot or in recents.
 *
 * Server verdicts: a wrong old PIN shows the wrong-PIN text and
 * clears the pad; a locked PIN shows the locked text; a forgot
 * reset without a fresh login shows the fresh-login text and the
 * page says to sign in again first. A missing schema-v27 shows
 * the server-pending card, never a fake success.
 */
@Composable
fun TcpayPinScreen(
    app: TuxunChatApp,
    mode: TcpayPinMode,
    onBack: () -> Unit,
    onDone: () -> Unit,
    // §121.1: the forgot flow lives on its own route; the change
    // page links to it (the host wires it, or leaves it unwired).
    onOpenForgot: (() -> Unit)? = null
) {
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf(0) }
    var oldPin by remember { mutableStateOf("") }
    var firstPin by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<TcpayRepository.Failure?>(null) }
    var mismatch by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }

    // §121.2: the PIN-entry page is one of the two
    // screenshot-blocked pages (the other is the receive code).
    DisposableEffect(Unit) {
        SecureWindowFlag.acquire("tcpay-pin")
        onDispose { SecureWindowFlag.release("tcpay-pin") }
    }

    val title = stringResource(
        when (mode) {
            TcpayPinMode.SET -> R.string.tcpay_pin_set_title
            TcpayPinMode.CHANGE -> R.string.tcpay_pin_change_title
            TcpayPinMode.FORGOT -> R.string.tcpay_pin_forgot_title
        }
    )
    val hint = stringResource(
        when (mode) {
            TcpayPinMode.SET -> R.string.tcpay_pin_set_hint
            TcpayPinMode.CHANGE -> if (step == 0) {
                R.string.tcpay_pin_change_hint
            } else {
                R.string.tcpay_pin_set_hint
            }
            TcpayPinMode.FORGOT -> R.string.tcpay_pin_forgot_hint
        }
    )
    val prompt = when {
        done -> ""
        mode == TcpayPinMode.CHANGE && step == 0 ->
            stringResource(R.string.tcpay_pin_old_hint)
        (mode == TcpayPinMode.SET || mode == TcpayPinMode.FORGOT) && step == 0 ->
            stringResource(R.string.tcpay_pin_new_hint)
        else -> stringResource(R.string.tcpay_pin_confirm_hint)
    }

    fun submit(newPin: String, old: String?) {
        scope.launch {
            busy = true
            error = null
            val result = when (mode) {
                TcpayPinMode.FORGOT -> app.tcpay.resetPayPassword(newPin)
                else -> app.tcpay.setPayPassword(old, newPin)
            }
            busy = false
            when (result) {
                is TcpayRepository.Outcome.Ok -> done = true
                is TcpayRepository.Outcome.Failed -> {
                    error = result.failure
                    pin = ""
                    if (result.failure == TcpayRepository.Failure.WRONG_PIN &&
                        mode == TcpayPinMode.CHANGE
                    ) {
                        step = 0
                        oldPin = ""
                        firstPin = ""
                    }
                }
                TcpayRepository.Outcome.NotConfigured ->
                    error = TcpayRepository.Failure.UNKNOWN
            }
        }
    }

    fun onPinComplete(entered: String) {
        if (busy || done) return
        when {
            mode == TcpayPinMode.CHANGE && step == 0 -> {
                oldPin = entered
                pin = ""
                step = 1
            }
            step == 0 -> {
                firstPin = entered
                pin = ""
                step = 1
            }
            else -> {
                if (entered != firstPin) {
                    // A mismatch is a local fact, not a server
                    // verdict — say so in its own words.
                    mismatch = true
                    pin = ""
                    step = 0
                    firstPin = ""
                    return
                }
                mismatch = false
                submit(entered, if (mode == TcpayPinMode.CHANGE) oldPin else null)
            }
        }
    }

    DetailScaffold(title = title, onBack = onBack) { padding ->
        ScrollPage(padding) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                if (done) {
                    Text(
                        stringResource(
                            when (mode) {
                                TcpayPinMode.SET -> R.string.tcpay_pin_done
                                TcpayPinMode.CHANGE -> R.string.tcpay_pin_changed
                                TcpayPinMode.FORGOT -> R.string.tcpay_pin_reset_done
                            }
                        ),
                        style = MaterialTheme.typography.titleMedium,
                        textAlign = TextAlign.Center
                    )
                    Button(
                        onClick = onDone,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.common_confirm))
                    }
                    return@ScrollPage
                }
                Text(
                    hint,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                if (error == TcpayRepository.Failure.RPC_MISSING) {
                    TcpayServerPendingCard(onRetry = { error = null })
                } else {
                    Text(
                        prompt,
                        style = MaterialTheme.typography.titleMedium,
                        textAlign = TextAlign.Center
                    )
                    if (busy) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp))
                    }
                    TcpayPinPad(
                        pin = pin,
                        onPinChange = { pin = it },
                        enabled = !busy,
                        onComplete = { entered -> onPinComplete(entered) }
                    )
                    if (mismatch) {
                        Text(
                            stringResource(R.string.tcpay_pin_mismatch),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center
                        )
                    }
                    if (error != null) {
                        Text(
                            stringResource(tcpayFailureText(error!!)),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center
                        )
                    }
                    if (error == TcpayRepository.Failure.PIN_LOCKED) {
                        Text(
                            stringResource(R.string.tcpay_pin_locked_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                    // §121.1: forgot the old PIN — the reset needs
                    // a fresh login, so it is its own page.
                    if (mode == TcpayPinMode.CHANGE && step == 0 &&
                        onOpenForgot != null
                    ) {
                        TextButton(onClick = onOpenForgot) {
                            Text(
                                stringResource(R.string.tcpay_pin_forgot_button)
                            )
                        }
                    }
                }
            }
        }
    }
}
