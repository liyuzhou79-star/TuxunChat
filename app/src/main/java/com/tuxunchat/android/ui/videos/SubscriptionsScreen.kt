package com.tuxunchat.android.ui.videos

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.SubscriptionsRepository
import kotlinx.coroutines.launch

/**
 * Subscription management (§59.25): add a channel by link, handle
 * or id; see each channel's pull state; unsubscribe. Everything
 * on this page is a local fact about this phone — the honest
 * note at the bottom says so in plain words.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubscriptionsScreen(
    app: TuxunChatApp,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val subsData by app.videoSubs.data.collectAsState()
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }

    val errInvalid = stringResource(R.string.subs_err_invalid)
    val errNotFound = stringResource(R.string.subs_err_notfound)
    val errNetwork = stringResource(R.string.subs_err_network)
    val errDuplicate = stringResource(R.string.subs_err_duplicate)
    val errCap = stringResource(R.string.subs_err_cap)
    val addedTemplate = stringResource(R.string.subs_added)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.subs_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.common_back)
                        )
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            stringResource(R.string.subs_add_title),
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            stringResource(R.string.subs_add_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedTextField(
                            value = input,
                            onValueChange = {
                                input = it
                                error = null
                            },
                            label = { Text(stringResource(R.string.subs_input_label)) },
                            isError = error != null,
                            supportingText = error?.let { msg -> { Text(msg) } },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = {
                                adding = true
                                error = null
                                scope.launch {
                                    val outcome =
                                        app.subscriptions.addSubscription(input)
                                    adding = false
                                    when (outcome) {
                                        is SubscriptionsRepository.AddOutcome.Added -> {
                                            input = ""
                                            android.widget.Toast.makeText(
                                                context,
                                                addedTemplate.format(outcome.channel.name),
                                                android.widget.Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                        SubscriptionsRepository.AddOutcome.AlreadySubscribed ->
                                            error = errDuplicate
                                        SubscriptionsRepository.AddOutcome.InvalidInput ->
                                            error = errInvalid
                                        SubscriptionsRepository.AddOutcome.NotFound ->
                                            error = errNotFound
                                        SubscriptionsRepository.AddOutcome.NetworkFailed ->
                                            error = errNetwork
                                        SubscriptionsRepository.AddOutcome.CapReached ->
                                            error = errCap
                                    }
                                }
                            },
                            enabled = !adding && input.isNotBlank(),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (adding) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Text(stringResource(R.string.subs_add))
                            }
                        }
                    }
                }
            }

            if (subsData.channels.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 40.dp, horizontal = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            Icons.Filled.Subscriptions,
                            contentDescription = null,
                            modifier = Modifier.size(48.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            stringResource(R.string.subs_empty_title),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            stringResource(R.string.subs_empty_sub),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                items(subsData.channels, key = { it.channelId }) { channel ->
                    val itemCount = subsData.items.count {
                        it.channelId == channel.channelId
                    }
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ChannelAvatar(channel = channel, size = 40)
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(start = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    channel.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                )
                                Text(
                                    when {
                                        channel.hasError ->
                                            stringResource(R.string.subs_channel_error)
                                        itemCount > 0 ->
                                            stringResource(
                                                R.string.subs_channel_items, itemCount
                                            )
                                        else ->
                                            stringResource(R.string.subs_channel_waiting)
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (channel.hasError) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                            TextButton(
                                onClick = {
                                    app.videoSubs.removeChannel(channel.channelId)
                                }
                            ) {
                                Text(stringResource(R.string.subs_unsubscribe))
                            }
                        }
                    }
                }
            }

            item {
                Text(
                    stringResource(R.string.subs_local_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
    }
}
