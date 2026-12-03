package com.tuxunchat.android.ui.tcpay

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cake
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.LocalFlorist
import androidx.compose.material.icons.filled.Redeem
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.ChatLogic
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.data.TcpayLogic
import com.tuxunchat.android.data.TcpayRepository
import com.tuxunchat.android.data.displayName
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.ui.common.ScrollPage
import kotlinx.coroutines.launch

/** The icon for a gift skin (§86.3): our own Material icons, no external assets. */
internal fun giftSkinIcon(skin: TcpayLogic.GiftSkin): ImageVector = when (skin) {
    TcpayLogic.GiftSkin.FLOWER -> Icons.Filled.LocalFlorist
    TcpayLogic.GiftSkin.CAKE -> Icons.Filled.Cake
    TcpayLogic.GiftSkin.STAR -> Icons.Filled.Star
    TcpayLogic.GiftSkin.TROPHY -> Icons.Filled.EmojiEvents
    TcpayLogic.GiftSkin.HEART -> Icons.Filled.Favorite
    TcpayLogic.GiftSkin.ROCKET -> Icons.Filled.RocketLaunch
}

/** The display name of a gift skin (§86.3). */
@Composable
private fun giftSkinName(skin: TcpayLogic.GiftSkin): String = stringResource(
    when (skin) {
        TcpayLogic.GiftSkin.FLOWER -> R.string.tcpay_gift_skin_flower
        TcpayLogic.GiftSkin.CAKE -> R.string.tcpay_gift_skin_cake
        TcpayLogic.GiftSkin.STAR -> R.string.tcpay_gift_skin_star
        TcpayLogic.GiftSkin.TROPHY -> R.string.tcpay_gift_skin_trophy
        TcpayLogic.GiftSkin.HEART -> R.string.tcpay_gift_skin_heart
        TcpayLogic.GiftSkin.ROCKET -> R.string.tcpay_gift_skin_rocket
    }
)

/**
 * The packet send page (§86.2/§86.3): one page for the three
 * shapes — a 1:1 packet (fixed 1 share, no type switch), a group
 * packet (normal / lucky switch + share stepper capped at the
 * member count) and a gift (skin row + amount + blessing, always
 * 1 share of kind gift).
 *
 * The receiver is fixed at the top (friend or group, never
 * changeable). The coins move in the RPC first; the chat card is
 * sent after, and a failed card send leaves a retry that sends
 * only the card — never a second debit.
 */
