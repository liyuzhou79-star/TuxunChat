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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.Redeem
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
 * The TCPay packet card in a chat (§86.4): a centred red card
 * with the envelope mark, the sender's name and blessing, and one
 * status line. The total stays hidden until the card is opened —
 * the card is only the packet's visible face, the money lives on
 * the server.
 *
 * Tapping the card opens the claim sheet (or the detail page when
 * it is my own packet); the card itself never claims. Like the
 * transfer card it is inert in the long-press menu (no copy /
 * forward / favorite / translate / recall — see MessageBubble):
 * the card is the claim credential.
 *
 * Gifts reuse this card with the skin's icon and the "X sent you
 * a gift" wording; the claim flow is the same packet underneath.
 */
@Composable
fun PacketCard(
    mine: Boolean,
    senderName: String,
    kind: TcpayLogic.PacketKind,
    skin: TcpayLogic.GiftSkin?,
    blessing: String?,
    state: TcpayRepository.PacketState?,
    // §118.1: the sender's avatar, shown on top of the card.
    senderAvatarPath: String? = null,
    senderUsername: String = "",
    onOpen: () -> Unit
) {
    // §86.4: an active card flips to "closed" on its own when the
    // server expiry passes while the page sits open — one slow
    // local tick, only while the card is still active.
    var nowMs by remember {
        mutableStateOf(System.currentTimeMillis())
    }
    val activeNow = state == null ||
        TcpayLogic.displayPacketStatus(
            state.status, state.expiresAtMs, nowMs
        ) == TcpayLogic.PacketStatus.ACTIVE
    if (activeNow) {
        LaunchedEffect(Unit) {
            while (true) {
                delay(30_000)
                nowMs = System.currentTimeMillis()
            }
        }
    }
    val display = if (state != null) {
        TcpayLogic.displayPacketStatus(
            state.status,
            state.expiresAtMs,
            nowMs
        )
    } else {
        TcpayLogic.PacketStatus.UNKNOWN
    }
    val isGift = kind == TcpayLogic.PacketKind.GIFT
    val shownBlessing = blessing?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.tcpay_packet_default_blessing)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.errorContainer
            ),
            modifier = Modifier
                .fillMaxWidth(0.86f)
                .clickable(onClick = onOpen)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                // §118.1: who sent this packet.
                CenteredCardSender(
                    avatarPath = senderAvatarPath,
                    displayName = senderName,
                    username = senderUsername
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.error),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            if (isGift) Icons.Filled.CardGiftcard else Icons.Filled.Redeem,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onError,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            stringResource(
                                if (isGift) {
                                    R.string.tcpay_packet_card_gift_from
                                } else {
                                    R.string.tcpay_packet_card_from
                                },
                                senderName
                            ),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            shownBlessing,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    packetStatusText(
                        display = display,
                        mine = mine,
                        claimedCount = state?.claimedCount ?: 0,
                        totalCount = state?.totalCount ?: 0,
                        myClaimAmount = state?.myClaimAmount ?: 0L,
                        isGift = isGift
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            }
        }
    }
}

/** The one status line a packet card shows (§86.4). */
@Composable
private fun packetStatusText(
    display: TcpayLogic.PacketStatus,
    mine: Boolean,
    claimedCount: Int,
    totalCount: Int,
    myClaimAmount: Long,
    isGift: Boolean = false
): String = when (display) {
    TcpayLogic.PacketStatus.ACTIVE -> when {
        mine -> stringResource(
            R.string.tcpay_packet_card_claimed_of, claimedCount, totalCount
        )
        myClaimAmount > 0L -> stringResource(
            R.string.tcpay_packet_card_my_claim, myClaimAmount
        )
        totalCount > 0 -> stringResource(
            R.string.tcpay_packet_card_claimed_open, claimedCount, totalCount
        )
        else -> stringResource(R.string.tcpay_packet_card_open)
    }
    // §89.3: a claimed gift was accepted — the red-packet
    // "all claimed" wording never applies to a gift.
    TcpayLogic.PacketStatus.DRAINED -> when {
        isGift && myClaimAmount > 0L -> stringResource(
            R.string.tcpay_packet_card_gift_claimed_mine, myClaimAmount
        )
        isGift -> stringResource(R.string.tcpay_packet_card_gift_claimed)
        myClaimAmount > 0L -> stringResource(
            R.string.tcpay_packet_card_drained_mine, myClaimAmount
        )
        else -> stringResource(R.string.tcpay_packet_card_drained)
    }
    TcpayLogic.PacketStatus.CLOSED ->
        stringResource(R.string.tcpay_packet_card_expired)
    TcpayLogic.PacketStatus.UNKNOWN ->
        stringResource(R.string.tcpay_packet_card_open)
}
