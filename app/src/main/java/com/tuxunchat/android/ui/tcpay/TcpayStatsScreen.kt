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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.data.TcpayRepository
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.ScrollPage
import kotlinx.coroutines.launch

/**
 * Packet statistics (§121.6, WeChat reference #15): the red
 * header with the year's big total, "N 收到红包 / M 手气最佳",
 * then who sent the most. The year switches between this year
 * and last year; every number comes from the server, so a missing
 * schema-v28 shows the server-pending card, never a fake zero.
 */
@Composable
fun TcpayStatsScreen(
    app: TuxunChatApp,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val thisYear = java.time.LocalDate.now().year
    var year by remember { mutableStateOf(thisYear) }
    var stats by remember { mutableStateOf<TcpayRepository.PacketStats?>(null) }
    var loading by remember { mutableStateOf(true) }
    var loadFailure by remember { mutableStateOf<TcpayRepository.Failure?>(null) }
    var names by remember { mutableStateOf<Map<String, String>>(emptyMap()) }

    fun load(targetYear: Int) {
        scope.launch {
            loading = true
            loadFailure = null
            when (val result = app.tcpay.packetStats(targetYear)) {
                is TcpayRepository.Outcome.Ok -> {
                    stats = result.value
                    val ids = result.value.byPerson.map { it.userId }.distinct()
                    if (ids.isNotEmpty()) {
                        when (val profiles = app.friends.loadProfiles(ids)) {
                            is RepoOutcome.Ok -> {
                                names = ids.mapNotNull { id ->
                                    profiles.value[id]?.let { id to it.shownName }
                                }.toMap()
                            }
                            else -> Unit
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

    LaunchedEffect(year) { load(year) }

    DetailScaffold(
        title = stringResource(R.string.tcpay_stats_title),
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
                TcpayServerPendingCard(onRetry = { load(year) })
            }
            return@DetailScaffold
        }
        val current = stats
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { year = thisYear },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        stringResource(R.string.tcpay_stats_year_this),
                        color = if (year == thisYear) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }
                    )
                }
                OutlinedButton(
                    onClick = { year = thisYear - 1 },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        stringResource(R.string.tcpay_stats_year_last),
                        color = if (year == thisYear - 1) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }
                    )
                }
            }
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        stringResource(R.string.tcpay_stats_total),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                    Text(
                        "${current.totalReceived} ${stringResource(R.string.tcpay_coins_unit)}",
                        style = MaterialTheme.typography.displayMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                    Text(
                        stringResource(
                            R.string.tcpay_stats_count_line,
                            current.receivedCount, current.luckyBestCount
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        textAlign = TextAlign.Center
                    )
                }
            }
            if (current.receivedCount == 0) {
                Text(
                    stringResource(R.string.tcpay_stats_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            } else if (current.byPerson.isNotEmpty()) {
                Text(
                    stringResource(R.string.tcpay_stats_by_person),
                    style = MaterialTheme.typography.titleSmall
                )
                for (person in current.byPerson) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        AvatarBlock(
                            displayName = names[person.userId] ?: "",
                            username = "",
                            size = 40,
                            avatarPath = null,
                            localAvatarFile = null
                        )
                        Column(modifier = Modifier.padding(start = 12.dp)) {
                            Text(
                                names[person.userId]
                                    ?: stringResource(
                                        R.string.tcpay_packet_unknown_person
                                    ),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                stringResource(
                                    R.string.tcpay_stats_person_line,
                                    person.count
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        Text(
                            "${person.total} ${stringResource(R.string.tcpay_coins_unit)}",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
        }
    }
}
