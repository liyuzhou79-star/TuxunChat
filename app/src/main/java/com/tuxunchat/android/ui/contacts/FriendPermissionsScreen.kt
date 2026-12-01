package com.tuxunchat.android.ui.contacts

import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PersonOff
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.FriendPermissions
import com.tuxunchat.android.data.Friendship
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.ui.common.CardRowColors
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.ui.common.GroupDivider
import com.tuxunchat.android.ui.common.ScrollPage
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.util.HapticLevel
import kotlinx.coroutines.launch

private sealed interface PermUi {
    data object Loading : PermUi
    data class Failed(val message: String) : PermUi
    data class Loaded(val access: FriendPermissions.Access) : PermUi
}

/**
 * Per-friend Moments permissions (design card §29.4, WeChat
 * layout): a two-choice group on top （仅聊天 = both switches on),
 * then the two Moments switches. Every change saves immediately;
 * a failed save rolls the switch back and says why, in plain
 * words. The flags live on the shared friendships row, so the
 * other side's client applies "don't let them see mine" when it
 * assembles its feed.
 */
@Composable
fun FriendPermissionsScreen(
    app: TuxunChatApp,
    myProfile: Profile,
    userId: String,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var ui by remember { mutableStateOf<PermUi>(PermUi.Loading) }
    var saving by remember { mutableStateOf(false) }

    val loadFailedText = stringResource(R.string.perm_load_failed)
    val notConfiguredText = stringResource(R.string.contacts_not_configured)

    fun toast(text: String) {
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }

    suspend fun load() {
        when (val outcome = app.friends.loadFriendships()) {
            is RepoOutcome.Ok -> {
                val row = outcome.value.firstOrNull {
                    it.otherId(myProfile.id) == userId &&
                        it.status == Friendship.STATUS_ACCEPTED
                }
                ui = if (row == null) {
                    PermUi.Failed(loadFailedText)
                } else {
                    PermUi.Loaded(FriendPermissions.myAccess(row, myProfile.id))
                }
            }
            is RepoOutcome.Failed -> ui = PermUi.Failed(outcome.message)
            RepoOutcome.NotConfigured -> ui = PermUi.Failed(notConfiguredText)
        }
    }

    LaunchedEffect(userId) { load() }

    fun apply(next: FriendPermissions.Access) {
        val previous = (ui as? PermUi.Loaded)?.access ?: return
        if (next == previous || saving) return
        ui = PermUi.Loaded(next)
        saving = true
        scope.launch {
            when (val outcome = app.friends.setMomentsAccess(
                userId, next.blockPeerView, next.hidePeerMoments
            )) {
                is RepoOutcome.Ok -> app.haptics.perform(HapticLevel.L2)
                is RepoOutcome.Failed -> {
                    ui = PermUi.Loaded(previous)
                    app.haptics.perform(HapticLevel.L4)
                    toast(outcome.message)
                }
                RepoOutcome.NotConfigured -> {
                    ui = PermUi.Loaded(previous)
                    app.haptics.perform(HapticLevel.L4)
                    toast(notConfiguredText)
                }
            }
            saving = false
        }
    }

    DetailScaffold(title = stringResource(R.string.perm_title), onBack = onBack) { padding ->
        when (val state = ui) {
            PermUi.Loading -> Box(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center
            ) { CircularProgressIndicator() }
            is PermUi.Failed -> Box(modifier = Modifier.padding(padding)) {
                EmptyState(
                    icon = Icons.Filled.PersonOff,
                    title = state.message,
                    buttonText = stringResource(R.string.common_retry),
                    onButton = {
                        ui = PermUi.Loading
                        scope.launch { load() }
                    }
                )
            }
            is PermUi.Loaded -> {
                val access = state.access
                val chatOnly = FriendPermissions.isChatOnly(access)
                ScrollPage(padding) {
                    Text(
                        stringResource(R.string.perm_section_set),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Card {
                        Column {
                            ListItem(
                                colors = CardRowColors(),
                                headlineContent = {
                                    Text(stringResource(R.string.perm_option_full))
                                },
                                trailingContent = {
                                    if (!chatOnly) {
                                        Icon(
                                            Icons.Filled.Check,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                },
                                modifier = Modifier.clickableRow {
                                    app.haptics.perform(HapticLevel.L1)
                                    apply(
                                        FriendPermissions.Access(
                                            blockPeerView = false,
                                            hidePeerMoments = false
                                        )
                                    )
                                }
                            )
                            GroupDivider(16.dp)
                            ListItem(
                                colors = CardRowColors(),
                                headlineContent = {
                                    Text(stringResource(R.string.perm_option_chat_only))
                                },
                                trailingContent = {
                                    if (chatOnly) {
                                        Icon(
                                            Icons.Filled.Check,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                },
                                modifier = Modifier.clickableRow {
                                    app.haptics.perform(HapticLevel.L1)
                                    apply(
                                        FriendPermissions.Access(
                                            blockPeerView = true,
                                            hidePeerMoments = true
                                        )
                                    )
                                }
                            )
                        }
                    }
                    Text(
                        stringResource(R.string.perm_section_moments),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Card {
                        Column {
                            ListItem(
                                colors = CardRowColors(),
                                headlineContent = {
                                    Text(stringResource(R.string.perm_block_peer))
                                },
                                trailingContent = {
                                    Switch(
                                        checked = access.blockPeerView,
                                        enabled = !saving,
                                        onCheckedChange = { on ->
                                            apply(access.copy(blockPeerView = on))
                                        }
                                    )
                                }
                            )
                            GroupDivider(16.dp)
                            ListItem(
                                colors = CardRowColors(),
                                headlineContent = {
                                    Text(stringResource(R.string.perm_hide_peer))
                                },
                                trailingContent = {
                                    Switch(
                                        checked = access.hidePeerMoments,
                                        enabled = !saving,
                                        onCheckedChange = { on ->
                                            apply(access.copy(hidePeerMoments = on))
                                        }
                                    )
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
