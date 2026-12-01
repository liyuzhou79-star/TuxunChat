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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.ChatLogic
import com.tuxunchat.android.data.MomentsLogic
import com.tuxunchat.android.data.MomentsOutcome
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.ui.common.clickableRow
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
 * Tapping an entry hands the moment id back to the feed via
 * [com.tuxunchat.android.data.MomentJumpBus].
 */
@Composable
fun MomentsInteractionsScreen(
    app: TuxunChatApp,
    profile: Profile,
    onOpenMoment: (String) -> Unit,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var ui by remember { mutableStateOf<InteractionsUi>(InteractionsUi.Loading) }
    var items by remember { mutableStateOf<List<MomentsLogic.Interaction>>(emptyList()) }
    var profiles by remember { mutableStateOf<Map<String, Profile>>(emptyMap()) }
    val zone = remember { ZoneId.systemDefault() }

    suspend fun load() {
        when (val outcome = app.moments.loadInteractions()) {
            is MomentsOutcome.Ok -> {
                items = outcome.value.items
                profiles = outcome.value.profiles
                ui = InteractionsUi.Ready
                // Seeing the inbox is what "read" means for the badge.
                app.settings.markInteractionsSeen(System.currentTimeMillis())
            }
            is MomentsOutcome.Failed -> ui = InteractionsUi.Failed(outcome.message)
            MomentsOutcome.NotConfigured -> ui = InteractionsUi.NotConfigured
            MomentsOutcome.NeedsUpgrade -> ui = InteractionsUi.NeedsUpgrade
        }
    }

    LaunchedEffect(Unit) { load() }

    DetailScaffold(title = "互动提醒", onBack = onBack) { padding ->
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
                    title = "服务器还没配置好",
                    subtitle = "填好服务器钥匙之后，互动提醒就能用了"
                )
                InteractionsUi.NeedsUpgrade -> EmptyState(
                    icon = Icons.Filled.CloudOff,
                    title = "互动提醒还差一步",
                    subtitle = "服务器那边还没升级好，弄好之后这里就能看谁赞了、评了你的动态",
                    buttonText = "重试",
                    onButton = {
                        ui = InteractionsUi.Loading
                        scope.launch { load() }
                    }
                )
                is InteractionsUi.Failed -> EmptyState(
                    icon = Icons.Filled.WifiOff,
                    title = state.message,
                    subtitle = "检查一下网络，或者等会儿再试",
                    buttonText = "重试",
                    onButton = {
                        ui = InteractionsUi.Loading
                        scope.launch { load() }
                    }
                )
                InteractionsUi.Ready -> if (items.isEmpty()) {
                    EmptyState(
                        icon = Icons.Filled.Notifications,
                        title = "还没有互动",
                        subtitle = "朋友赞了或者评论了你的动态，会出现在这里"
                    )
                } else {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(items, key = {
                            "${it.kind}-${it.momentId}-${it.actorId}-${it.createdMs}"
                        }) { item ->
                            val actor = profiles[item.actorId]
                            // Remark wins over the nickname (§13.2).
                            val actorName = actor?.let { app.displayName(it) } ?: "好友"
                            ListItem(
                                headlineContent = {
                                    // Comment bodies wrap in full —
                                    // body text is never truncated (§14.1).
                                    Text(
                                        when (item.kind) {
                                            MomentsLogic.Interaction.Kind.LIKE ->
                                                "$actorName 赞了你的动态"
                                            MomentsLogic.Interaction.Kind.COMMENT ->
                                                "$actorName 评论：${item.commentBody ?: ""}"
                                        }
                                    )
                                },
                                supportingContent = {
                                    Column {
                                        if (item.momentBody.isNotBlank()) {
                                            Text(
                                                "我的动态：${item.momentBody}",
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        } else {
                                            Text("我的动态：[图片]")
                                        }
                                        Text(
                                            ChatLogic.listTimeLabel(
                                                item.createdMs,
                                                zone,
                                                System.currentTimeMillis()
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
                                        onOpenMoment(item.momentId)
                                    }
                            )
                        }
                    }
                }
            }
        }
    }
}
