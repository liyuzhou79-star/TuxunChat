package com.tuxunchat.android.ui.contacts

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PersonSearch
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.Backend
import com.tuxunchat.android.data.Friendship
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.RelationState
import com.tuxunchat.android.data.Relations
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.ui.common.GroupDivider
import com.tuxunchat.android.ui.common.CardRowColors
import com.tuxunchat.android.util.HapticLevel
import kotlinx.coroutines.launch

private sealed interface SearchUi {
    data object Idle : SearchUi
    data object Loading : SearchUi
    data class Results(val hits: List<Profile>) : SearchUi
    data class Failed(val message: String) : SearchUi
}

@Composable
fun AddFriendScreen(
    app: TuxunChatApp,
    myProfile: Profile,
    onOpenMyQr: () -> Unit,
    onOpenNewFriends: () -> Unit,
    onOpenFriendProfile: (String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var ui by remember { mutableStateOf<SearchUi>(SearchUi.Idle) }
    var friendships by remember { mutableStateOf<List<Friendship>>(emptyList()) }
    var sendingTo by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        val outcome = app.friends.loadFriendships()
        if (outcome is RepoOutcome.Ok) friendships = outcome.value
    }

    fun toast(text: String) {
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }

    val requestSentText = stringResource(R.string.contacts_request_sent)
    val notConfiguredSendText = stringResource(R.string.contacts_not_configured_send)
    val notConfiguredSearchText = stringResource(R.string.contacts_not_configured_search)

    fun search() {
        val q = query.trim()
        if (q.isEmpty()) return
        app.haptics.perform(HapticLevel.L1)
        ui = SearchUi.Loading
        scope.launch {
            when (val outcome = app.friends.searchUsers(q)) {
                is RepoOutcome.Ok -> ui = SearchUi.Results(outcome.value)
                is RepoOutcome.Failed -> {
                    app.haptics.perform(HapticLevel.L4)
                    ui = SearchUi.Failed(outcome.message)
                }
                RepoOutcome.NotConfigured -> ui = SearchUi.Failed(notConfiguredSearchText)
            }
        }
    }

    fun sendRequest(target: Profile) {
        sendingTo = target.id
        scope.launch {
            when (val outcome = app.friends.sendRequest(target.id)) {
                is RepoOutcome.Ok -> {
                    app.haptics.perform(HapticLevel.L2)
                    toast(requestSentText)
                    val fresh = app.friends.loadFriendships()
                    if (fresh is RepoOutcome.Ok) friendships = fresh.value
                }
                is RepoOutcome.Failed -> {
                    app.haptics.perform(HapticLevel.L4)
                    toast(outcome.message)
                }
                RepoOutcome.NotConfigured -> toast(notConfiguredSendText)
            }
            sendingTo = null
        }
    }

    DetailScaffold(title = stringResource(R.string.contacts_add_title), onBack = onBack) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (!Backend.isReady) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                ) {
                    Text(
                        stringResource(R.string.contacts_server_not_ready),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text(stringResource(R.string.contacts_search_label)) },
                    singleLine = true,
                    shape = RoundedCornerShape(24.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { search() }),
                    modifier = Modifier.weight(1f)
                )
                Button(onClick = { search() }) { Text(stringResource(R.string.common_search)) }
            }
            Box(modifier = Modifier.weight(1f)) {
                when (val state = ui) {
                    SearchUi.Idle -> EmptyState(
                        icon = Icons.Filled.PersonSearch,
                        title = stringResource(R.string.contacts_idle_title),
                        subtitle = stringResource(R.string.contacts_idle_sub),
                        buttonText = stringResource(R.string.contacts_idle_button),
                        onButton = {
                            app.haptics.perform(HapticLevel.L1)
                            onOpenMyQr()
                        }
                    )
                    SearchUi.Loading -> Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) { CircularProgressIndicator() }
                    is SearchUi.Failed -> EmptyState(
                        icon = Icons.Filled.WifiOff,
                        title = state.message,
                        subtitle = stringResource(R.string.contacts_check_network),
                        buttonText = stringResource(R.string.common_retry),
                        onButton = { search() }
                    )
                    is SearchUi.Results -> {
                        if (state.hits.isEmpty()) {
                            EmptyState(
                                icon = Icons.Filled.SearchOff,
                                title = stringResource(R.string.contacts_not_found_title),
                                subtitle = stringResource(R.string.contacts_not_found_sub)
                            )
                        } else {
                            LazyColumn(
                                contentPadding = PaddingValues(vertical = 8.dp),
                                modifier = Modifier.fillMaxSize()
                            ) {
                                itemsIndexed(state.hits, key = { _, item -> item.id }) { index, hit ->
                                    val relation = Relations.stateBetween(
                                        myProfile.id, hit.id, friendships
                                    )
                                    Column {
                                                                            SearchResultRow(
                                        app = app,
                                        profile = hit,
                                        relation = relation,
                                        sending = sendingTo == hit.id,
                                        onAdd = { sendRequest(hit) },
                                        onOpenNewFriends = onOpenNewFriends,
                                        onOpen = { onOpenFriendProfile(hit.id) }
                                    )
                                        if (index < state.hits.lastIndex) {
                                            GroupDivider(72.dp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                ListItem(
                    colors = CardRowColors(),
                    headlineContent = { Text(stringResource(R.string.contacts_my_qr)) },
                    supportingContent = { Text(stringResource(R.string.contacts_my_qr_sub)) },
                    leadingContent = { Icon(Icons.Filled.QrCode, contentDescription = null) },
                    modifier = Modifier.clickableRow {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenMyQr()
                    }
                )
            }
        }
    }
}

@Composable
private fun SearchResultRow(
    app: TuxunChatApp,
    profile: Profile,
    relation: RelationState,
    sending: Boolean,
    onAdd: () -> Unit,
    onOpenNewFriends: () -> Unit,
    onOpen: () -> Unit
) {
    // §128.4: search hits show under my remark when I set one
    // (§13.2) — the main search page already does this; the
    // add-friend search used to show the plain nickname.
    val shown = app.displayProfile(profile)
    ListItem(
        headlineContent = { Text(shown.shownName) },
        supportingContent = { Text(stringResource(R.string.me_username_line, profile.shownTChatId)) },
        leadingContent = {
            AvatarBlock(displayName = shown.shownName, username = profile.username, size = 48)
        },
        trailingContent = {
            when (relation) {
                RelationState.SELF -> Text(
                    stringResource(R.string.contacts_self),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                RelationState.FRIEND -> OutlinedButton(onClick = onOpen) { Text(stringResource(R.string.contacts_already_friend)) }
                RelationState.OUTGOING_PENDING -> TextButton(onClick = {}, enabled = false) {
                    Text(stringResource(R.string.contacts_waiting))
                }
                RelationState.INCOMING_PENDING -> Button(onClick = {
                    app.haptics.perform(HapticLevel.L1)
                    onOpenNewFriends()
                }) { Text(stringResource(R.string.contacts_handle)) }
                RelationState.NONE -> Button(
                    onClick = {
                        app.haptics.perform(HapticLevel.L1)
                        onAdd()
                    },
                    enabled = !sending
                ) {
                    if (sending) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .padding(end = 8.dp)
                                .size(16.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            Icons.Filled.PersonAdd,
                            contentDescription = null,
                            modifier = Modifier.padding(end = 6.dp)
                        )
                    }
                    Text(stringResource(R.string.common_add))
                }
            }
        },
        modifier = Modifier.clickableRow {
            app.haptics.perform(HapticLevel.L1)
            onOpen()
        }
    )
}
