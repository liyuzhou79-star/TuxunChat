package com.tuxunchat.android.ui.chats

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.R
import com.tuxunchat.android.data.TcpayLogic
import com.tuxunchat.android.data.TcpayRepository
import kotlinx.coroutines.delay

/**
 * The TCPay transfer card in a 1:1 chat (§85.3): a centred card
 * (the ShareRequestCard's shape) with the coin mark, the amount,
 * the sender's note and the server-read state.
 *
 * Both sides see the same card; the wording differs by side, and
 * only the receiver of a pending transfer gets the Claim button.
 * Tapping anywhere else on the card opens the wallet — the money
 * lives on the server, the card is only its visible face.
 *
 * The card is deliberately inert in the long-press menu (no copy /
 * forward / favorite / translate / recall — see MessageBubble):
 * the card is the claim credential, and recalling or forwarding
 * it would strand the money.
 */
@Composable
fun TransferCard(
    mine: Boolean,
    senderName: String,
    receiverName: String,
    amount: Long,
    note: String?,
    state: TcpayRepository.TransferState?,
    claiming: Boolean,
    claimError: String?,
    // §118.1: the sender's avatar, shown on top of the card.
    senderAvatarPath: String? = null,
    senderUsername: String = "",
    onClaim: () -> Unit,
    onRetryStatus: () -> Unit,
    onOpenWallet: () -> Unit,
    // §121.12: recall — only my own pending transfer, only when
    // the host wires it (it owns the confirm dialog + the RPC).
    onRecallTransfer: (() -> Unit)? = null
) {
    // §85.3: a pending card flips to "refunded" on its own when
    // the server expiry passes while the page sits open — one slow
    // local tick, only while the card is still pending.
    var nowMs by remember {
        mutableStateOf(System.currentTimeMillis())
    }
    val pendingNow = state == null ||
        TcpayLogic.displayStatus(
            state.status, state.expiresAtMs, nowMs
        ) == TcpayLogic.TransferStatus.PENDING
    if (pendingNow) {
        LaunchedEffect(Unit) {
            while (true) {
                delay(30_000)
                nowMs = System.currentTimeMillis()
            }
        }
    }
    val display = if (state != null) {
        TcpayLogic.displayStatus(
            state.status,
            state.expiresAtMs,
            nowMs
        )
    } else {
        TcpayLogic.TransferStatus.UNKNOWN
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
            ),
            modifier = Modifier
                .fillMaxWidth(0.86f)
                .clickable(onClick = onOpenWallet)
        ) {
            // §118.1: the card is compacted (12dp padding, tighter
            // spacers) — the old 16dp + 10dp stack left visibly
            // empty space under the status line.
            Column(modifier = Modifier.padding(12.dp)) {
                // §118.1: who sent this transfer.
                CenteredCardSender(
                    avatarPath = senderAvatarPath,
                    displayName = senderName,
                    username = senderUsername
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // The coin mark (§85.1): a theme-container disc
                    // with the currency sign — our own mark, not the
                    // reference's yellow WeChat coin.
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "￥",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            stringResource(
                                if (mine) {
                                    R.string.tcpay_card_to
                                } else {
                                    R.string.tcpay_card_from
                                },
                                if (mine) receiverName else senderName
                            ),
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            stringResource(R.string.tcpay_card_coins, amount),
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                if (!note.isNullOrBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        note,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(8.dp))
                when (display) {
                    TcpayLogic.TransferStatus.PENDING -> {
                        if (!mine) {
                            Text(
                                stringResource(R.string.tcpay_card_pending_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(10.dp))
                            Button(
                                onClick = onClaim,
                                enabled = !claiming,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (claiming) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp
                                    )
                                    Spacer(Modifier.width(8.dp))
                                }
                                Text(
                                    stringResource(R.string.tcpay_card_claim)
                                )
                            }
                        } else {
                            Text(
                                stringResource(R.string.tcpay_card_waiting),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            // §121.12: my own pending transfer can
                            // be recalled — the receiver has not
                            // claimed it yet, so the money comes back.
                            if (onRecallTransfer != null) {
                                Spacer(Modifier.height(10.dp))
                                OutlinedButton(
                                    onClick = onRecallTransfer,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        stringResource(
                                            R.string.tcpay_recall_button
                                        )
                                    )
                                }
                            }
                        }
                    }
                    TcpayLogic.TransferStatus.CLAIMED -> {
                        val claimedAt = state?.claimedAtMs ?: 0L
                        Text(
                            if (claimedAt > 0L) {
                                stringResource(
                                    R.string.tcpay_card_claimed_at,
                                    com.tuxunchat.android.data.ChatLogic.separatorLabel(
                                        claimedAt,
                                        java.time.ZoneId.systemDefault(),
                                        System.currentTimeMillis()
                                    )
                                )
                            } else {
                                stringResource(R.string.tcpay_card_claimed)
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TcpayLogic.TransferStatus.REFUNDED -> {
                        Text(
                            stringResource(R.string.tcpay_card_refunded),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TcpayLogic.TransferStatus.UNKNOWN -> {
                        Text(
                            stringResource(R.string.tcpay_card_status_unknown),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = onRetryStatus,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.tcpay_card_retry_status))
                        }
                    }
                }
                if (!claimError.isNullOrBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        claimError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}
