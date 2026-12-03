package com.tuxunchat.android.ui.discover

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.ChatLogic
import com.tuxunchat.android.data.MomentsLogic
import com.tuxunchat.android.data.MomentsOutcome
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.ui.common.GroupDivider
import com.tuxunchat.android.util.HapticLevel
import java.time.ZoneId
import kotlinx.coroutines.launch

private sealed interface InteractionsUi {
    data object Loading : InteractionsUi
    data object NotConfigured : InteractionsUi
    data object NeedsUpgrade : InteractionsUi
    data class Failed(val message: String) : InteractionsUi
    data object Ready : InteractionsUi
}

/**
 * The moments interaction inbox (design card §12.5): who liked or
 * commented on my moments, newest first. Opening this page advances
 * the local watermark, which clears the badge on the feed page.
 * Tapping an entry hands the moment id and its author back to the
 * feed via [com.tuxunchat.android.data.MomentJumpBus] (§104.1: the
 * author is me for likes/comments on my moments, the reminder for
 * reminders — so a jump that misses the loaded feed can still land
 * on the author's moments page).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MomentsInteractionsScreen(
    app: TuxunChatApp,
    profile: Profile,
    onOpenMoment: (momentId: String, authorId: String) -> Unit,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var ui by remember { mutableStateOf<InteractionsUi>(InteractionsUi.Loading) }
    var items by remember { mutableStateOf<List<MomentsLogic.Interaction>>(emptyList()) }
    var profiles by remember { mutableStateOf<Map<String, Profile>>(emptyMap()) }
    var refreshing by remember { mutableStateOf(false) }
    val zone = remember { ZoneId.systemDefault() }
    val timeLabels = com.tuxunchat.android.ui.common.rememberTimeLabels()
    val friendFallback = stringResource(R.string.notif_friend_fallback)

    suspend fun load() {
        when (val outcome = app.moments.loadInteractions()) {
            is MomentsOutcome.Ok -> {
                items = outcome.value.items
                profiles = outcome.value.profiles
                ui = InteractionsUi.Ready
                // Seeing the inbox is what "read" means for the badge.
                // Audit U12: same best-effort guard as the feed's
                // watermark — a store hiccup must not fail the page.
                runCatching {
                    app.settings.markInteractionsSeen(System.currentTimeMillis())
                }
                // §66 F3: seen here means the system notifications
                // for these interactions are stale — retire them
                // with the watermark, per actor and kind.
                for (item in outcome.value.items) {
                    val kind = when (item.kind) {
                        MomentsLogic.Interaction.Kind.LIKE ->
                            com.tuxunchat.android.util.InteractionNotifier
                                .Kind.MOMENT_LIKE
                        MomentsLogic.Interaction.Kind.COMMENT ->
                            com.tuxunchat.android.util.InteractionNotifier
                                .Kind.MOMENT_COMMENT
                        // A remind never posted a system
                        // notification (no such kind in §59.5) —
                        // nothing to retire for it.
                        MomentsLogic.Interaction.Kind.REMIND -> null
                    } ?: continue
                    app.interactionNotifier.cancel(kind, item.actorId)
                }
            }
            is MomentsOutcome.Failed -> ui = InteractionsUi.Failed(outcome.message)
            MomentsOutcome.NotConfigured -> ui = InteractionsUi.NotConfigured
            MomentsOutcome.NeedsUpgrade -> ui = InteractionsUi.NeedsUpgrade
        }
    }

    LaunchedEffect(Unit) { load() }

    // §104.2: a new like/comment/reminder on my moment reloads the
    // list while the inbox sits open. Only the Ready state reloads
    // — a tick must not paper over a Loading/Failed/NeedsUpgrade
    // state. Re-running load() re-marks the watermark and retires
    // stale system notifications, exactly what opening the page
    // already does.
    LaunchedEffect(Unit) {
        app.moments.incomingInteractions.collect {
            if (ui == InteractionsUi.Ready) load()
        }
    }

    DetailScaffold(title = stringResource(R.string.interactions_title), onBack = onBack) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when (val state = ui) {
                InteractionsUi.Loading -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) { CircularProgressIndicator() }
                InteractionsUi.NotConfigured -> EmptyState(
                    icon = Icons.Filled.WifiOff,
                    title = stringResource(R.string.picker_not_configured_title),
                    subtitle = stringResource(R.string.interactions_not_configured_sub)
                )
                InteractionsUi.NeedsUpgrade -> EmptyState(
                    icon = Icons.Filled.CloudOff,
                    title = stringResource(R.string.interactions_upgrade_title),
                    subtitle = stringResource(R.string.interactions_upgrade_sub),
                    buttonText = stringResource(R.string.common_retry),
                    onButton = {
                        ui = InteractionsUi.Loading
                        scope.launch { load() }
                    }
                )
                is InteractionsUi.Failed -> EmptyState(
                    icon = Icons.Filled.WifiOff,
                    title = state.message,
                    subtitle = stringResource(R.string.contacts_check_network),
                    buttonText = stringResource(R.string.common_retry),
                    onButton = {
                        ui = InteractionsUi.Loading
                        scope.launch { load() }
                    }
                )
                InteractionsUi.Ready -> PullToRefreshBox(
                    isRefreshing = refreshing,
                    onRefresh = {
                        scope.launch {
                            refreshing = true
                            load()
                            refreshing = false
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                ) {
                    if (items.isEmpty()) {
                    EmptyState(
                        icon = Icons.Filled.Notifications,
                        title = stringResource(R.string.interactions_empty_title),
                        subtitle = stringResource(R.string.interactions_empty_sub)
                    )
                } else {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        itemsIndexed(items, key = { _, it ->
                            "${it.kind}-${it.momentId}-${it.actorId}-${it.createdMs}"
                        }) { index, item ->
                            val actor = profiles[item.actorId]
                            // Remark wins over the nickname (§13.2).
                            val actorName = actor?.let { app.displayName(it) } ?: friendFallback
                            Column {
                                                            ListItem(
                                headlineContent = {
                                    // Comment bodies wrap in full —
                                    // body text is never truncated (§14.1).
                                    Text(
                                        when (item.kind) {
                                            MomentsLogic.Interaction.Kind.LIKE ->
                                                stringResource(
                                                    R.string.interactions_liked, actorName
                                                )
                                            MomentsLogic.Interaction.Kind.COMMENT ->
                                                stringResource(
                                                    R.string.interactions_commented,
                                                    actorName, item.commentBody ?: ""
                                                )
                                            MomentsLogic.Interaction.Kind.REMIND ->
                                                stringResource(
                                                    R.string.interactions_reminded, actorName
                                                )
                                        }
                                    )
                                },
                                supportingContent = {
                                    Column {
                                        // Reminder entries quote the OTHER
                                        // person's post, not mine (§23.1).
                                        val isRemind =
                                            item.kind == MomentsLogic.Interaction.Kind.REMIND
                                        if (item.momentSpoiler) {
                                            // §70 F2: a spoiler post's body
                                            // stays covered in the inbox too —
                                            // the snippet never prints it.
                                            Text(
                                                stringResource(
                                                    R.string.moments_spoiler_preview
                                                )
                                            )
                                        } else if (item.momentBody.isNotBlank()) {
                                            Text(
                                                stringResource(
                                                    if (isRemind) {
                                                        R.string.interactions_their_post
                                                    } else {
                                                        R.string.interactions_my_post
                                                    },
                                                    item.momentBody
                                                ),
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        } else {
                                            Text(
                                                stringResource(
                                                    if (isRemind) {
                                                        R.string.interactions_their_post_image
                                                    } else {
                                                        R.string.interactions_my_post_image
                                                    }
                                                )
                                            )
                                        }
                                        Text(
                                            ChatLogic.listTimeLabel(
                                                item.createdMs,
                                                zone,
                                                System.currentTimeMillis(),
                                                timeLabels
                                            )
                                        )
                                    }
                                },
                                leadingContent = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        if (actor != null) {
                                            AvatarBlock(
                                                displayName = actorName,
                                                username = actor.username,
                                                size = 44,
                                                avatarPath = actor.avatarPath
                                            )
                                        }
                                        Icon(
                                            imageVector = when (item.kind) {
                                                MomentsLogic.Interaction.Kind.LIKE ->
                                                    Icons.Filled.Favorite
                                                MomentsLogic.Interaction.Kind.COMMENT ->
                                                    Icons.Filled.ChatBubbleOutline
                                                MomentsLogic.Interaction.Kind.REMIND ->
                                                    Icons.Filled.Campaign
                                            },
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickableRow {
                                        app.haptics.perform(HapticLevel.L1)
                                        // §104.1: the jump carries the
                                        // moment's author — me for
                                        // likes/comments on my moments,
                                        // the reminder for reminders.
                                        val authorId =
                                            if (item.kind == MomentsLogic.Interaction.Kind.REMIND) {
                                                item.actorId
                                            } else {
                                                profile.id
                                            }
                                        onOpenMoment(item.momentId, authorId)
                                    }
                            )
                                if (index < items.lastIndex) {
                                    GroupDivider(72.dp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
}