@Composable
fun TcpayPacketSendScreen(
    app: TuxunChatApp,
    packetScope: String,
    peerOrGroupId: String,
    memberCount: Int,
    giftMode: Boolean,
    onBack: () -> Unit,
    onSent: () -> Unit,
    // §89.1: a wallet that was never opened guides the user to
    // the wallet page instead of failing blindly.
    onOpenWallet: () -> Unit = {}
) {
    val scopeIsGroup = packetScope == "group"
    val scope = rememberCoroutineScope()
    var peer by remember { mutableStateOf<Profile?>(null) }
    var balance by remember { mutableStateOf<Long?>(null) }
    var loading by remember { mutableStateOf(true) }
    var loadFailure by remember { mutableStateOf<TcpayRepository.Failure?>(null) }
    var kind by remember { mutableStateOf(TcpayLogic.PacketKind.NORMAL) }
    var amountText by remember { mutableStateOf("") }
    var count by remember { mutableStateOf(1) }
    var blessingText by remember { mutableStateOf("") }
    var skin by remember { mutableStateOf(TcpayLogic.GiftSkin.FLOWER) }
    // §121.10: the packet password — empty means a plain packet.
    var packetPasswordText by remember { mutableStateOf("") }
    var showConfirm by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var sendError by remember { mutableStateOf<TcpayRepository.Failure?>(null) }
    var cardFailed by remember { mutableStateOf<TcpayRepository.PacketCreated?>(null) }
    // §88 F-T5: the values the server actually debited — the
    // card-only retry sends these, never the live form fields.
    var cardFailedSnapshot by remember {
        mutableStateOf<PacketCardSnapshot?>(null)
    }
    var cardRetrying by remember { mutableStateOf(false) }
    // §88 F-T4: the load-failure "retry" really reloads.
    var reloadTick by remember { mutableStateOf(0) }

    val group = remember(peerOrGroupId) {
        if (scopeIsGroup) app.groups.groupById(peerOrGroupId) else null
    }
    val total = TcpayLogic.parseAmountInput(amountText)
    val blessing = TcpayLogic.sanitizeNote(blessingText)
    val effectiveKind = if (giftMode) TcpayLogic.PacketKind.GIFT else kind
    val effectiveCount = if (scopeIsGroup && !giftMode) count else 1
    val check = TcpayLogic.checkPacket(
        total, effectiveCount, effectiveKind, balance,
        if (scopeIsGroup) memberCount.takeIf { it > 0 } else null
    )
    val shortfall = if (total != null && balance != null && total > balance!!) {
        total - balance!!
    } else {
        0L
    }

    LaunchedEffect(peerOrGroupId, reloadTick) {
        scope.launch {
            if (!scopeIsGroup) {
                val profiles = app.friends.loadProfiles(listOf(peerOrGroupId))
                peer = if (profiles is RepoOutcome.Ok) profiles.value[peerOrGroupId] else null
            }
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
            } else if (giftMode) {
                R.string.tcpay_gift_title
            } else {
                R.string.tcpay_packet_title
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
                TcpayServerPendingCard(onRetry = { loading = true; loadFailure = null; reloadTick++ })
            }
            return@DetailScaffold
        }
        // §89.1: never opened — the open guide, not the generic
        // failure card; it sits ahead of the target check because
        // a null balance would trip that check first.
        if (loadFailure == TcpayRepository.Failure.NOT_OPENED) {
            ScrollPage(padding) {
                TcpayNeedOpenCard(
                    onOpenWallet = onOpenWallet,
                    onRetry = { loading = true; loadFailure = null; reloadTick++ }
                )
            }
            return@DetailScaffold
        }
        val targetReady = if (scopeIsGroup) group != null else peer != null
        if (!targetReady || balance == null) {
            // §106: a bounded Box, not ScrollPage — EmptyState
            // scrolls itself, and a scrollable measured with an
            // infinite height throws on the first frame.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                EmptyState(
                    icon = Icons.Filled.Redeem,
                    title = stringResource(R.string.tcpay_packet_load_failed),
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
        if (showConfirm && total != null) {
            ScrollPage(padding) {
                TcpayConfirmContent(
                    app = app,
                    counterpartyName = if (scopeIsGroup) {
                        group?.displayName ?: ""
                    } else {
                        peer?.shownName ?: ""
                    },
                    amount = total!!,
                    note = null,
                    blessing = blessing.ifBlank { null },
                    showReturnLine = true,
                    onSend = { pin ->
                        scope.launch {
                            sending = true
                            sendError = null
                            when (val result = app.tcpay.sendPacket(
                                packetScope, peerOrGroupId, effectiveKind,
                                total!!, effectiveCount,
                                blessing.ifBlank { null },
                                if (giftMode) skin else null,
                                pin,
                                packetPasswordText.trim().takeIf { it.isNotEmpty() }
                            )) {
                                is TcpayRepository.Outcome.Ok -> {
                                    val created = result.value
                                    val cardOk = if (scopeIsGroup) {
                                        app.groups.sendPacket(
                                            peerOrGroupId, created.packetId,
                                            total!!, effectiveCount,
                                            packetKindWord(effectiveKind),
                                            if (giftMode) skin.key else null,
                                            blessing.ifBlank { null },
                                            packetPasswordText.trim().isNotEmpty()
                                        )
                                    } else {
                                        app.chat.sendPacket(
                                            peerOrGroupId, created.packetId,
                                            total!!, effectiveCount,
                                            packetKindWord(effectiveKind),
                                            if (giftMode) skin.key else null,
                                            blessing.ifBlank { null },
                                            packetPasswordText.trim().isNotEmpty()
                                        )
                                    }
                                    sending = false
                                    showConfirm = false
                                    if (cardOk) {
                                        onSent()
                                    } else {
                                        cardFailed = created
                                        cardFailedSnapshot = PacketCardSnapshot(
                                            total = total!!,
                                            count = effectiveCount,
                                            kind = effectiveKind,
                                            skin = skin,
                                            blessing = blessing.ifBlank { null }
                                        )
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
            // The receiver, fixed (§86.2): no changing it mid-send.
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (scopeIsGroup) {
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                (group?.displayName ?: "").take(1),
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    } else {
                        val receiver = peer!!
                        AvatarBlock(
                            displayName = receiver.shownName,
                            username = receiver.username,
                            size = 56,
                            avatarPath = receiver.avatarPath,
                            localAvatarFile = null
                        )
                    }
                    Column(modifier = Modifier.padding(start = 12.dp)) {
                        Text(
                            if (scopeIsGroup) {
                                group?.displayName ?: ""
                            } else {
                                peer!!.shownName
                            },
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (scopeIsGroup && memberCount > 0) {
                            Text(
                                stringResource(
                                    R.string.tcpay_packet_group_members, memberCount
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else if (!scopeIsGroup) {
                            Text(
                                stringResource(
                                    R.string.me_tchatid_line, peer!!.shownTChatId
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
            if (giftMode) {
                // §86.3: the six gift looks in one row — pick one.
                Text(
                    stringResource(R.string.tcpay_gift_pick_skin),
                    style = MaterialTheme.typography.titleSmall
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    for (option in TcpayLogic.GiftSkin.entries) {
                        val selected = option == skin
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (selected) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerLow
                                    }
                                )
                                .border(
                                    width = if (selected) 2.dp else 0.dp,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerLow
                                    },
                                    shape = RoundedCornerShape(12.dp)
                                )
                                .clickable { skin = option }
                                .padding(horizontal = 8.dp, vertical = 10.dp)
                        ) {
                            Icon(
                                giftSkinIcon(option),
                                contentDescription = null,
                                tint = if (selected) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(28.dp)
                            )
                            Text(
                                giftSkinName(option),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }
                }
            }
            if (scopeIsGroup && !giftMode) {
                // §86.2: normal vs lucky — only a group packet has
                // more than one share to split.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { kind = TcpayLogic.PacketKind.NORMAL },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            stringResource(R.string.tcpay_packet_kind_normal),
                            color = if (kind == TcpayLogic.PacketKind.NORMAL) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            }
                        )
                    }
                    OutlinedButton(
                        onClick = { kind = TcpayLogic.PacketKind.LUCKY },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            stringResource(R.string.tcpay_packet_kind_lucky),
                            color = if (kind == TcpayLogic.PacketKind.LUCKY) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            }
                        )
                    }
                }
                if (kind == TcpayLogic.PacketKind.LUCKY) {
                    Text(
                        stringResource(R.string.tcpay_packet_kind_lucky_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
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
            if (scopeIsGroup && !giftMode) {
                // §86.2: share stepper, 1..member count.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        stringResource(R.string.tcpay_packet_count_label),
                        style = MaterialTheme.typography.titleSmall
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { if (count > 1) count -= 1 },
                            enabled = count > 1
                        ) {
                            Icon(
                                Icons.Filled.Remove,
                                contentDescription = stringResource(
                                    R.string.tcpay_packet_count_less
                                )
                            )
                        }
                        Text(
                            stringResource(R.string.tcpay_packet_count_value, count),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(horizontal = 8.dp)
                        )
                        IconButton(
                            onClick = {
                                val cap = memberCount.takeIf { it > 0 } ?: count + 1
                                if (count < cap) count += 1
                            },
                            enabled = memberCount <= 0 || count < memberCount
                        ) {
                            Icon(
                                Icons.Filled.Add,
                                contentDescription = stringResource(
                                    R.string.tcpay_packet_count_more
                                )
                            )
                        }
                    }
                }
                if (check == TcpayLogic.PacketCheck.COUNT_OVER_GROUP) {
                    Text(
                        stringResource(
                            R.string.tcpay_packet_count_over_group, memberCount
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                if (check == TcpayLogic.PacketCheck.TOO_SMALL) {
                    Text(
                        stringResource(R.string.tcpay_packet_too_small),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
            OutlinedTextField(
                value = blessingText,
                onValueChange = { text ->
                    blessingText = text.take(TcpayLogic.NOTE_MAX)
                },
                label = { Text(stringResource(R.string.tcpay_packet_blessing_label)) },
                placeholder = {
                    Text(stringResource(R.string.tcpay_packet_default_blessing))
                },
                singleLine = true,
                supportingText = {
                    Text(
                        stringResource(
                            R.string.tcpay_note_count,
                            blessingText.length, TcpayLogic.NOTE_MAX
                        )
                    )
                },
                modifier = Modifier.fillMaxWidth()
            )
            // §121.10: the packet password — only for real packets,
            // never gifts (a gift is opened by its receiver alone).
            // The password is spoken in the chat; it only stops
            // people who do not know it.
            if (!giftMode) {
                OutlinedTextField(
                    value = packetPasswordText,
                    onValueChange = { text ->
                        packetPasswordText = text.take(40)
                    },
                    label = { Text(stringResource(R.string.tcpay_packet_password_label)) },
                    placeholder = {
                        Text(stringResource(R.string.tcpay_packet_password_hint))
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Text(
                stringResource(R.string.tcpay_packet_expiry_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (cardFailed != null) {
                // §86.2: the money already moved; only the card is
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
                            stringResource(R.string.tcpay_packet_card_send_failed),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Button(
                            onClick = {
                                val created = cardFailed ?: return@Button
                                val snap = cardFailedSnapshot ?: return@Button
                                scope.launch {
                                    cardRetrying = true
                                    val ok = if (scopeIsGroup) {
                                        app.groups.sendPacket(
                                            peerOrGroupId, created.packetId,
                                            snap.total, snap.count,
                                            packetKindWord(snap.kind),
                                            if (giftMode) snap.skin.key else null,
                                            snap.blessing,
                                            packetPasswordText.trim().isNotEmpty()
                                        )
                                    } else {
                                        app.chat.sendPacket(
                                            peerOrGroupId, created.packetId,
                                            snap.total, snap.count,
                                            packetKindWord(snap.kind),
                                            if (giftMode) snap.skin.key else null,
                                            snap.blessing,
                                            packetPasswordText.trim().isNotEmpty()
                                        )
                                    }
                                    cardRetrying = false
                                    if (ok) {
                                        cardFailed = null
                                        cardFailedSnapshot = null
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
                    enabled = total != null &&
                        check == TcpayLogic.PacketCheck.OK &&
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
                    Text(
                        stringResource(
                            if (giftMode) {
                                R.string.tcpay_gift_send_button
                            } else {
                                R.string.tcpay_packet_send_button
                            },
                            total ?: 0L
                        )
                    )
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
                stringResource(R.string.tcpay_packet_boundary),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/** The debited packet behind a failed card send (§88 F-T5): the retry re-sends exactly this. */
private data class PacketCardSnapshot(
    val total: Long,
    val count: Int,
    val kind: TcpayLogic.PacketKind,
    val skin: TcpayLogic.GiftSkin,
    val blessing: String?
)

/** The kind word the envelope and the RPC both spell (§86.1/§86.5). */
private fun packetKindWord(kind: TcpayLogic.PacketKind): String = when (kind) {
    TcpayLogic.PacketKind.NORMAL -> "normal"
    TcpayLogic.PacketKind.LUCKY -> "lucky"
    TcpayLogic.PacketKind.GIFT -> "gift"
}

/** The claim sheet's state (§86.4): loading → the server state, or an honest failure. */
private sealed interface PacketSheetUi {
    data object Loading : PacketSheetUi
    data class Failed(val failure: TcpayRepository.Failure) : PacketSheetUi
    data class Ready(val state: TcpayRepository.PacketState) : PacketSheetUi
}

/**
 * The packet sheet (§86.4): the centred card a tap on a packet
 * opens — the sender's avatar and name, the blessing, one big
 * status area and one main button. The sender never sees "开";
 * a claimed packet shows my share; a drained or expired one says
 * so plainly. A failed claim stays inside the sheet with its
 * reason — the sheet never closes pretending nothing happened.
 *
 * The host passes the sender's display name (it knows the message
 * the card came from); the sheet itself reads the authoritative
 * state from the server on open.
 */
@Composable
fun PacketSheet(
    app: TuxunChatApp,
    packetId: String,
    senderName: String?,
    senderAvatarPath: String?,
    senderUsername: String?,
    // §121.10: the chat card carries the password flag (envelope
    // `ppw`) — the server detail does not say whether a password
    // was set, so the host passes it from the decoded message.
    hasPassword: Boolean = false,
    onDismiss: () -> Unit,
    onOpenDetail: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var ui by remember { mutableStateOf<PacketSheetUi>(PacketSheetUi.Loading) }
    var claiming by remember { mutableStateOf(false) }
    var claimError by remember { mutableStateOf<TcpayRepository.Failure?>(null) }
    var justClaimed by remember { mutableStateOf<Long?>(null) }
    var packetPasswordText by remember { mutableStateOf("") }
    // §121.11: the best-luck name, resolved in load() once the
    // packet is drained — the sheet shows it under every state.
    var bestLuckName by remember { mutableStateOf<String?>(null) }
    var bestLuckIsMe by remember { mutableStateOf(false) }
    // The sender's face: the host may pass it (group pages know
    // the member), or the sheet resolves it from the server state
    // (1:1 pages pass null — the sender is the chat peer).
    var resolvedName by remember { mutableStateOf(senderName) }
    var resolvedAvatar by remember { mutableStateOf(senderAvatarPath) }
    var resolvedUsername by remember { mutableStateOf(senderUsername) }

    fun load() {
        scope.launch {
            when (val detail = app.tcpay.packetDetail(packetId)) {
                is TcpayRepository.Outcome.Ok -> {
                    val packet = detail.value
                    if (packet == null) {
                        ui = PacketSheetUi.Failed(TcpayRepository.Failure.UNKNOWN)
                    } else {
                        ui = PacketSheetUi.Ready(packet)
                        // §121.11: best luck — same rule as the
                        // detail page (drained lucky only, biggest
                        // share, tie → earliest claim).
                        val displayNow = TcpayLogic.displayPacketStatus(
                            packet.status, packet.expiresAtMs,
                            System.currentTimeMillis()
                        )
                        val bestId = if (
                            packet.kind == TcpayLogic.PacketKind.LUCKY &&
                            displayNow == TcpayLogic.PacketStatus.DRAINED &&
                            packet.claims.isNotEmpty()
                        ) {
                            packet.claims.maxByOrNull { it.amount }?.let { max ->
                                packet.claims.filter { it.amount == max.amount }
                                    .minByOrNull { it.createdAtMs }?.claimerId
                            }
                        } else {
                            null
                        }
                        if (bestId != null) {
                            val myId = app.chat.myId()
                            if (myId != null && bestId == myId) {
                                bestLuckIsMe = true
                                bestLuckName = null
                            } else {
                                val profiles = app.friends.loadProfiles(
                                    listOf(bestId)
                                )
                                if (profiles is RepoOutcome.Ok) {
                                    bestLuckName = profiles.value[bestId]?.let {
                                        app.displayName(it)
                                    }
                                }
                            }
                        }
                        if (senderName == null) {
                            val profiles = app.friends.loadProfiles(
                                listOf(packet.senderId)
                            )
                            val profile = if (profiles is RepoOutcome.Ok) {
                                profiles.value[packet.senderId]
                            } else {
                                null
                            }
                            resolvedName = profile?.let { app.displayName(it) }
                            resolvedAvatar = profile?.avatarPath
                            resolvedUsername = profile?.username
                        }
                    }
                }
                is TcpayRepository.Outcome.Failed ->
                    ui = PacketSheetUi.Failed(detail.failure)
                TcpayRepository.Outcome.NotConfigured ->
                    ui = PacketSheetUi.Failed(TcpayRepository.Failure.UNKNOWN)
            }
        }
    }

    LaunchedEffect(packetId) { load() }

    Dialog(onDismissRequest = onDismiss) {
        Card(
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when (val current = ui) {
                    PacketSheetUi.Loading -> {
                        CircularProgressIndicator()
                    }
                    is PacketSheetUi.Failed -> {
                        Text(
                            stringResource(R.string.tcpay_packet_sheet_failed),
                            style = MaterialTheme.typography.titleMedium,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            stringResource(tcpayFailureText(current.failure)),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        OutlinedButton(onClick = { load() }) {
                            Text(stringResource(R.string.common_retry))
                        }
                    }
                    is PacketSheetUi.Ready -> {
                        val state = current.state
                        val myId = app.chat.myId()
                        val mine = myId != null && state.senderId == myId
                        val display = TcpayLogic.displayPacketStatus(
                            state.status, state.expiresAtMs,
                            System.currentTimeMillis()
                        )
                        val isGift = state.kind == TcpayLogic.PacketKind.GIFT
                        Box(
                            modifier = Modifier
                                .size(72.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.errorContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                if (isGift) {
                                    giftSkinIcon(
                                        TcpayLogic.GiftSkin.ofKey(state.skin)
                                    )
                                } else {
                                    Icons.Filled.Redeem
                                },
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(36.dp)
                            )
                        }
                        if (!mine) {
                            AvatarBlock(
                                displayName = resolvedName
                                    ?: stringResource(
                                        R.string.tcpay_packet_unknown_person
                                    ),
                                username = resolvedUsername ?: "",
                                size = 48,
                                avatarPath = resolvedAvatar,
                                localAvatarFile = null
                            )
                        }
                        Text(
                            resolvedName ?: stringResource(
                                R.string.tcpay_packet_unknown_person
                            ),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            state.blessing?.takeIf { it.isNotBlank() }
                                ?: stringResource(
                                    R.string.tcpay_packet_default_blessing
                                ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        val claimed = justClaimed
                        when {
                            claimed != null -> {
                                Text(
                                    stringResource(
                                        R.string.tcpay_packet_sheet_claimed_amount,
                                        claimed
                                    ),
                                    style = MaterialTheme.typography.displaySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    stringResource(R.string.tcpay_packet_sheet_in_wallet),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                TextButton(onClick = {
                                    onDismiss()
                                    onOpenDetail(packetId)
                                }) {
                                    Text(
                                        stringResource(
                                            R.string.tcpay_packet_sheet_see_all
                                        )
                                    )
                                }
                            }
                            mine -> {
                                Text(
                                    stringResource(
                                        R.string.tcpay_packet_sheet_mine,
                                        state.claimedCount, state.totalCount,
                                        state.claimedAmount, state.totalAmount
                                    ),
                                    style = MaterialTheme.typography.titleMedium,
                                    textAlign = TextAlign.Center
                                )
                                TextButton(onClick = {
                                    onDismiss()
                                    onOpenDetail(packetId)
                                }) {
                                    Text(
                                        stringResource(
                                            R.string.tcpay_packet_sheet_see_all
                                        )
                                    )
                                }
                            }
                            state.myClaimAmount > 0L -> {
                                Text(
                                    stringResource(
                                        R.string.tcpay_packet_sheet_claimed_amount,
                                        state.myClaimAmount
                                    ),
                                    style = MaterialTheme.typography.displaySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    stringResource(R.string.tcpay_packet_sheet_in_wallet),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                TextButton(onClick = {
                                    onDismiss()
                                    onOpenDetail(packetId)
                                }) {
                                    Text(
                                        stringResource(
                                            R.string.tcpay_packet_sheet_see_all
                                        )
                                    )
                                }
                            }
                            display == TcpayLogic.PacketStatus.DRAINED -> {
                                Text(
                                    stringResource(
                                        // §89.3: a claimed gift was
                                        // accepted, not "claimed"
                                        // like a red packet.
                                        if (isGift) {
                                            R.string.tcpay_packet_sheet_gift_claimed
                                        } else {
                                            R.string.tcpay_packet_sheet_drained
                                        }
                                    ),
                                    style = MaterialTheme.typography.titleMedium,
                                    textAlign = TextAlign.Center
                                )
                                TextButton(onClick = {
                                    onDismiss()
                                    onOpenDetail(packetId)
                                }) {
                                    Text(
                                        stringResource(
                                            R.string.tcpay_packet_sheet_see_all
                                        )
                                    )
                                }
                            }
                            display == TcpayLogic.PacketStatus.CLOSED -> {
                                Text(
                                    stringResource(R.string.tcpay_packet_sheet_expired),
                                    style = MaterialTheme.typography.titleMedium,
                                    textAlign = TextAlign.Center
                                )
                                TextButton(onClick = {
                                    onDismiss()
                                    onOpenDetail(packetId)
                                }) {
                                    Text(
                                        stringResource(
                                            R.string.tcpay_packet_sheet_see_all
                                        )
                                    )
                                }
                            }
                            else -> {
                                Text(
                                    stringResource(
                                        R.string.tcpay_packet_sheet_open_hint,
                                        state.claimedCount, state.totalCount
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                                // §121.10: a password packet asks for
                                // the password before it can be opened.
                                if (hasPassword) {
                                    OutlinedTextField(
                                        value = packetPasswordText,
                                        onValueChange = { text ->
                                            packetPasswordText = text.take(40)
                                        },
                                        label = {
                                            Text(
                                                stringResource(
                                                    R.string.tcpay_packet_password_label
                                                )
                                            )
                                        },
                                        placeholder = {
                                            Text(
                                                stringResource(
                                                    R.string.tcpay_packet_password_hint
                                                )
                                            )
                                        },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                Button(
                                    onClick = {
                                        scope.launch {
                                            claiming = true
                                            claimError = null
                                            when (val result = app.tcpay.claimPacket(
                                                packetId,
                                                packetPasswordText.trim()
                                                    .takeIf { it.isNotEmpty() }
                                            )) {
                                                is TcpayRepository.Outcome.Ok -> {
                                                    when (result.value.status) {
                                                        "claimed" -> {
                                                            justClaimed = result.value.amount
                                                            load()
                                                        }
                                                        "already" -> {
                                                            justClaimed = result.value.amount
                                                            load()
                                                        }
                                                        else -> load()
                                                    }
                                                }
                                                is TcpayRepository.Outcome.Failed -> {
                                                    claimError = result.failure
                                                    if (result.failure ==
                                                        TcpayRepository.Failure
                                                            .WRONG_PACKET_PASSWORD
                                                    ) {
                                                        packetPasswordText = ""
                                                    }
                                                }
                                                TcpayRepository.Outcome.NotConfigured ->
                                                    claimError =
                                                        TcpayRepository.Failure.UNKNOWN
                                            }
                                            claiming = false
                                        }
                                    },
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
                                        stringResource(
                                            // §88 F-T6: a gift is
                                            // accepted, not "opened".
                                            if (isGift) {
                                                R.string.tcpay_gift_sheet_open
                                            } else {
                                                R.string.tcpay_packet_sheet_open
                                            }
                                        )
                                    )
                                }
                                if (claimError != null) {
                                    Text(
                                        stringResource(tcpayFailureText(claimError!!)),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.error,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }
                        // §121.11: best luck, once the lucky packet
                        // is drained — the detail page's rule, shown
                        // here too so the sheet says who won it.
                        if (state.kind == TcpayLogic.PacketKind.LUCKY &&
                            display == TcpayLogic.PacketStatus.DRAINED &&
                            state.claims.isNotEmpty()
                        ) {
                            Text(
                                if (bestLuckIsMe) {
                                    stringResource(R.string.tcpay_best_luck_you)
                                } else {
                                    stringResource(
                                        R.string.tcpay_best_luck,
                                        bestLuckName ?: stringResource(
                                            R.string.tcpay_packet_unknown_person
                                        )
                                    )
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * The packet detail page (§86.4): the packet header (sender,
 * blessing, total / shares, status line) and the claim list in
 * claim-time order. A lucky packet that is fully claimed marks
 * the biggest share "手气最佳" — only once drained, never
 * mid-claim, and a tie goes to the earliest claim.
 */
@Composable
fun TcpayPacketDetailScreen(
    app: TuxunChatApp,
    packetId: String,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<TcpayRepository.PacketState?>(null) }
    var names by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var loading by remember { mutableStateOf(true) }
    var loadFailure by remember { mutableStateOf<TcpayRepository.Failure?>(null) }
    val unknownPerson = stringResource(R.string.tcpay_packet_unknown_person)

    fun load() {
        scope.launch {
            loading = true
            when (val detail = app.tcpay.packetDetail(packetId)) {
                is TcpayRepository.Outcome.Ok -> {
                    val packet = detail.value
                    state = packet
                    if (packet != null) {
                        val ids = (listOf(packet.senderId) +
                            packet.claims.map { it.claimerId }).distinct()
                        val profiles = app.friends.loadProfiles(ids)
                        if (profiles is RepoOutcome.Ok) {
                            names = profiles.value.mapValues { (_, profile) ->
                                app.displayName(profile)
                            }
                        }
                    }
                }
                is TcpayRepository.Outcome.Failed -> loadFailure = detail.failure
                TcpayRepository.Outcome.NotConfigured ->
                    loadFailure = TcpayRepository.Failure.UNKNOWN
            }
            loading = false
        }
    }

    LaunchedEffect(packetId) { load() }

    DetailScaffold(
        title = stringResource(R.string.tcpay_packet_detail_title),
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
        val packet = state
        if (packet == null) {
            // §110.6: RPC_MISSING maps to the ServerPending card
            // like every other payment surface — the generic
            // failure page below buries the "server still one
            // step away" copy under a failure title.
            if (loadFailure == TcpayRepository.Failure.RPC_MISSING) {
                ScrollPage(padding) {
                    TcpayServerPendingCard(onRetry = { load() })
                }
                return@DetailScaffold
            }
            // §106: a bounded Box, not ScrollPage — EmptyState
            // scrolls itself, and a scrollable measured with an
            // infinite height throws on the first frame.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                EmptyState(
                    icon = Icons.Filled.Redeem,
                    title = stringResource(R.string.tcpay_packet_detail_failed),
                    subtitle = stringResource(
                        tcpayFailureText(loadFailure ?: TcpayRepository.Failure.UNKNOWN)
                    ),
                    buttonText = stringResource(R.string.common_retry),
                    onButton = { load() }
                )
            }
            return@DetailScaffold
        }
        val display = TcpayLogic.displayPacketStatus(
            packet.status, packet.expiresAtMs, System.currentTimeMillis()
        )
        val isGift = packet.kind == TcpayLogic.PacketKind.GIFT
        // §86.4: best luck is the biggest share of a drained lucky
        // packet; a tie goes to the earliest claim.
        val bestClaimerId = if (
            packet.kind == TcpayLogic.PacketKind.LUCKY &&
            display == TcpayLogic.PacketStatus.DRAINED &&
            packet.claims.isNotEmpty()
        ) {
            packet.claims.maxByOrNull { it.amount }?.let { max ->
                packet.claims.filter { it.amount == max.amount }
                    .minByOrNull { it.createdAtMs }?.claimerId
            }
        } else {
            null
        }
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item(key = "header") {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.error),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                if (isGift) {
                                    giftSkinIcon(
                                        TcpayLogic.GiftSkin.ofKey(packet.skin)
                                    )
                                } else {
                                    Icons.Filled.Redeem
                                },
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onError,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                        Text(
                            names[packet.senderId] ?: unknownPerson,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Text(
                            packet.blessing?.takeIf { it.isNotBlank() }
                                ?: stringResource(
                                    R.string.tcpay_packet_default_blessing
                                ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            stringResource(
                                R.string.tcpay_packet_detail_total,
                                packet.totalAmount, packet.totalCount
                            ),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Text(
                            when (display) {
                                TcpayLogic.PacketStatus.DRAINED ->
                                    stringResource(
                                        // §89.3: a claimed gift was
                                        // accepted, not "claimed"
                                        // like a red packet.
                                        if (isGift) {
                                            R.string.tcpay_packet_detail_gift_claimed
                                        } else {
                                            R.string.tcpay_packet_detail_drained
                                        }
                                    )
                                TcpayLogic.PacketStatus.CLOSED ->
                                    stringResource(
                                        R.string.tcpay_packet_detail_expired,
                                        packet.totalAmount - packet.claimedAmount
                                    )
                                else -> stringResource(
                                    R.string.tcpay_packet_detail_remaining,
                                    packet.claimedCount, packet.totalCount
                                )
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }
            if (packet.claims.isEmpty()) {
                item(key = "claims-empty") {
                    Text(
                        stringResource(R.string.tcpay_packet_detail_no_claims),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            } else {
                items(packet.claims, key = { it.claimerId }) { claim ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AvatarBlock(
                            displayName = names[claim.claimerId] ?: unknownPerson,
                            username = "",
                            size = 40,
                            avatarPath = null,
                            localAvatarFile = null
                        )
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 12.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    names[claim.claimerId] ?: unknownPerson,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (claim.claimerId == bestClaimerId) {
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        stringResource(
                                            R.string.tcpay_packet_best_luck
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            Text(
                                ChatLogic.separatorLabel(
                                    claim.createdAtMs,
                                    java.time.ZoneId.systemDefault(),
                                    System.currentTimeMillis()
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            stringResource(
                                R.string.tcpay_packet_claim_amount, claim.amount
                            ),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
    }
}
