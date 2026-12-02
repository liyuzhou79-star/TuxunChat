package com.tuxunchat.android.ui.chats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.ScrollPage
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.ui.common.CardRowColors
import com.tuxunchat.android.ui.common.GroupDivider
import com.tuxunchat.android.util.HapticLevel
import kotlinx.coroutines.launch

/**
 * One-to-one chat info page (design card §17.6): peer card,
 * per-conversation do-not-disturb, chat background, chat files,
 * and clear-history (local only, said plainly). Reached from the
 * chat page's top-bar "···".
 */
@Composable
fun ChatInfoScreen(
    app: TuxunChatApp,
    myProfile: Profile,
    peerId: String,
    onOpenPeerProfile: () -> Unit,
    onOpenChatBackground: () -> Unit,
    onOpenChatFiles: () -> Unit,
    onOpenHistory: () -> Unit = {},
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val isSelf = peerId == myProfile.id
    var peer by remember { mutableStateOf<Profile?>(if (isSelf) myProfile else null) }
    val convStates by app.chatStore.convStates.collectAsState()
    val muted = convStates[peerId]?.muted == true
    val strongReminder = convStates[peerId]?.strongReminder == true
    val pinned = convStates[peerId]?.pinned == true
    var confirmClear by remember { mutableStateOf(false) }
    var cleared by remember { mutableStateOf(false) }
    // §59.14: two-way delete — two-step confirm, then gone for both.
    var wipeStep by remember { mutableStateOf(0) }
    var wipeDone by remember { mutableStateOf(false) }
    var wipeFailed by remember { mutableStateOf(false) }

    // §74.2 P5: a failed peer load used to leave the header card
    // silently empty (blank name, no avatar, no explanation).
    var peerLoadFailed by remember { mutableStateOf(false) }
    var peerLoadTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(peerId, peerLoadTick) {
        if (!isSelf) {
            val outcome = app.friends.profileById(peerId)
            if (outcome is RepoOutcome.Ok) {
                peer = outcome.value
                peerLoadFailed = false
            } else {
                peerLoadFailed = true
            }
        }
    }
    val shownPeer = peer?.let { app.displayProfile(it) }

    DetailScaffold(title = stringResource(R.string.chat_info_title), onBack = onBack) { padding ->
        ScrollPage(padding) {
            Card {
                ListItem(
                    colors = CardRowColors(),
                    headlineContent = {
                        Text(
                            if (isSelf) {
                                stringResource(R.string.chat_self_title)
                            } else {
                                shownPeer?.shownName ?: ""
                            }
                        )
                    },
                    supportingContent = {
                        shownPeer?.let {
                            Text(
                                stringResource(
                                    R.string.me_tchatid_line, it.shownTChatId
                                )
                            )
                        }
                    },
                    leadingContent = {
                        shownPeer?.let {
                            AvatarBlock(
                                displayName = it.shownName,
                                username = it.username,
                                size = 52,
                                avatarPath = it.avatarPath,
                                localAvatarFile = if (isSelf && it.avatarPath == null) {
                                    app.localAvatarFile()
                                } else {
                                    null
                                }
                            )
                        }
                    },
                    trailingContent = {
                        if (!isSelf) {
                            Icon(Icons.Filled.ChevronRight, contentDescription = null)
                        }
                    },
                    modifier = if (isSelf) {
                        Modifier
                    } else {
                        Modifier.clickableRow {
                            app.haptics.perform(HapticLevel.L1)
                            onOpenPeerProfile()
                        }
                    }
                )
            }
            if (!isSelf && peer == null && peerLoadFailed) {
                // §74.2 P5: the failure gets a row and a retry,
                // not a silently blank header.
                Card {
                    ListItem(
                        colors = CardRowColors(),
                        headlineContent = {
                            Text(stringResource(R.string.friends_load_failed))
                        },
                        trailingContent = {
                            androidx.compose.material3.TextButton(
                                onClick = {
                                    app.haptics.perform(HapticLevel.L1)
                                    peerLoadTick++
                                }
                            ) {
                                Text(stringResource(R.string.common_retry))
                            }
                        }
                    )
                }
            }
            Card {
                ListItem(
                    colors = CardRowColors(),
                    headlineContent = {
                        Text(stringResource(R.string.history_title))
                    },
                    leadingContent = {
                        Icon(Icons.Filled.Search, contentDescription = null)
                    },
                    trailingContent = {
                        Icon(Icons.Filled.ChevronRight, contentDescription = null)
                    },
                    modifier = Modifier.clickableRow {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenHistory()
                    }
                )
            }
            Card {
                Column {
                    ListItem(
                        colors = CardRowColors(),
                        headlineContent = {
                            Text(stringResource(R.string.main_pin))
                        },
                        leadingContent = {
                            Icon(Icons.Filled.PushPin, contentDescription = null)
                        },
                        trailingContent = {
                            Switch(
                                checked = pinned,
                                onCheckedChange = { on ->
                                    app.haptics.perform(HapticLevel.L2)
                                    scope.launch {
                                        app.chatStore.updateConvState(peerId) {
                                            it.copy(pinned = on)
                                        }
                                    }
                                }
                            )
                        }
                    )
                    GroupDivider(56.dp)
                    ListItem(
                        colors = CardRowColors(),
                        headlineContent = {
                            Text(stringResource(R.string.chat_info_dnd))
                        },
                        leadingContent = {
                            Icon(Icons.Filled.NotificationsOff, contentDescription = null)
                        },
                        trailingContent = {
                            Switch(
                                checked = muted,
                                onCheckedChange = { on ->
                                    app.haptics.perform(HapticLevel.L2)
                                    scope.launch {
                                        app.chatStore.updateConvState(peerId) {
                                            it.copy(muted = on)
                                        }
                                    }
                                }
                            )
                        }
                    )
                    GroupDivider(56.dp)
                    ListItem(
                        colors = CardRowColors(),
                        headlineContent = {
                            Text(stringResource(R.string.chat_info_strong))
                        },
                        supportingContent = {
                            Text(stringResource(R.string.chat_info_strong_sub))
                        },
                        leadingContent = {
                            Icon(Icons.Filled.NotificationsActive, contentDescription = null)
                        },
                        trailingContent = {
                            Switch(
                                checked = strongReminder,
                                onCheckedChange = { on ->
                                    app.haptics.perform(HapticLevel.L2)
                                    scope.launch {
                                        app.chatStore.updateConvState(peerId) {
                                            it.copy(strongReminder = on)
                                        }
                                    }
                                }
                            )
                        }
                    )
                    GroupDivider(56.dp)
                    ListItem(
                        colors = CardRowColors(),
                        headlineContent = {
                            Text(stringResource(R.string.chat_info_background))
                        },
                        leadingContent = {
                            Icon(Icons.Filled.Image, contentDescription = null)
                        },
                        trailingContent = {
                            Icon(Icons.Filled.ChevronRight, contentDescription = null)
                        },
                        modifier = Modifier.clickableRow {
                            app.haptics.perform(HapticLevel.L1)
                            onOpenChatBackground()
                        }
                    )
                    GroupDivider(56.dp)
                    ListItem(
                        colors = CardRowColors(),
                        headlineContent = {
                            Text(stringResource(R.string.chat_info_files))
                        },
                        leadingContent = {
                            Icon(Icons.Filled.Folder, contentDescription = null)
                        },
                        trailingContent = {
                            Icon(Icons.Filled.ChevronRight, contentDescription = null)
                        },
                        modifier = Modifier.clickableRow {
                            app.haptics.perform(HapticLevel.L1)
                            onOpenChatFiles()
                        }
                    )
                }
            }
            if (!isSelf) {
                // §59.14: two-way delete sits apart from the local
                // clear below — this one reaches the other side.
                Card {
                    ListItem(
                        colors = CardRowColors(),
                        headlineContent = {
                            Text(
                                if (wipeDone) {
                                    stringResource(R.string.wipe_done)
                                } else {
                                    stringResource(R.string.conv_wipe_title)
                                },
                                color = MaterialTheme.colorScheme.error
                            )
                        },
                        supportingContent = {
                            Text(stringResource(R.string.conv_wipe_entry_sub))
                        },
                        leadingContent = {
                            Icon(
                                Icons.Filled.DeleteForever,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error
                            )
                        },
                        modifier = Modifier.clickableRow {
                            if (!wipeDone) {
                                app.haptics.perform(HapticLevel.L1)
                                wipeStep = 1
                            }
                        }
                    )
                }
            }
            Card {
                ListItem(
                    colors = CardRowColors(),
                    headlineContent = {
                        Text(
                            if (cleared) {
                                stringResource(R.string.chat_info_cleared)
                            } else {
                                stringResource(R.string.chat_info_clear)
                            },
                            color = MaterialTheme.colorScheme.error
                        )
                    },
                    leadingContent = {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error
                        )
                    },
                    modifier = Modifier.clickableRow {
                        if (!cleared) {
                            app.haptics.perform(HapticLevel.L1)
                            confirmClear = true
                        }
                    }
                )
            }
        }
    }

    if (wipeStep == 1) {
        AlertDialog(
            onDismissRequest = { wipeStep = 0 },
            title = { Text(stringResource(R.string.conv_wipe_title)) },
            text = { Text(stringResource(R.string.wipe_body_1)) },
            confirmButton = {
                TextButton(
                    onClick = { wipeStep = 2 },
                    colors = androidx.compose.material3.ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) { Text(stringResource(R.string.wipe_continue)) }
            },
            dismissButton = {
                TextButton(onClick = { wipeStep = 0 }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
    if (wipeStep == 2) {
        AlertDialog(
            onDismissRequest = { wipeStep = 0 },
            title = { Text(stringResource(R.string.conv_wipe_title)) },
            text = {
                Text(
                    if (wipeFailed) {
                        stringResource(R.string.wipe_failed)
                    } else {
                        stringResource(R.string.wipe_body_2)
                    }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        wipeStep = 0
                        scope.launch {
                            if (app.chat.wipeConversation(peerId)) {
                                wipeDone = true
                                app.haptics.perform(HapticLevel.L2)
                                onBack()
                            } else {
                                wipeFailed = true
                                wipeStep = 2
                                app.haptics.perform(HapticLevel.L4)
                            }
                        }
                    },
                    colors = androidx.compose.material3.ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) { Text(stringResource(R.string.wipe_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { wipeStep = 0 }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.chat_info_clear)) },
            text = { Text(stringResource(R.string.chat_info_clear_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClear = false
                        scope.launch {
                            app.chatStore.clearConversation(peerId, myProfile.id)
                            cleared = true
                            app.haptics.perform(HapticLevel.L2)
                        }
                    },
                    colors = androidx.compose.material3.ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) { Text(stringResource(R.string.common_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
}
