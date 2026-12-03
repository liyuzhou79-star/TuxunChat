package com.tuxunchat.android.ui.tcpay

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.TcpayLogic
import com.tuxunchat.android.data.TcpayRepository
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.ScrollPage
import kotlinx.coroutines.launch

/**
 * The cosmetics shop (§121.17): four frames, each with a live
 * preview on my own avatar, the coin price, and Buy / Wear /
 * Wearing. Buying needs no PIN (an own-money purchase — the
 * confirm page is for sending money to someone else); the coins
 * leave my wallet the moment I buy, server-side. A missing
 * schema-v29 shows the server-pending card, never a fake shop.
 */
@Composable
fun TcpayCosmeticsScreen(
    app: TuxunChatApp,
    profile: Profile,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var cosmetics by remember { mutableStateOf<TcpayRepository.MyCosmetics?>(null) }
    var loading by remember { mutableStateOf(true) }
    var loadFailure by remember { mutableStateOf<TcpayRepository.Failure?>(null) }
    var balance by remember { mutableStateOf<Long?>(null) }
    var busyKey by remember { mutableStateOf<String?>(null) }
    var actionError by remember { mutableStateOf<TcpayRepository.Failure?>(null) }

    fun load() {
        scope.launch {
            loading = true
            loadFailure = null
            when (val result = app.tcpay.myCosmetics()) {
                is TcpayRepository.Outcome.Ok -> cosmetics = result.value
                is TcpayRepository.Outcome.Failed -> loadFailure = result.failure
                TcpayRepository.Outcome.NotConfigured ->
                    loadFailure = TcpayRepository.Failure.UNKNOWN
            }
            when (val wallet = app.tcpay.loadWalletEnsuringWelcome()) {
                is TcpayRepository.Outcome.Ok -> balance = wallet.value?.balance
                else -> Unit
            }
            loading = false
        }
    }

    LaunchedEffect(Unit) { load() }

    DetailScaffold(
        title = stringResource(R.string.tcpay_cosmetics_title),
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
                TcpayServerPendingCard(onRetry = { load() })
            }
            return@DetailScaffold
        }
        val current = cosmetics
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
        ScrollPage(padding) {
            if (balance != null) {
                Text(
                    stringResource(R.string.tcpay_balance_now, balance!!),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            for (key in TcpayLogic.cosmeticKeys) {
                val price = TcpayLogic.cosmeticPrice(key) ?: continue
                val owned = current.owned.contains(key)
                val wearing = current.active == key
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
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
                            },
                            frameKey = key
                        )
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                stringResource(cosmeticName(key)),
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                if (owned) {
                                    stringResource(R.string.tcpay_cosmetics_owned)
                                } else {
                                    stringResource(
                                        R.string.tcpay_cosmetics_price, price
                                    )
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        when {
                            wearing -> {
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            busyKey = key
                                            actionError = null
                                            when (val result = app.tcpay.setCosmetic("")) {
                                                is TcpayRepository.Outcome.Ok -> load()
                                                is TcpayRepository.Outcome.Failed ->
                                                    actionError = result.failure
                                                TcpayRepository.Outcome.NotConfigured ->
                                                    actionError =
                                                        TcpayRepository.Failure.UNKNOWN
                                            }
                                            busyKey = null
                                        }
                                    },
                                    enabled = busyKey == null
                                ) {
                                    Text(stringResource(R.string.tcpay_cosmetics_remove))
                                }
                            }
                            owned -> {
                                Button(
                                    onClick = {
                                        scope.launch {
                                            busyKey = key
                                            actionError = null
                                            when (val result = app.tcpay.setCosmetic(key)) {
                                                is TcpayRepository.Outcome.Ok -> load()
                                                is TcpayRepository.Outcome.Failed ->
                                                    actionError = result.failure
                                                TcpayRepository.Outcome.NotConfigured ->
                                                    actionError =
                                                        TcpayRepository.Failure.UNKNOWN
                                            }
                                            busyKey = null
                                        }
                                    },
                                    enabled = busyKey == null
                                ) {
                                    if (busyKey == key) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp
                                        )
                                        Spacer(Modifier.size(8.dp))
                                    }
                                    Text(stringResource(R.string.tcpay_cosmetics_wear))
                                }
                            }
                            else -> {
                                Button(
                                    onClick = {
                                        scope.launch {
                                            busyKey = key
                                            actionError = null
                                            when (val result = app.tcpay.buyCosmetic(key)) {
                                                is TcpayRepository.Outcome.Ok -> load()
                                                is TcpayRepository.Outcome.Failed ->
                                                    actionError = result.failure
                                                TcpayRepository.Outcome.NotConfigured ->
                                                    actionError =
                                                        TcpayRepository.Failure.UNKNOWN
                                            }
                                            busyKey = null
                                        }
                                    },
                                    enabled = busyKey == null &&
                                        (balance == null || balance!! >= price)
                                ) {
                                    if (busyKey == key) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp
                                        )
                                        Spacer(Modifier.size(8.dp))
                                    }
                                    Text(stringResource(R.string.tcpay_cosmetics_buy))
                                }
                            }
                        }
                    }
                }
            }
            if (actionError != null) {
                Text(
                    stringResource(tcpayFailureText(actionError!!)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Text(
                stringResource(R.string.tcpay_cosmetics_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

private fun cosmeticName(key: String): Int = when (key) {
    "gold" -> R.string.tcpay_cosmetics_frame_gold
    "purple" -> R.string.tcpay_cosmetics_frame_purple
    "rainbow" -> R.string.tcpay_cosmetics_frame_rainbow
    else -> R.string.tcpay_cosmetics_frame_star
}
