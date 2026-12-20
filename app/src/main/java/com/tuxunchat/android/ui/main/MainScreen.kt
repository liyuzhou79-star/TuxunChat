package com.tuxunchat.android.ui.main

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Label
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.GroupLogic
import com.tuxunchat.android.data.GroupRow
import com.tuxunchat.android.data.displayName
import com.tuxunchat.android.data.MomentsLogic
import com.tuxunchat.android.data.MomentsOutcome
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.Relations
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.CardRowColors
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.ui.common.EmptyStateContent
import com.tuxunchat.android.ui.common.GroupAvatar
import com.tuxunchat.android.ui.common.GroupDivider
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.util.ContactGroup
import com.tuxunchat.android.util.ContactGroups
import com.tuxunchat.android.util.HapticLevel
import kotlinx.coroutines.launch
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.text.style.TextOverflow
import com.tuxunchat.android.data.ChatLogic
import com.tuxunchat.android.data.PinnedFoldLogic
import com.tuxunchat.android.data.PreviewKeys
import com.tuxunchat.android.data.TempConvRow
import com.tuxunchat.android.data.TempRoomListLogic
import com.tuxunchat.android.data.TransferPendingLogic
import com.tuxunchat.android.data.previewNeedsDecrypt
import com.tuxunchat.android.util.DragBadgeLogic
import com.tuxunchat.android.util.MutedDotLogic
import java.time.ZoneId
import java.util.Base64
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

private data class TabDef(val labelRes: Int, val icon: ImageVector)

private val TABS = listOf(
    TabDef(com.tuxunchat.android.R.string.main_tab_chats, Icons.Filled.ChatBubble),
    TabDef(com.tuxunchat.android.R.string.main_tab_contacts, Icons.Filled.Contacts),
    TabDef(com.tuxunchat.android.R.string.main_tab_discover, Icons.Filled.Explore),
    TabDef(com.tuxunchat.android.R.string.main_tab_me, Icons.Filled.Person)
)

@Composable
fun MainScreen(
    app: TuxunChatApp,
    profile: Profile,
    onOpenSearch: () -> Unit,
    onOpenAddFriend: () -> Unit,
    onOpenScan: () -> Unit,
    onOpenNewFriends: () -> Unit,
    onOpenMyQr: () -> Unit,
    onOpenMoments: () -> Unit,
    onOpenProfile: () -> Unit,
    onOpenFavorites: () -> Unit,
    onOpenSettings: () -> Unit,
    // §143 F3: where the media-over-limit dialog's "去清理"
    // button lands — data management, not the settings list.
    onOpenDataSettings: () -> Unit = {},
    onOpenStatusFeed: () -> Unit = {},
    onOpenFriendProfile: (String) -> Unit,
    onOpenChat: (String) -> Unit,
    onOpenCreateGroup: () -> Unit,
    onOpenGroups: () -> Unit,
    onOpenGroupChat: (String) -> Unit,
    onOpenTags: () -> Unit,
    onOpenBroadcast: () -> Unit,
    onOpenTempRoom: (String) -> Unit = {},
    onOpenVideos: () -> Unit = {},
    // §85.1: the TCPay wallet entry — the reference's "服务" group,
    // holding only what we actually have.
    onOpenWallet: () -> Unit = {},
    // §87.4: the fullscreen music player for an owner id.
    onOpenMusicPlayer: (String) -> Unit = {},
    // §85.4: a scanned TCPay receive code lands on the
    // transfer-to-them page.
    onOpenTransferTo: (String) -> Unit = {},
    // §121.8/§121.18: a fixed-amount receive code locks the amount
    // on the transfer page; an appreciation code lands on the pay
    // page for that person.
    onOpenTransferToFixed: (String, Long) -> Unit = { _, _ -> },
    onOpenAppreciatePay: (String) -> Unit = {},
    // §92.5: a group-invite deep link lands on the application
    // page for that group's link.
    onOpenGroupJoin: (String) -> Unit = {},
    // §167.5: an order-code deep link lands on the order-confirm
    // page for that code.
    onOpenOrderPay: (String) -> Unit = {},
    // §170.1: the TXBot entry on the Discover tab, and a scanned
    // or deep-linked pairing payload landing on its confirm page.
    onOpenTxBot: () -> Unit = {},
    onOpenTxBotPair: () -> Unit = {}
) {
    // §67 F6: the tab must survive this destination being
    // disposed while a detail page is open — a plain remember
    // reset every return to the CHATS tab, whichever tab the
    // user actually came from. rememberSaveable restores it on
    // both the normal and the predictive back path.
    var tab by androidx.compose.runtime.saveable.rememberSaveable {
        mutableIntStateOf(0)
    }
    var pendingCount by remember { mutableIntStateOf(0) }
    var momentsUnseen by remember { mutableStateOf(false) }
    val oneToOneUnread by app.chat.totalUnread.collectAsState()
    val groupUnread by app.groups.totalGroupUnread.collectAsState()
    val totalUnread = oneToOneUnread + groupUnread

    // Chat sync (initial pull + realtime) starts with the main UI.
    // The site config (§30.6) refreshes alongside: announcement
    // bar and feature flags read it from the shared state.
    LaunchedEffect(Unit) {
        app.siteConfig.refresh()
        app.chat.startSync()
        app.groups.startSync()
    }

    // v2.3.0 services (§59.5/13/17/19): interaction notifications,
    // temp-room list, the status-image sweep and one media-policy
    // pass all start with the main UI and stay fail-soft.
    val quota by app.mediaPolicy.quota.collectAsState()
    var quotaNoticeDismissed by remember { mutableStateOf(false) }
    var statusWarnRows by remember {
        mutableStateOf<List<com.tuxunchat.android.data.StatusRow>>(emptyList())
    }
    var statusWarnHandled by remember { mutableStateOf(false) }
    val mainScope = rememberCoroutineScope()
    val mainContext = androidx.compose.ui.platform.LocalContext.current
    val friendCodeFailedText = stringResource(R.string.scan_friend_not_found)
    LaunchedEffect(Unit) {
        app.interactionWatcher.start(profile.id)
        app.tempConvs.refresh()
        // §60 F4: temp-room rows past their local lifetime go —
        // the local half of the §59.17 expiry.
        runCatching {
            app.chatStore.sweepExpiredTempMessages(System.currentTimeMillis())
        }
        runCatching { app.statuses.sweepExpiredStatusImages() }
        // §60 F9: seed the persisted auto-clean stamp before the
        // pass — the quota grace month spans restarts.
        runCatching {
            app.mediaPolicy.seedAutoCleanedStamp(
                app.settings.mediaAutocleanStamp.first()
            )
        }
        // §68 F2: seed the crossing-stamp mirror the same way.
        runCatching {
            app.mediaPolicy.seedOverSinceStamp(
                app.settings.mediaOversinceStamp.first()
            )
        }
        val cfg = app.siteConfig.state.value
        app.mediaPolicy.runPolicyPass(
            profile.id,
            profile,
            cfg.mediaWarnBytes
                ?: com.tuxunchat.android.data.MediaQuotaLogic.Defaults.WARN_BYTES,
            cfg.mediaLimitBytes
                ?: com.tuxunchat.android.data.MediaQuotaLogic.Defaults.LIMIT_BYTES
        )
        // §59.13: my status images inside their last-3-days window
        // get one full-screen reminder per image (unless muted).
        if (!app.settings.statusImageWarnMuted.first()) {
            val warned = app.settings.statusImageWarnedIds.first()
            statusWarnRows = app.statuses.myStatusesNearingImageDeletion()
                .filter { it.id !in warned }
        }
    }

    // Interaction-notification landings (§59.5): the notifier
    // posts to these buses from MainActivity's intent handling;
    // here they turn into tab switches and page opens.
    val openMoments by com.tuxunchat.android.util.OpenMomentsBus.pending.collectAsState()
    LaunchedEffect(openMoments) {
        if (openMoments) {
            com.tuxunchat.android.util.OpenMomentsBus.pending.value = false
            momentsUnseen = false
            onOpenMoments()
        }
    }
    val openRequests by com.tuxunchat.android.util.OpenRequestsBus.pending.collectAsState()
    LaunchedEffect(openRequests) {
        if (openRequests) {
            com.tuxunchat.android.util.OpenRequestsBus.pending.value = false
            onOpenNewFriends()
        }
    }
    val openStatus by com.tuxunchat.android.util.OpenStatusBus.pending.collectAsState()
    LaunchedEffect(openStatus) {
        if (openStatus) {
            com.tuxunchat.android.util.OpenStatusBus.pending.value = false
            tab = 3
        }
    }
    // System-share intake (§59.24): links shared into the app
    // land on the video page. The bus itself is consumed by the
    // page (it files the links and reports back); here we only
    // navigate — once per batch, so backing out of the gate page
    // does not get dragged straight back in by the same batch.
    val sharedVideos by com.tuxunchat.android.util.SharedVideoBus.pending.collectAsState()
    var sharedVideosHandledKey by
        androidx.compose.runtime.saveable.rememberSaveable {
            mutableStateOf<String?>(null)
        }
    LaunchedEffect(sharedVideos) {
        val batchKey = sharedVideos.joinToString(",") { it.videoId }
        if (sharedVideos.isNotEmpty() && batchKey != sharedVideosHandledKey) {
            sharedVideosHandledKey = batchKey
            onOpenVideos()
        }
    }
    // Friend-code deep link (§59.11 addendum): a tuxunchat://user
    // link (e.g. scanned by TuxunQR) resolves the identifier —
    // username door first, then the TChatID resolver, exactly
    // like the in-app scanner — and lands on the profile.
    val friendCodeId by com.tuxunchat.android.util.OpenFriendCodeBus.pending.collectAsState()
    LaunchedEffect(friendCodeId) {
        val identifier = friendCodeId ?: return@LaunchedEffect
        com.tuxunchat.android.util.OpenFriendCodeBus.pending.value = null
        mainScope.launch {
            var target = app.friends.profileByUsername(identifier)
            if (target == null) {
                val resolved = app.auth.resolveLoginId(
                    com.tuxunchat.android.util.LoginIdRules.normalize(identifier)
                )
                if (resolved is com.tuxunchat.android.data.LoginResolution.Found) {
                    target = app.friends.profileByUsername(resolved.username)
                }
            }
            if (target != null) {
                onOpenFriendProfile(target.id)
            } else {
                android.widget.Toast.makeText(
                    mainContext, friendCodeFailedText,
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    // TCPay receive-code deep link (§85.4): a tuxunchat://tcpay
    // link (e.g. scanned by TuxunQR) resolves the identifier the
    // same way — username door first, then the TChatID resolver —
    // and lands on the transfer-to-them page. A non-friend lands on
    // their profile instead (add first, no silent failure); my own
    // code says so out loud.
    // §121.8: the shared resolution — the plain and the
    // fixed-amount links both land here; the fixed one carries its
    // amount onto the transfer page. Declared before the local
    // function: a local val used inside it must be declared first.
    val tcpaySelfCodeText = stringResource(R.string.tcpay_self_code)
    suspend fun resolveTcpayCode(identifier: String, fixedAmount: Long?) {
        var target = app.friends.profileByUsername(identifier)
        if (target == null) {
            val resolved = app.auth.resolveLoginId(
                com.tuxunchat.android.util.LoginIdRules.normalize(identifier)
            )
            if (resolved is com.tuxunchat.android.data.LoginResolution.Found) {
                target = app.friends.profileByUsername(resolved.username)
            }
        }
        when {
            target == null -> {
                android.widget.Toast.makeText(
                    mainContext, friendCodeFailedText,
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
            target.id == profile.id -> {
                android.widget.Toast.makeText(
                    mainContext, tcpaySelfCodeText,
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
            else -> {
                val friendships = app.friends.loadFriendships()
                val isFriend =
                    friendships is com.tuxunchat.android.data.RepoOutcome.Ok &&
                        friendships.value.any {
                            it.status == com.tuxunchat.android.data.Friendship.STATUS_ACCEPTED &&
                                it.otherId(profile.id) == target.id
                        }
                if (isFriend) {
                    if (fixedAmount != null) {
                        onOpenTransferToFixed(target.id, fixedAmount)
                    } else {
                        onOpenTransferTo(target.id)
                    }
                } else {
                    onOpenFriendProfile(target.id)
                }
            }
        }
    }
    val tcpayCodeId by com.tuxunchat.android.util.OpenTcpayCodeBus.pending.collectAsState()
    LaunchedEffect(tcpayCodeId) {
        val identifier = tcpayCodeId ?: return@LaunchedEffect
        com.tuxunchat.android.util.OpenTcpayCodeBus.pending.value = null
        mainScope.launch { resolveTcpayCode(identifier, null) }
    }

    // §121.8: a fixed-amount receive-code deep link — same
    // resolution, the amount rides along to the transfer page.
    val tcpayFixedCode by com.tuxunchat.android.util.OpenTcpayFixedCodeBus.pending.collectAsState()
    LaunchedEffect(tcpayFixedCode) {
        val fixed = tcpayFixedCode ?: return@LaunchedEffect
        com.tuxunchat.android.util.OpenTcpayFixedCodeBus.pending.value = null
        mainScope.launch { resolveTcpayCode(fixed.first, fixed.second) }
    }

    // §121.18: an appreciation-code deep link — the pay page
    // resolves the id itself, so this only navigates.
    val appreciateCodeId by com.tuxunchat.android.util.OpenAppreciateCodeBus.pending.collectAsState()
    LaunchedEffect(appreciateCodeId) {
        val userId = appreciateCodeId ?: return@LaunchedEffect
        com.tuxunchat.android.util.OpenAppreciateCodeBus.pending.value = null
        onOpenAppreciatePay(userId)
    }

    // §92.5: a group-invite deep link — the token waits in the
    // bus until the main UI can land on the application page.
    // Consumed once (cleared here), like the tcpay branch above.
    val groupInviteToken by com.tuxunchat.android.util.OpenGroupInviteBus.pending.collectAsState()
    LaunchedEffect(groupInviteToken) {
        val token = groupInviteToken ?: return@LaunchedEffect
        com.tuxunchat.android.util.OpenGroupInviteBus.pending.value = null
        onOpenGroupJoin(token)
    }

    // §167.5: an order-code deep link — the code waits in the bus
    // until the main UI can land on the order-confirm page.
    // Consumed once (cleared here), like the group branch above.
    val orderPayCode by com.tuxunchat.android.util.OpenOrderPayBus.pending.collectAsState()
    LaunchedEffect(orderPayCode) {
        val code = orderPayCode ?: return@LaunchedEffect
        com.tuxunchat.android.util.OpenOrderPayBus.pending.value = null
        onOpenOrderPay(code)
    }

    // §170.3: a TXBot pairing deep link — the one-time code
    // stays in the in-memory bus for the confirm page to read;
    // here we only navigate, once per session id, so backing
    // out of the confirm page does not drag the user straight
    // back in (the shared-videos handled-key shape).
    val txBotPair by com.tuxunchat.android.util.OpenTxBotPairBus.pending.collectAsState()
    var txBotPairHandledSid by
        androidx.compose.runtime.saveable.rememberSaveable {
            mutableStateOf<String?>(null)
        }
    LaunchedEffect(txBotPair) {
        val pair = txBotPair ?: return@LaunchedEffect
        if (pair.sid != txBotPairHandledSid) {
            txBotPairHandledSid = pair.sid
            onOpenTxBotPair()
        }
    }

    // Notification permission (Android 13+): asked exactly once —
    // a refusal is respected and never re-prompted.
    val notifPermissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { }
    LaunchedEffect(Unit) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
            !app.notifier.permissionGranted() &&
            !app.settings.notifPermissionAsked.first()
        ) {
            app.settings.setNotifPermissionAsked()
            com.tuxunchat.android.util.SafeLaunch.launch(
                notifPermissionLauncher, android.Manifest.permission.POST_NOTIFICATIONS
            )
        }
    }

    // Moments unread dot: someone else's newest moment is newer than
    // the last time the user opened the feed. §128.2: the newest
    // moment I may actually see — the raw newest row used to light
    // the dot for authors the feed hides (blocked / hidden /
    // out of range).
    LaunchedEffect(Unit) {
        val outcome = app.moments.latestVisibleMoment()
        if (outcome is MomentsOutcome.Ok) {
            val latest = outcome.value
            if (latest != null && latest.authorId != profile.id) {
                val seen = runCatching { app.settings.momentsLastSeenMs.first() }.getOrDefault(0L)
                momentsUnseen = MomentsLogic.hasUnseen(latest.createdAt, seen)
            }
        }
    }

    // Realtime trigger (§11.6): a moments INSERT re-runs the same
    // watermark check, so the Discover dot lights up live. §128.2:
    // gated by the same two feed gates — a blocked / hidden /
    // out-of-range author's post no longer lights it.
    LaunchedEffect(Unit) {
        app.moments.startWatching()
        app.moments.incomingMoments.collect { moment ->
            if (moment.authorId != profile.id && app.moments.mayShowMoment(moment)) {
                val seen = runCatching { app.settings.momentsLastSeenMs.first() }.getOrDefault(0L)
                if (MomentsLogic.hasUnseen(moment.createdAt, seen)) {
                    momentsUnseen = true
                }
            }
        }
    }

    // Refresh the contacts badge whenever the user lands on a tab
    // (covers first entry and coming back from handling requests).
    LaunchedEffect(tab) {
        val outcome = app.friends.loadFriendships()
        if (outcome is RepoOutcome.Ok) {
            pendingCount = Relations.pendingIncomingCount(profile.id, outcome.value)
        }
    }

    // C11: a friend request that arrives while the app is open bumps
    // the badge right away instead of waiting for a tab switch.
    val friendshipChanges by app.chat.friendshipChanges.collectAsState()
    LaunchedEffect(friendshipChanges) {
        if (friendshipChanges == 0) return@LaunchedEffect
        val outcome = app.friends.loadFriendships()
        if (outcome is RepoOutcome.Ok) {
            pendingCount = Relations.pendingIncomingCount(profile.id, outcome.value)
        }
    }

    Scaffold(
        // §43: this shell has no topBar, so Scaffold would hand the
        // content a top padding equal to the status-bar inset — and
        // every tab's own TopAppBar pads for the status bar again,
        // counting it twice and leaving a blank band above each
        // tab's title (owner's real-device screenshot). The shell
        // stops handing the status-bar inset down; each tab's
        // TopAppBar keeps padding for it exactly once. Bottom and
        // sides are unchanged (the NavigationBar's measured height
        // already includes the navigation-bar inset).
        contentWindowInsets = WindowInsets.systemBars.exclude(WindowInsets.statusBars),
        bottomBar = {
            NavigationBar {
                TABS.forEachIndexed { index, def ->
                    NavigationBarItem(
                        selected = tab == index,
                        onClick = {
                            if (tab != index) {
                                tab = index
                                app.haptics.perform(HapticLevel.L1)
                            }
                        },
                        icon = {
                            val badgeCount = when (index) {
                                0 -> totalUnread
                                1 -> pendingCount
                                else -> 0
                            }
                            when {
                                badgeCount > 0 -> BadgedBox(
                                    badge = {
                                        Badge { Text(badgeCount.toString()) }
                                    }
                                ) {
                                    Icon(
                                        def.icon,
                                        contentDescription =
                                            androidx.compose.ui.res.stringResource(def.labelRes)
                                    )
                                }
                                index == 2 && momentsUnseen -> BadgedBox(
                                    badge = { Badge() }
                                ) {
                                    Icon(
                                        def.icon,
                                        contentDescription =
                                            androidx.compose.ui.res.stringResource(def.labelRes)
                                    )
                                }
                                else -> Icon(
                                    def.icon,
                                    contentDescription =
                                        androidx.compose.ui.res.stringResource(def.labelRes)
                                )
                            }
                        },
                        label = {
                            Text(androidx.compose.ui.res.stringResource(def.labelRes))
                        }
                    )
                }
            }
        }
    ) { padding ->
        Crossfade(
            targetState = tab,
            label = "mainTabs",
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) { current ->
            when (current) {
                0 -> ChatsTab(
                    app = app,
                    profile = profile,
                    onOpenSearch = onOpenSearch,
                    onOpenAddFriend = onOpenAddFriend,
                    onOpenScan = onOpenScan,
                    onGoContacts = { tab = 1 },
                    onOpenChat = onOpenChat,
                    onOpenCreateGroup = onOpenCreateGroup,
                    onOpenGroupChat = onOpenGroupChat,
                    onOpenTempRoom = onOpenTempRoom
                )
                1 -> ContactsTab(
                    app = app,
                    profile = profile,
                    pendingCount = pendingCount,
                    onOpenNewFriends = onOpenNewFriends,
                    onOpenMyQr = onOpenMyQr,
                    onOpenScan = onOpenScan,
                    onOpenFriendProfile = onOpenFriendProfile,
                    onOpenGroups = onOpenGroups,
                    onOpenTags = onOpenTags,
                    onOpenBroadcast = onOpenBroadcast
                )
                2 -> DiscoverTab(
                    app = app,
                    profile = profile,
                    momentsUnseen = momentsUnseen,
                    onOpenMoments = {
                        momentsUnseen = false
                        onOpenMoments()
                    },
                    onOpenScan = onOpenScan,
                    onOpenSearch = onOpenSearch,
                    onOpenVideos = onOpenVideos,
                    onOpenTxBot = onOpenTxBot
                )
                else -> MeTab(
                    app = app,
                    profile = profile,
                    onOpenProfile = onOpenProfile,
                    onOpenMyQr = onOpenMyQr,
                    onOpenFavorites = onOpenFavorites,
                    onOpenSettings = onOpenSettings,
                    onOpenStatusFeed = onOpenStatusFeed,
                    onOpenWallet = onOpenWallet,
                    onOpenMusicPlayer = onOpenMusicPlayer
                )
            }
        }
    }

    // §59.19: over the red line — a full-screen notice on entry
    // (dismissible for this session; it returns next launch while
    // the state lasts). BLOCKED says media sending is off until
    // the usage is cleaned back under the line.
    val quotaState = quota.state
    if (!quotaNoticeDismissed &&
        (quotaState == com.tuxunchat.android.data.MediaQuotaLogic.State.OVER_GRACE ||
            quotaState == com.tuxunchat.android.data.MediaQuotaLogic.State.AUTO_CLEAN_DUE ||
            quotaState == com.tuxunchat.android.data.MediaQuotaLogic.State.BLOCKED)
    ) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { quotaNoticeDismissed = true },
            title = { Text(stringResource(R.string.media_over_title)) },
            text = {
                Text(
                    if (quotaState ==
                        com.tuxunchat.android.data.MediaQuotaLogic.State.BLOCKED
                    ) {
                        stringResource(R.string.media_blocked_notice)
                    } else {
                        stringResource(
                            R.string.media_over_body,
                            com.tuxunchat.android.util.ByteSize.label(quota.usageBytes),
                            com.tuxunchat.android.util.ByteSize.label(quota.limitBytes)
                        )
                    }
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = { quotaNoticeDismissed = true }
                ) { Text(stringResource(R.string.common_later)) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        quotaNoticeDismissed = true
                        // §143 F3: the cleanup entry lives in data
                        // management, not the settings list.
                        onOpenDataSettings()
                    }
                ) { Text(stringResource(R.string.media_go_cleanup)) }
            }
        )
    }

    // §59.13: status images about to be deleted from the server
    // (last 3 days of the 3-month window) — one full-screen
    // reminder, with a "never remind me again" way out.
    if (!statusWarnHandled && statusWarnRows.isNotEmpty()) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { statusWarnHandled = true },
            title = { Text(stringResource(R.string.status_image_warn_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.status_image_warn_body, statusWarnRows.size
                    )
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        mainScope.launch {
                            statusWarnRows.forEach {
                                app.settings.markStatusImageWarned(it.id)
                            }
                        }
                        statusWarnHandled = true
                    }
                ) { Text(stringResource(R.string.common_got_it)) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        mainScope.launch {
                            app.settings.setStatusImageWarnMuted(true)
                        }
                        statusWarnHandled = true
                    }
                ) { Text(stringResource(R.string.status_image_warn_never)) }
            }
        )
    }
}

/** One row of the merged conversation list: a peer chat or a group chat. */
private sealed interface MergedConv {
    val key: String
    val pinned: Boolean
    val lastMs: Long
    // §103.3: the folded header's unread total reads this, never
    // the row's own badge logic.
    val unread: Int

    data class Peer(val summary: ChatLogic.ConversationSummary) : MergedConv {
        override val key: String get() = "peer-${summary.peerId}"
        override val pinned: Boolean get() = summary.pinned
        override val lastMs: Long get() = summary.lastMessage.createdMs
        override val unread: Int get() = summary.unread
    }

    data class Group(val summary: GroupLogic.GroupConversationSummary) : MergedConv {
        override val key: String get() = "group-${summary.groupId}"
        override val pinned: Boolean get() = summary.pinned
        override val lastMs: Long get() = summary.lastMessage.createdMs
        override val unread: Int get() = summary.unread
    }
}

/**
 * The pinned section's header row (§103.2): one line, "置顶聊天
 * （N）", the unread total of the folded rows, and the expand /
 * collapse chevron. Same height and pinned tint as the rows it
 * stands for; the toggle is the caller's job.
 */
@Composable
private fun PinnedFoldHeader(
    count: Int,
    unread: Int,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onToggle() }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Filled.PushPin,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                stringResource(R.string.main_pinned_fold_title, count),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 12.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (unread > 0) {
                Badge(
                    modifier = Modifier.padding(end = 8.dp)
                ) { Text(unread.toString()) }
            }
            Icon(
                if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = stringResource(
                    if (expanded) R.string.main_pinned_fold_collapse
                    else R.string.main_pinned_fold_expand
                ),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * The divider inside the pinned section (§118.1): the pinned
 * tint paints the full width behind the line, so the divider
 * never shows a strip of page background at the left edge — the
 * old GroupDivider(72.dp) left exactly that strip.
 */
@Composable
private fun PinnedDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f))
    ) {
        HorizontalDivider()
    }
}

/**
 * A draggable unread badge (§118.1): press-hold the red dot,
 * drag it away and release past 72 dp — it pops and the
 * conversation is marked read. A short drag springs back and
 * nothing changes. While it is being dragged (or popping) the
 * row's swipe and tap stay out of the way: the badge consumes
 * the gesture first. The badge only exists while unread > 0, so
 * its remembered state resets whenever the count returns to
 * zero and a new unread arrives.
 */
@Composable
private fun DraggableUnreadBadge(
    count: Int,
    onClear: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    // §118.4: a firm tap when the bubble pops (the clear moment).
    val haptic = LocalHapticFeedback.current
    val offsetAnim = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    var popping by remember { mutableStateOf(false) }
    val popScale by animateFloatAsState(
        targetValue = if (popping) 1.35f else 1f,
        animationSpec = tween(180), label = "badgePop"
    )
    val popAlpha by animateFloatAsState(
        targetValue = if (popping) 0f else 1f,
        animationSpec = tween(180), label = "badgeFade"
    )
    val distanceDp = with(density) {
        offsetAnim.value.getDistance().toDp().value
    }
    val scale = if (popping) popScale else DragBadgeLogic.scaleFor(distanceDp)
    val alpha = if (popping) popAlpha else 1f
    Box(
        modifier = modifier
            .graphicsLayer {
                translationX = offsetAnim.value.x
                translationY = offsetAnim.value.y
                scaleX = scale
                scaleY = scale
                this.alpha = alpha
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = {
                        scope.launch { offsetAnim.snapTo(Offset.Zero) }
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        scope.launch {
                            offsetAnim.snapTo(offsetAnim.value + dragAmount)
                        }
                    },
                    onDragEnd = {
                        val distDp = with(density) {
                            offsetAnim.value.getDistance().toDp().value
                        }
                        if (DragBadgeLogic.shouldClear(distDp)) {
                            popping = true
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            scope.launch {
                                delay(180)
                                onClear()
                            }
                        } else {
                            scope.launch {
                                offsetAnim.animateTo(
                                    Offset.Zero,
                                    spring(dampingRatio = 0.6f)
                                )
                            }
                        }
                    },
                    onDragCancel = {
                        scope.launch { offsetAnim.snapTo(Offset.Zero) }
                    }
                )
            }
    ) {
        Badge { Text(count.toString()) }
    }
}

/**
 * The small red dot on a muted row's avatar (§122.2): WeChat
 * shows a dot, not a number, when a muted conversation has
 * unread messages. 8 dp, error red — the same red as the count
 * badge — straddling the avatar's top-right corner. It takes no
 * gestures: taps pass through to the row. A BoxScope extension
 * so the caller can align it inside the avatar's Box.
 */
@Composable
private fun BoxScope.MutedUnreadDot() {
    Box(
        modifier = Modifier
            .align(Alignment.TopEnd)
            .offset(x = 2.dp, y = 2.dp)
            .size(MutedDotLogic.DOT_SIZE_DP.dp)
            .background(MaterialTheme.colorScheme.error, CircleShape)
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun ChatsTab(
    app: TuxunChatApp,
    profile: Profile,
    onOpenSearch: () -> Unit,
    onOpenAddFriend: () -> Unit,
    onOpenScan: () -> Unit,
    onGoContacts: () -> Unit,
    onOpenChat: (String) -> Unit,
    onOpenCreateGroup: () -> Unit,
    onOpenGroupChat: (String) -> Unit,
    onOpenTempRoom: (String) -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    var menuOpen by remember { mutableStateOf(false) }
    // §99.2: delete asks first — the long-press item and the swipe
    // only record which conversation is pending; the dialog's
    // confirm runs the same three local-only steps the old
    // immediate delete ran (hide + drop notification + clear draft).
    var pendingDelete by remember { mutableStateOf<MergedConv?>(null) }
    // §118.1: the temp-room long-press menu (which room it is
    // open for) and the destroy confirm (which room is pending).
    var tempMenuRoom by remember { mutableStateOf<TempConvRow?>(null) }
    var pendingTempDestroy by remember { mutableStateOf<TempConvRow?>(null) }
    fun deleteConversation(conv: MergedConv) {
        scope.launch {
            when (conv) {
                is MergedConv.Peer -> {
                    app.chatStore.updateConvState(conv.summary.peerId) {
                        it.copy(hiddenUntilMs = System.currentTimeMillis())
                    }
                    // §53 F2: a deleted conversation's notification goes too.
                    app.notifier.cancelFor(conv.summary.peerId)
                    // §55.3 F1: and its draft — it must not resurrect
                    // when the conversation reappears.
                    app.drafts.setDraft(
                        com.tuxunchat.android.data.DraftLogic.peerKey(conv.summary.peerId), ""
                    )
                }
                is MergedConv.Group -> {
                    app.groupStore.updateConvState(conv.summary.groupId) {
                        it.copy(hiddenUntilMs = System.currentTimeMillis())
                    }
                    app.notifier.cancelForGroup(conv.summary.groupId)
                    app.drafts.setDraft(
                        com.tuxunchat.android.data.DraftLogic.groupKey(conv.summary.groupId), ""
                    )
                }
            }
        }
    }
    val messages by app.chatStore.messages.collectAsState()
    val convStates by app.chatStore.convStates.collectAsState()
    // §147 F2b: data-row ids (message edits) — list aggregation
    // skips them for sorting and unread counting.
    val chatDataRowIds by app.chatStore.dataRowIds.collectAsState()
    val storeLoaded by app.chatStore.loaded.collectAsState()
    var profiles by remember { mutableStateOf<Map<String, Profile>>(emptyMap()) }
    var friendIdSet by remember { mutableStateOf<Set<String>?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    // §67 F7: peer ids whose profile fetch has completed (hit or
    // confirmed miss). A row may only fall back to the
    // "unknown user / cannot decrypt" wording once its peer is in
    // here — before that it is simply still loading.
    var attemptedProfileIds by remember {
        mutableStateOf<Set<String>>(emptySet())
    }

    // Drafts (§13.4) and remarks (§13.2) drive the row rendering.
    val drafts by app.drafts.drafts.collectAsState()
    // Temp rooms (§59.17) for the standing rows in the list.
    val tempRooms by app.tempConvs.rooms.collectAsState()
    val tempPrefs by app.tempRoomPrefs.prefs.collectAsState()
    // §118.1: destroyed rooms never reappear; pinned rooms stand
    // first, the rest keep their server order.
    val visibleTempRooms = remember(tempRooms, tempPrefs) {
        TempRoomListLogic.visibleRooms(tempRooms, tempPrefs.pins, tempPrefs.destroyed)
    }
    // §118.1: unclaimed transfers per peer + their server states
    // — the list flag reads the store × the cache.
    val pendingTransfersMap by app.pendingTransfers.transfers.collectAsState()
    val transferStates by app.tcpay.statusCache.collectAsState()
    val remarksMap by app.remarks.remarks.collectAsState()

    // Site config (§30.6): the announcement bar and the
    // group-creation flag read the shared state.
    val siteConfig by app.siteConfig.state.collectAsState()
    val announcementDismissed by app.settings.announcementDismissed
        .collectAsState(initial = emptySet())

    // Group side of the merged conversation list (design card §10).
    val groupMessages by app.groupStore.messages.collectAsState()
    val groupLastRead by app.groupStore.lastReadMs.collectAsState()
    val groupConvStates by app.groupStore.convStates.collectAsState()
    // §147 F2b: data-row ids (poll votes / chain rows / group edits).
    val groupDataRowIds by app.groupStore.dataRowIds.collectAsState()
    val myGroups by app.groups.myGroups.collectAsState()
    var groupProfiles by remember {
        mutableStateOf<Map<String, Map<String, Profile>>>(emptyMap())
    }

    suspend fun loadProfiles() {
        val outcome = app.friends.loadFriendships()
        if (outcome is RepoOutcome.Ok) {
            val ids = Relations.friendIds(profile.id, outcome.value)
            friendIdSet = ids.toSet()
            val loaded = app.friends.loadProfiles(ids)
            // §67 F7: merge, never replace — the conversation
            // batch (§67 F7 effect below) keeps non-friend peers
            // in this same map, and a friendship reload must not
            // evict them.
            if (loaded is RepoOutcome.Ok) profiles = profiles + loaded.value
        }
    }
    LaunchedEffect(Unit) { loadProfiles() }

    // C11: a friendship change (new request accepted elsewhere, a
    // friend added from another surface) refreshes the friend set
    // behind the conversation list too.
    val chatFriendshipChanges by app.chat.friendshipChanges.collectAsState()
    LaunchedEffect(chatFriendshipChanges) {
        if (chatFriendshipChanges > 0) loadProfiles()
    }

    // §120: a background profile refresh lands here — re-read the
    // refreshed ids (a pure cache hit now, zero network) and merge
    // them into the list state, so a renamed friend's new name
    // appears without reopening the page.
    LaunchedEffect(Unit) {
        app.profileCache.updates.collect { ids ->
            val loaded = app.friends.loadProfiles(ids)
            if (loaded is RepoOutcome.Ok && loaded.value.isNotEmpty()) {
                profiles = profiles + loaded.value
                if (groupProfiles.isNotEmpty()) {
                    groupProfiles = groupProfiles.mapValues { (_, m) ->
                        val fresh = loaded.value.filterKeys { it in m }
                        if (fresh.isEmpty()) m else m + fresh
                    }
                }
            }
        }
    }

    // Member profiles per group, for the collage avatars and the
    // "sender: preview" prefix on group rows. §67 F7: member ids
    // of ALL groups are fetched in one batched loadProfiles call
    // — the old shape awaited one profile query per group,
    // serially, so the last group's names arrived last.
    LaunchedEffect(myGroups) {
        val membersByGroup = mutableMapOf<String, List<String>>()
        val allIds = mutableSetOf<String>()
        for (group in myGroups) {
            val members = app.groups.loadMembers(group.id)
            if (members is com.tuxunchat.android.data.GroupsOutcome.Ok) {
                val ids = members.value.map { it.userId }
                membersByGroup[group.id] = ids
                allIds += ids
            }
        }
        if (allIds.isEmpty()) return@LaunchedEffect
        val loaded = app.friends.loadProfiles(allIds)
        if (loaded is RepoOutcome.Ok) {
            val result = mutableMapOf<String, Map<String, Profile>>()
            for ((groupId, ids) in membersByGroup) {
                result[groupId] = ids.mapNotNull { loaded.value[it] }
                    .associateBy { it.id }
            }
            if (result.isNotEmpty()) groupProfiles = result
        }
    }

    val conversations = remember(messages, convStates, chatDataRowIds, profile.id) {
        ChatLogic.buildConversations(messages, profile.id, convStates, chatDataRowIds)
    }
    // §146 F2: the visible rows per conversation, for the preview
    // tail scan — same grouping and hide filter as
    // buildConversations, so the scan only ever sees rows the
    // list itself counts. Store order (ascending by createdMs,
    // id); the resolver scans reversed.
    val messagesByPeer = remember(messages, convStates, profile.id) {
        messages.filter { it.tempId == null }.groupBy { it.peerId(profile.id) }
            .mapValues { (peerId, rows) ->
                val hiddenUntil = convStates[peerId]?.hiddenUntilMs ?: 0L
                rows.filter { it.createdMs > hiddenUntil }
            }
    }
    val groupConversations = remember(
        groupMessages, groupLastRead, groupConvStates, groupDataRowIds, profile.id
    ) {
        GroupLogic.buildGroupConversations(
            groupMessages, profile.id, groupLastRead, groupConvStates, groupDataRowIds
        )
    }
    // §146 F2: same, for groups — same grouping and hide filter
    // as buildGroupConversations.
    val groupMessagesByGroup = remember(groupMessages, groupConvStates) {
        groupMessages.groupBy { it.groupId }
            .mapValues { (groupId, rows) ->
                val hiddenUntil = groupConvStates[groupId]?.hiddenUntilMs ?: 0L
                rows.filter { it.createdMs > hiddenUntil }
            }
    }
    // One merged list: pinned first, then newest first — group and
    // one-to-one rows interleave purely by their last message time.
    val merged = remember(conversations, groupConversations) {
        val rows = mutableListOf<MergedConv>()
        conversations.forEach { rows += MergedConv.Peer(it) }
        groupConversations.forEach { rows += MergedConv.Group(it) }
        rows.sortedWith(
            compareByDescending<MergedConv> { it.pinned }
                .thenByDescending { it.lastMs }
                .thenBy { it.key }
        )
    }

    // §103.1: the pinned section folds — pinned rows live behind
    // one header row until the user opens it. The merged order
    // itself is untouched.
    val (pinnedRows, restRows) = remember(merged) { merged.partition { it.pinned } }
    val pinnedExpanded by app.pinnedFold.expanded.collectAsState()
    // §103.3: the header's unread total — muted pinned rows left
    // out, the §11.4 badge rule, same as the bottom badge.
    val pinnedUnread = remember(pinnedRows, convStates, groupConvStates) {
        PinnedFoldLogic.pinnedUnread(pinnedRows.map { row ->
            val muted = when (row) {
                is MergedConv.Peer -> convStates[row.summary.peerId]?.muted == true
                is MergedConv.Group -> groupConvStates[row.summary.groupId]?.muted == true
            }
            PinnedFoldLogic.PinnedRow(unread = row.unread, muted = muted)
        })
    }

    // §67 F7: conversation peers get their profiles in ONE batch,
    // in parallel with the friendships load — not after it, and
    // not only for accepted friends. The old chain sourced every
    // row's name and decryption key from the friendships table
    // alone, so a peer outside that set (a removed friend, a
    // not-yet-accepted contact) could never resolve, and every
    // row waited for two serial round trips before any key
    // existed. Completed fetches are recorded in
    // attemptedProfileIds, hit or miss, so a row can tell
    // "still loading" from "genuinely no profile".
    LaunchedEffect(conversations, profiles, attemptedProfileIds) {
        val wanted = conversations.map { it.peerId }
            .filter {
                it != profile.id && it !in profiles &&
                    it !in attemptedProfileIds
            }
            .distinct()
        if (wanted.isEmpty()) return@LaunchedEffect
        val loaded = app.friends.loadProfiles(wanted)
        if (loaded is RepoOutcome.Ok) {
            profiles = profiles + loaded.value
            attemptedProfileIds = attemptedProfileIds + wanted
        }
    }
    val zone = remember { ZoneId.systemDefault() }

    // §99.2: delete asks first, and says plainly that it only
    // removes this phone's copy — the other side is not affected.
    if (pendingDelete != null) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.main_delete_conv_title)) },
            text = { Text(stringResource(R.string.main_delete_conv_body)) },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        val conv = pendingDelete
                        pendingDelete = null
                        if (conv != null) {
                            app.haptics.perform(HapticLevel.L1)
                            deleteConversation(conv)
                        }
                    }
                ) { Text(stringResource(R.string.main_delete_confirm)) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = { pendingDelete = null }
                ) { Text(stringResource(R.string.common_cancel)) }
            }
        )
    }

    // §118.1: destroying a temp room asks first, and says plainly
    // that it only removes this phone's copy — the server row
    // lives until its 30-day expiry and the peer is not affected.
    if (pendingTempDestroy != null) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pendingTempDestroy = null },
            title = { Text(stringResource(R.string.temp_destroy)) },
            text = { Text(stringResource(R.string.temp_destroy_confirm)) },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        val room = pendingTempDestroy
                        pendingTempDestroy = null
                        if (room != null) {
                            app.haptics.perform(HapticLevel.L1)
                            app.tempRoomPrefs.destroy(room.id)
                            scope.launch {
                                app.chatStore.deleteTempRoomMessages(room.id)
                            }
                        }
                    }
                ) { Text(stringResource(R.string.temp_destroy)) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = { pendingTempDestroy = null }
                ) { Text(stringResource(R.string.common_cancel)) }
            }
        )
    }

    // §103.5: one copy of the row rendering, shared by the folded
    // pinned section and the rest of the list — the §45 F3 count
    // guard and the §99 exact-string guard both assume a single
    // copy in this file, so this lambda is declared before the
    // list that calls it and never duplicated.
    val renderRow: @Composable (MergedConv) -> Unit = { row ->
        Column {
            when (row) {
                is MergedConv.Peer ->
                    if (row.summary.peerId == profile.id) {
                        SelfConversationRow(
                            app = app,
                            profile = profile,
                            summary = row.summary,
                            // §146 F2: the preview tail scan reads
                            // this conversation's visible rows.
                            rows = messagesByPeer[row.summary.peerId] ?: emptyList(),
                            zone = zone,
                            onOpenChat = onOpenChat
                        )
                    } else {
                        ConversationRow(
                    app = app,
                    summary = row.summary,
                    // §146 F2: the preview tail scan reads this
                    // conversation's visible rows.
                    rows = messagesByPeer[row.summary.peerId] ?: emptyList(),
                    peerProfile = profiles[row.summary.peerId],
                    peerAttempted =
                        row.summary.peerId in attemptedProfileIds,
                    remark = remarksMap[row.summary.peerId],
                    draft = drafts[
                        com.tuxunchat.android.data.DraftLogic
                            .peerKey(row.summary.peerId)
                    ],
                    peerState = Relations.peerConvState(
                        row.summary.peerId, friendIdSet
                    ),
                    muted = convStates[row.summary.peerId]?.muted == true,
                    zone = zone,
                    // §142 F1: the wipe-notice preview reads who wiped.
                    myId = profile.id,
                    // §118.1: this peer's unclaimed transfers +
                    // their server states — the red [转账] flag.
                    pendingTransfers =
                        pendingTransfersMap[row.summary.peerId] ?: emptyMap(),
                    transferStates = transferStates,
                    onRequestDelete = {
                        pendingDelete = MergedConv.Peer(row.summary)
                    },
                    onOpenChat = onOpenChat
                        )
                    }
                is MergedConv.Group -> GroupConversationRow(
                    app = app,
                    myId = profile.id,
                    summary = row.summary,
                    // §146 F2: the preview tail scan reads this
                    // group's visible rows.
                    rows = groupMessagesByGroup[row.summary.groupId] ?: emptyList(),
                    muted = groupConvStates[row.summary.groupId]?.muted == true,
                    mentionAlert =
                        groupConvStates[row.summary.groupId]?.mentionAlert == true &&
                            row.summary.unread > 0,
                    group = myGroups.firstOrNull { it.id == row.summary.groupId },
                    memberProfiles = groupProfiles[row.summary.groupId]
                        ?: emptyMap(),
                    remarksMap = remarksMap,
                    draft = drafts[
                        com.tuxunchat.android.data.DraftLogic
                            .groupKey(row.summary.groupId)
                    ],
                    zone = zone,
                    onRequestDelete = {
                        pendingDelete = MergedConv.Group(row.summary)
                    },
                    onOpenGroupChat = onOpenGroupChat
                )
            }
            // §118.1: a pinned row's divider carries the pinned
            // tint full-width — the old inset divider left a
            // strip of page background at the left edge.
            if (row.pinned) PinnedDivider() else GroupDivider(72.dp)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("TuxunChat") },
            actions = {
                IconButton(onClick = {
                    app.haptics.perform(HapticLevel.L1)
                    onOpenSearch()
                }) {
                    Icon(
                        Icons.Filled.Search,
                        contentDescription = stringResource(R.string.main_search)
                    )
                }
                IconButton(onClick = {
                    app.haptics.perform(HapticLevel.L1)
                    menuOpen = true
                }) {
                    Icon(
                        Icons.Filled.Add,
                        contentDescription = stringResource(R.string.main_more)
                    )
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    // §30.6: group creation off site-wide hides the entry.
                    if (siteConfig.groupsEnabled) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.main_create_group)) },
                            leadingIcon = {
                                Icon(Icons.Filled.GroupAdd, contentDescription = null)
                            },
                            onClick = {
                                menuOpen = false
                                onOpenCreateGroup()
                            }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.main_add_friend)) },
                        leadingIcon = { Icon(Icons.Filled.PersonAdd, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            onOpenAddFriend()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.main_scan)) },
                        leadingIcon = { Icon(Icons.Filled.QrCodeScanner, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            onOpenScan()
                        }
                    )
                }
            }
        )
        // §30.6: the admin's announcement sits between the top bar
        // and the list until this account dismisses this text.
        if (com.tuxunchat.android.data.SiteConfigLogic.announcementVisible(
                siteConfig, profile.id, announcementDismissed
            )
        ) {
            AnnouncementBar(
                app = app,
                profile = profile,
                text = siteConfig.announcementText
            )
        }
        // §59.19: the media-quota warning banner — steady while
        // usage sits over the warning line (the over-the-red-line
        // states get the full-screen notice in MainScreen).
        val quotaSnap by app.mediaPolicy.quota.collectAsState()
        if (quotaSnap.state ==
            com.tuxunchat.android.data.MediaQuotaLogic.State.WARN
        ) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    stringResource(
                        R.string.media_warn_banner,
                        com.tuxunchat.android.util.ByteSize.label(quotaSnap.usageBytes),
                        com.tuxunchat.android.util.ByteSize.label(quotaSnap.limitBytes)
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
        }
        when {
            !storeLoaded -> Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) { CircularProgressIndicator() }
            merged.isEmpty() -> Column(modifier = Modifier.fillMaxSize()) {
                // The self-chat row is always there (§17.6), even
                // before the first conversation exists.
                SelfConversationRow(
                    app = app,
                    profile = profile,
                    summary = null,
                    zone = zone,
                    onOpenChat = onOpenChat
                )
                EmptyState(
                    icon = Icons.Filled.ChatBubble,
                    title = stringResource(R.string.main_no_chats_title),
                    subtitle = stringResource(R.string.main_no_chats_sub),
                    buttonText = stringResource(R.string.main_go_add_friend),
                    onButton = {
                        app.haptics.perform(HapticLevel.L1)
                        onGoContacts()
                    }
                )
            }
            else -> PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = {
                    scope.launch {
                        refreshing = true
                        runCatching { app.chat.syncNow() }
                        runCatching { app.groups.refreshMyGroups() }
                        loadProfiles()
                        refreshing = false
                    }
                },
                modifier = Modifier.fillMaxSize()
            ) {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    // Temp rooms (§59.17): standing rows above the
                    // merged list while a room is alive; the avatar
                    // carries the green lock badge from the design.
                    items(visibleTempRooms, key = { "temp-${it.id}" }) { room ->
                        val peerId = room.peerId(profile.id)
                        val peerProfile = profiles[peerId]
                        val isTempPinned = room.id in tempPrefs.pins
                        Column {
                            Box {
                            ListItem(
                                headlineContent = {
                                    Text(
                                        peerProfile?.let {
                                            app.displayProfile(it).shownName
                                        } ?: stringResource(R.string.temp_title)
                                    )
                                },
                                supportingContent = {
                                    Text(stringResource(R.string.temp_list_sub))
                                },
                                leadingContent = {
                                    Box {
                                        AvatarBlock(
                                            // §117.1: the avatar initial
                                            // matches the resolved name
                                            // in the headline above.
                                            displayName = peerProfile?.let {
                                                app.displayProfile(it).shownName
                                            } ?: "?",
                                            username = peerProfile?.username ?: "",
                                            size = 48,
                                            avatarPath = peerProfile?.avatarPath
                                        )
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.BottomEnd)
                                                .size(18.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    androidx.compose.ui.graphics.Color(
                                                        0xFF2E7D32
                                                    )
                                                ),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                Icons.Filled.Lock,
                                                contentDescription =
                                                    stringResource(R.string.temp_title),
                                                tint = androidx.compose.ui.graphics.Color.White,
                                                modifier = Modifier.size(11.dp)
                                            )
                                        }
                                    }
                                },
                                colors = CardRowColors(),
                                modifier = Modifier.combinedClickable(
                                    onClick = {
                                        app.haptics.perform(HapticLevel.L1)
                                        onOpenTempRoom(room.id)
                                    },
                                    onLongClick = { tempMenuRoom = room }
                                )
                            )
                            // §118.1: the temp-row long-press menu —
                            // destroy (asks first) and pin / unpin.
                            // Compared by id: a refresh may replace
                            // the row instance under an open menu.
                            DropdownMenu(
                                expanded = tempMenuRoom?.id == room.id,
                                onDismissRequest = { tempMenuRoom = null }
                            ) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            if (isTempPinned) {
                                                stringResource(R.string.temp_unpin)
                                            } else {
                                                stringResource(R.string.temp_pin)
                                            }
                                        )
                                    },
                                    onClick = {
                                        tempMenuRoom = null
                                        app.haptics.perform(HapticLevel.L2)
                                        app.tempRoomPrefs.setPinned(
                                            room.id, !isTempPinned
                                        )
                                    }
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(stringResource(R.string.temp_destroy))
                                    },
                                    onClick = {
                                        tempMenuRoom = null
                                        pendingTempDestroy = room
                                    }
                                )
                            }
                            }
                            GroupDivider(72.dp)
                        }
                    }
                    // Self-chat (§17.6): a real conversation row when
                    // self messages exist, a standing entry row when
                    // they do not — either way it is always here.
                    if (conversations.none { it.peerId == profile.id }) {
                        item(key = "self-chat") {
                            Column {
                                SelfConversationRow(
                                    app = app,
                                    profile = profile,
                                    summary = null,
                                    zone = zone,
                                    onOpenChat = onOpenChat
                                )
                                GroupDivider(72.dp)
                            }
                        }
                    }
                    if (pinnedRows.isNotEmpty()) {
                        item(key = "pinned-fold") {
                            Column {
                                PinnedFoldHeader(
                                    count = pinnedRows.size,
                                    unread = pinnedUnread,
                                    expanded = pinnedExpanded,
                                    onToggle = {
                                        app.haptics.perform(HapticLevel.L1)
                                        app.pinnedFold.setExpanded(!pinnedExpanded)
                                    }
                                )
                                PinnedDivider()
                            }
                        }
                        if (pinnedExpanded) {
                            items(pinnedRows, key = { it.key }) { row -> renderRow(row) }
                        }
                    }
                    items(restRows, key = { it.key }) { row -> renderRow(row) }
                }
            }
        }
    }
}

/**
 * Localised one-line preview for a conversation's last message:
 * kind labels win over the raw body (§17.6/§18.11/§18.16), the
 * decrypted body serves plain text, and anything undecryptable
 * says so instead of showing ciphertext.
 */
@Composable
private fun summaryTextFor(
    isVideo: Boolean,
    isVoice: Boolean,
    isImage: Boolean,
    isSticker: Boolean,
    isRecalled: Boolean,
    decoded: com.tuxunchat.android.data.TextEnvelope.Decoded?
): String = when {
    isRecalled -> stringResource(R.string.main_summary_recalled)
    isVideo -> stringResource(R.string.main_summary_video)
    isVoice -> stringResource(R.string.main_summary_voice)
    isSticker -> stringResource(R.string.main_summary_sticker)
    isImage -> stringResource(R.string.main_summary_image)
    decoded?.isPat == true -> stringResource(R.string.main_summary_pat)
    // §76.3/§76.4: poll/chain rows (headers and data rows alike)
    // preview as their kind label, never as raw payload text.
    decoded?.isPoll == true || decoded?.isPollVote == true ||
        decoded?.isPollClose == true ->
        stringResource(R.string.main_summary_poll)
    decoded?.isChain == true || decoded?.isChainJoin == true ||
        decoded?.isChainClose == true || decoded?.isChainLeave == true ->
        stringResource(R.string.main_summary_chain)
    // §112.1: a merged record previews as "[聊天记录]" — the body
    // already is that title; the branch pins the string like the
    // poll/chain branches above.
    decoded?.isMergeForward == true ->
        stringResource(R.string.main_summary_mergefwd)
    // §79: share rows preview as their kind label too.
    decoded?.isShareRow == true -> stringResource(R.string.main_summary_share)
    // §85.3: a transfer previews as its kind label, never as the
    // note or the raw payload.
    decoded?.isTransfer == true -> stringResource(R.string.main_summary_transfer)
    // §86.1: a packet previews as its kind label, never as the
    // blessing or the raw payload.
    decoded?.isPacket == true -> stringResource(
        if (decoded.isGift) R.string.main_summary_gift else R.string.main_summary_packet
    )
    // §168 F5: a temp-room invite's body IS the room id — the
    // preview showed the raw UUID; a burn-set row's body is
    // empty — the preview was blank; a collection previews as
    // its kind label like transfer/packet. Kind labels win.
    decoded?.isTempInvite == true ->
        stringResource(R.string.main_summary_temp_invite)
    decoded?.isBurnSet == true ->
        stringResource(R.string.main_summary_burn_set)
    decoded?.isCollection == true ->
        stringResource(R.string.main_summary_collection)
    decoded?.isCard == true -> stringResource(R.string.main_summary_card)
    decoded?.isLoc == true -> stringResource(R.string.main_summary_loc)
    decoded?.isCallLog == true -> stringResource(R.string.main_summary_call)
    // §97.2: a mute / unmute line previews as its own wording,
    // never as an empty body (the burn-set line's empty preview
    // is the older wart this does not copy).
    // §172.3: a bot-join line previews as its own wording,
    // never as an empty body (same rule as the mute line).
    decoded?.isBotJoin == true -> stringResource(
        R.string.group_bot_join_notice,
        decoded.botName?.takeIf { it.isNotBlank() }
            ?: stringResource(R.string.group_bot_badge)
    )
    decoded?.isMuteNotice == true -> stringResource(
        if (decoded.kind ==
            com.tuxunchat.android.data.TextEnvelope.KIND_MUTESET
        ) {
            R.string.group_mute_set_notice
        } else {
            R.string.group_mute_lift_notice
        },
        decoded.muteTarget ?: ""
    )
    // §67 F3: a spoiler's body never reaches the list preview —
    // the mask stands in until the conversation is opened.
    decoded?.hasSpoiler == true -> stringResource(R.string.chat_spoiler_preview)
    decoded != null -> decoded.body
    else -> stringResource(R.string.main_summary_undecryptable)
}

/**
 * The standing self-chat row (§17.6): own avatar, the fixed
 * feature name, and — once self messages exist — the same kind
 * of preview as any other conversation. Long-press pins it.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun SelfConversationRow(
    app: TuxunChatApp,
    profile: Profile,
    summary: ChatLogic.ConversationSummary?,
    // §146 F2: this conversation's visible rows, for the preview
    // tail scan (store order; the resolver scans reversed).
    rows: List<com.tuxunchat.android.data.LocalMessage> = emptyList(),
    zone: ZoneId,
    onOpenChat: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val timeLabels = com.tuxunchat.android.ui.common.rememberTimeLabels()
    var menuOpen by remember { mutableStateOf(false) }
    val last = summary?.lastMessage
    val myKey = remember(profile.publicKey) {
        profile.publicKey.takeIf { it.isNotBlank() }?.let {
            runCatching { Base64.getDecoder().decode(it) }.getOrNull()
        }
    }
    // §36.1: the preview decryption runs on the preview
    // assembler's background dispatcher, never in composition.
    // While it is in flight the preview line stays empty (the
    // row's two-line shape does not move); a genuinely
    // undecryptable row lands as a resolved null and only then
    // shows the "cannot decrypt" label.
    val previews by app.previews.states.collectAsState()
    val needsDecrypt = last != null && previewNeedsDecrypt(
        last.isRecalled, last.isVideo(), last.isVoice(),
        last.isImage(), last.isSticker(), isFriendNotice = false
    )
    val previewKey = last?.let { PreviewKeys.self(it.id) }
    val previewToken = last?.let {
        // §146 F2: the row count rides the token — a local delete
        // can change the tail scan's answer without changing `last`.
        PreviewKeys.token(it.ciphertext, myKey?.contentHashCode() ?: -1, rows.size)
    }
    val previewEntry = if (previewKey != null && previewToken != null) {
        previews[previewKey]?.takeIf { it.token == previewToken }
    } else {
        null
    }
    // §146 F2: the preview reads the RESOLVED source row, not
    // necessarily `last` — a data row (an edit row) can sit on
    // top of it. Before the entry lands the row falls back to
    // `last`, which the pending branch already hides behind an
    // empty line.
    val previewRow = previewEntry?.sourceId?.let { sourceId ->
        rows.firstOrNull { it.id == sourceId }
    } ?: last
    LaunchedEffect(previewKey, previewToken) {
        val message = last
        val keyBytes = myKey
        if (message != null && keyBytes != null && needsDecrypt &&
            previewKey != null && previewToken != null
        ) {
            app.previews.request(previewKey, previewToken) {
                com.tuxunchat.android.data.ListPreviewLogic.resolve(
                    rows.map { row ->
                        com.tuxunchat.android.data.ListPreviewLogic.PeerRow(row) { target ->
                            app.chat.decryptEnvelope(target, keyBytes)
                        }
                    }
                ) ?: com.tuxunchat.android.data.ListPreviewLogic.Resolved(
                    message.id, app.chat.decryptEnvelope(message, keyBytes)
                )
            }
        }
    }
    val previewPending = needsDecrypt && myKey != null && previewEntry == null
    val preview = if (last == null) {
        stringResource(R.string.main_self_chat_sub)
    } else if (previewPending) {
        ""
    } else {
        summaryTextFor(
            previewRow?.isVideo() == true, previewRow?.isVoice() == true,
            previewRow?.isImage() == true, previewRow?.isSticker() == true,
            previewRow?.isRecalled == true, previewEntry?.decoded
        )
    }
    Surface(
        color = if (summary?.pinned == true) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
        } else {
            MaterialTheme.colorScheme.surface
        }
    ) {
        Box {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .combinedClickable(
                        onClick = {
                            app.haptics.perform(HapticLevel.L1)
                            onOpenChat(profile.id)
                        },
                        onLongClick = { menuOpen = true }
                    )
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AvatarBlock(
                    displayName = profile.shownName,
                    username = profile.username,
                    size = 48,
                    avatarPath = profile.avatarPath,
                    localAvatarFile = if (profile.avatarPath == null) {
                        app.localAvatarFile()
                    } else {
                        null
                    }
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.main_self_chat_name),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (last != null) {
                            Text(
                                ChatLogic.listTimeLabel(
                                    last.createdMs, zone, System.currentTimeMillis(),
                                    timeLabels
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Text(
                        preview,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = {
                        Text(
                            if (summary?.pinned == true) {
                                stringResource(R.string.main_unpin)
                            } else {
                                stringResource(R.string.main_pin)
                            }
                        )
                    },
                    onClick = {
                        menuOpen = false
                        app.haptics.perform(HapticLevel.L2)
                        scope.launch {
                            app.chatStore.updateConvState(profile.id) {
                                it.copy(pinned = summary?.pinned != true)
                            }
                        }
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun ConversationRow(
    app: TuxunChatApp,
    summary: ChatLogic.ConversationSummary,
    peerProfile: Profile?,
    peerAttempted: Boolean = false,
    remark: String?,
    draft: String?,
    peerState: Relations.PeerConvState,
    muted: Boolean,
    zone: ZoneId,
    // §142 F1: the wipe-notice preview needs to know who wiped —
    // the row's own wording differs per side.
    myId: String,
    // §118.1: this peer's unclaimed transfers (transfer id ->
    // created ms) + their server states — the red [转账] flag
    // reads the store × the cache, and the last message's own
    // pending transfer reads the preview decode. (Before
    // onRequestDelete: a new parameter goes before the lambda
    // parameters, §2.3.32.)
    pendingTransfers: Map<String, Long> = emptyMap(),
    transferStates: Map<String, com.tuxunchat.android.data.TcpayRepository.TransferState> = emptyMap(),
    // §146 F2: this conversation's visible rows, for the preview
    // tail scan (store order; the resolver scans reversed).
    rows: List<com.tuxunchat.android.data.LocalMessage> = emptyList(),
    // §99.2: the row never deletes by itself — it asks the list,
    // which shows the confirm dialog. (Before onOpenChat: a new
    // parameter goes before the lambda parameters, §2.3.32.)
    onRequestDelete: () -> Unit,
    onOpenChat: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val timeLabels = com.tuxunchat.android.ui.common.rememberTimeLabels()
    val dismissState = rememberSwipeToDismissBoxState()
    var menuOpen by remember { mutableStateOf(false) }
    val last = summary.lastMessage
    val peerKey = remember(peerProfile?.publicKey) {
        peerProfile?.publicKey?.takeIf { it.isNotBlank() }?.let {
            runCatching { Base64.getDecoder().decode(it) }.getOrNull()
        }
    }
    // §36.1: preview decryption is asynchronous now (see the
    // self-chat row for the full note). A pending row shows an
    // empty preview line rather than flashing "cannot decrypt"
    // for a message that simply has not been opened yet.
    val previews by app.previews.states.collectAsState()
    val needsDecrypt = previewNeedsDecrypt(
        last.isRecalled, last.isVideo(), last.isVoice(),
        last.isImage(), last.isSticker(), last.isFriendNotice(),
        isWipeNotice = last.isWipeNotice()
    )
    val previewKey = PreviewKeys.peer(last.id)
    val previewToken = PreviewKeys.token(
        // §146 F2: the row count rides the token — a local delete
        // can change the tail scan's answer without changing `last`.
        last.ciphertext, peerKey?.contentHashCode() ?: -1, rows.size
    )
    val previewEntry = previews[previewKey]?.takeIf { it.token == previewToken }
    // §146 F2: the preview reads the RESOLVED source row, not
    // necessarily `last` — a data row (an edit row) can sit on
    // top of it. Before the entry lands the row falls back to
    // `last`, which the pending branch already hides behind an
    // empty line.
    val previewRow = previewEntry?.sourceId?.let { sourceId ->
        rows.firstOrNull { it.id == sourceId }
    } ?: last
    LaunchedEffect(previewKey, previewToken) {
        val keyBytes = peerKey
        if (keyBytes != null && needsDecrypt) {
            app.previews.request(previewKey, previewToken) {
                com.tuxunchat.android.data.ListPreviewLogic.resolve(
                    rows.map { row ->
                        com.tuxunchat.android.data.ListPreviewLogic.PeerRow(row) { target ->
                            app.chat.decryptEnvelope(target, keyBytes)
                        }
                    }
                ) ?: com.tuxunchat.android.data.ListPreviewLogic.Resolved(
                    last.id, app.chat.decryptEnvelope(last, keyBytes)
                )
            }
        }
    }
    // §67 F7: "pending" also covers the peer whose profile has
    // not been fetched yet — with no key in hand the row is
    // still loading, and showing "cannot decrypt" then is a
    // false claim (it used to sit on screen until the profile
    // arrived, then quietly heal). Only a peer whose fetch
    // completed without yielding a key may resolve to the
    // undecryptable label.
    val previewPending = needsDecrypt && previewEntry == null &&
        (peerKey != null || !peerAttempted)
    // §28.8: a notice-only conversation previews the notice itself.
    // §142 F1: a wipe-notice row previews the wipe line — the
    // wording differs per side (sender is the wiper by
    // construction, so isMine reads it correctly on both ends).
    // §146 F2: the notice checks read the resolved source row —
    // a data row can sit on top of the notice.
    val summaryText = if (previewRow.isFriendNotice()) {
        stringResource(R.string.chat_friend_notice)
    } else if (previewRow.isWipeNotice()) {
        stringResource(
            if (previewRow.isMine(myId)) R.string.chat_wiped_by_me
            else R.string.chat_wiped_by_peer
        )
    } else if (previewPending) {
        ""
    } else {
        summaryTextFor(
            previewRow.isVideo(), previewRow.isVoice(), previewRow.isImage(),
            previewRow.isSticker(), previewRow.isRecalled, previewEntry?.decoded
        )
    }
    // §118.1: the red [转账] flag. The last message's own pending
    // transfer paints the whole preview red (it reads the preview
    // decode, so it works even when the store never got the note
    // — e.g. notifications off at arrival); an earlier pending
    // transfer prefixes a red [转账] to the latest message,
    // unless the last message is itself a transfer (its own kind
    // label already says so).
    // §146 F2: the transfer flag reads the resolved source row's
    // decode and time — a data row on top must not lend the card
    // its own timestamp.
    val sourceDecoded = previewEntry?.decoded
    val sourceIsTransfer = sourceDecoded?.isTransfer == true
    val sourceTransferPending = sourceIsTransfer &&
        sourceDecoded?.transferId?.let {
            TransferPendingLogic.isPending(
                it, previewRow.createdMs, transferStates, System.currentTimeMillis()
            )
        } == true
    val earlierPending = TransferPendingLogic.hasPendingTransfer(
        pendingTransfers, transferStates, System.currentTimeMillis()
    )
    val previewAnnotated: AnnotatedString = when {
        sourceTransferPending -> AnnotatedString(
            summaryText,
            SpanStyle(color = MaterialTheme.colorScheme.error)
        )
        earlierPending && !sourceIsTransfer -> buildAnnotatedString {
            withStyle(SpanStyle(color = MaterialTheme.colorScheme.error)) {
                append(stringResource(R.string.main_summary_transfer))
                append(" ")
            }
            append(summaryText)
        }
        else -> AnnotatedString(summaryText)
    }
    // Remark wins over the nickname (§13.2).
    val shownName = peerProfile?.let {
        com.tuxunchat.android.data.DisplayNames.resolve(it, remark)
    } ?: stringResource(R.string.notif_friend_fallback)
    val notFriend = peerState == Relations.PeerConvState.NOT_FRIEND

    LaunchedEffect(dismissState.currentValue) {
        when (dismissState.currentValue) {
            SwipeToDismissBoxValue.StartToEnd -> {
                // §99.3: only when there is unread to mark — with
                // nothing unread the row just bounces back.
                if (summary.unread > 0) {
                    app.chat.markRead(summary.peerId)
                }
                dismissState.reset()
            }
            SwipeToDismissBoxValue.EndToStart -> {
                // §99.2: the swipe only asks — the dialog confirms.
                onRequestDelete()
                dismissState.reset()
            }
            SwipeToDismissBoxValue.Settled -> Unit
        }
    }

    SwipeToDismissBox(
        state = dismissState,
        backgroundContent = {
            val direction = dismissState.dismissDirection
            val isDelete = direction == SwipeToDismissBoxValue.EndToStart
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        if (isDelete) {
                            MaterialTheme.colorScheme.errorContainer
                        } else {
                            MaterialTheme.colorScheme.primaryContainer
                        }
                    )
                    .padding(horizontal = 20.dp),
                contentAlignment = if (isDelete) Alignment.CenterEnd else Alignment.CenterStart
            ) {
                Text(
                    if (isDelete) stringResource(R.string.main_delete)
                    else if (summary.unread > 0) stringResource(R.string.main_mark_read)
                    else stringResource(R.string.main_already_read),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isDelete) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    }
                )
            }
        }
    ) {
        Surface(
            color = if (summary.pinned) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
            } else {
                MaterialTheme.colorScheme.surface
            }
        ) {
            Box {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .combinedClickable(
                            onClick = {
                                app.haptics.perform(HapticLevel.L1)
                                onOpenChat(summary.peerId)
                            },
                            onLongClick = { menuOpen = true }
                        )
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box {
                        AvatarBlock(
                            displayName = shownName,
                            username = peerProfile?.username ?: summary.peerId,
                            size = 48,
                            avatarPath = peerProfile?.avatarPath
                        )
                        // §122.2: a muted row with unread still
                        // carries a small red dot on the avatar —
                        // WeChat shows the dot, not a number.
                        if (MutedDotLogic.showDot(muted, summary.unread)) {
                            MutedUnreadDot()
                        }
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                shownName,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (notFriend) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = MaterialTheme.colorScheme.errorContainer,
                                    modifier = Modifier.padding(end = 8.dp)
                                ) {
                                    Text(
                                        stringResource(R.string.main_not_friend),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.padding(
                                            horizontal = 6.dp, vertical = 2.dp
                                        )
                                    )
                                }
                            }
                            Text(
                                ChatLogic.listTimeLabel(
                                    last.createdMs, zone, System.currentTimeMillis(),
                                    timeLabels
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (draft != null) {
                                // Draft marker wins over the last-message
                                // summary (§13.4), in red like WeChat.
                                Text(
                                    stringResource(R.string.main_draft_prefix) + " " + draft,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            } else {
                                Text(
                                    previewAnnotated,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            // Muted rows carry no red badge (§11.4): a
                            // quiet bell icon stands in its place.
                            if (muted) {
                                Icon(
                                    Icons.Filled.NotificationsOff,
                                    contentDescription = stringResource(R.string.main_mute),
                                    modifier = Modifier
                                        .padding(start = 8.dp)
                                        .size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else if (summary.unread > 0) {
                                // §118.1: the badge drags away to
                                // mark read (WeChat-style).
                                DraggableUnreadBadge(
                                    count = summary.unread,
                                    onClear = {
                                        scope.launch {
                                            app.chat.markRead(summary.peerId)
                                        }
                                    },
                                    modifier = Modifier.padding(start = 8.dp)
                                )
                            }
                        }
                    }
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(if (summary.pinned) stringResource(R.string.main_unpin) else stringResource(R.string.main_pin)) },
                        onClick = {
                            menuOpen = false
                            app.haptics.perform(HapticLevel.L2)
                            scope.launch {
                                app.chatStore.updateConvState(summary.peerId) {
                                    it.copy(pinned = !summary.pinned)
                                }
                            }
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(if (muted) stringResource(R.string.main_unmute) else stringResource(R.string.main_mute)) },
                        onClick = {
                            menuOpen = false
                            app.haptics.perform(HapticLevel.L2)
                            scope.launch {
                                app.chatStore.updateConvState(summary.peerId) {
                                    it.copy(muted = !muted)
                                }
                            }
                        }
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                if (summary.unread > 0) stringResource(R.string.main_mark_read)
                                else stringResource(R.string.main_mark_unread)
                            )
                        },
                        onClick = {
                            menuOpen = false
                            app.haptics.perform(HapticLevel.L1)
                            scope.launch {
                                if (summary.unread > 0) {
                                    app.chat.markRead(summary.peerId)
                                } else {
                                    // §99.1: a local-only reminder —
                                    // the row badges 1 until read.
                                    app.chatStore.updateConvState(summary.peerId) {
                                        it.copy(markedUnread = true)
                                    }
                                }
                            }
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.main_delete_conv)) },
                        onClick = {
                            menuOpen = false
                            app.haptics.perform(HapticLevel.L1)
                            // §99.2: ask first — the dialog confirms.
                            onRequestDelete()
                        }
                    )
                }
            }
        }
    }
}

/** Group row of the merged conversation list: same gestures as the peer row. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun GroupConversationRow(
    app: TuxunChatApp,
    myId: String,
    summary: GroupLogic.GroupConversationSummary,
    muted: Boolean,
    mentionAlert: Boolean,
    group: GroupRow?,
    memberProfiles: Map<String, Profile>,
    remarksMap: Map<String, String>,
    draft: String?,
    zone: ZoneId,
    // §146 F2: this group's visible rows, for the preview tail
    // scan (store order; the resolver scans reversed).
    rows: List<com.tuxunchat.android.data.LocalGroupMessage> = emptyList(),
    // §99.2: the row never deletes by itself — it asks the list,
    // which shows the confirm dialog. (Before onOpenGroupChat: a
    // new parameter goes before the lambda parameters, §2.3.32.)
    onRequestDelete: () -> Unit,
    onOpenGroupChat: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val timeLabels = com.tuxunchat.android.ui.common.rememberTimeLabels()
    val dismissState = rememberSwipeToDismissBoxState()
    var menuOpen by remember { mutableStateOf(false) }
    val last = summary.lastMessage
    val groupId = summary.groupId

    // §36.1: asynchronous preview decryption, as on the peer row.
    // The token carries the group-key epoch, so a key wrap that
    // lands late re-runs rows that could not open before.
    val previews by app.previews.states.collectAsState()
    val needsDecrypt = previewNeedsDecrypt(
        last.isRecalled, last.isVideo(), last.isVoice(),
        last.isImage(), last.isSticker(), isFriendNotice = false
    )
    val previewKey = PreviewKeys.group(last.id)
    val previewToken = PreviewKeys.token(
        // §146 F2: the row count rides the token — a local delete
        // can change the tail scan's answer without changing `last`.
        last.ciphertext, app.groups.previewKeyEpoch(groupId), rows.size
    )
    val previewEntry = previews[previewKey]?.takeIf { it.token == previewToken }
    // §146 F2: the preview reads the RESOLVED source row, not
    // necessarily `last` — a data row (a ballot, an edit row) can
    // sit on top of it. Before the entry lands the row falls back
    // to `last`, which the pending branch already hides behind an
    // empty line.
    val previewRow = previewEntry?.sourceId?.let { sourceId ->
        rows.firstOrNull { it.id == sourceId }
    } ?: last
    LaunchedEffect(previewKey, previewToken) {
        if (needsDecrypt) {
            app.previews.request(previewKey, previewToken) {
                com.tuxunchat.android.data.ListPreviewLogic.resolve(
                    rows.map { row ->
                        com.tuxunchat.android.data.ListPreviewLogic.GroupRow(row) { target ->
                            app.groups.decryptEnvelope(target)
                        }
                    }
                ) ?: com.tuxunchat.android.data.ListPreviewLogic.Resolved(
                    last.id, app.groups.decryptEnvelope(last)
                )
            }
        }
    }
    val previewPending = needsDecrypt && previewEntry == null
    val basePreview = summaryTextFor(
        previewRow.isVideo(), previewRow.isVoice(), previewRow.isImage(),
        previewRow.isSticker(), previewRow.isRecalled, previewEntry?.decoded
    )
    val sender = memberProfiles[previewRow.senderId]
    val summaryText = if (previewPending) {
        // The whole line (sender prefix included) waits for the
        // decryption; an empty line keeps the row's shape still.
        ""
    } else if (previewRow.senderId != myId && sender != null) {
        // Remark wins over the nickname (§13.2).
        "${com.tuxunchat.android.data.DisplayNames.resolve(sender, remarksMap[sender.id])}${stringResource(R.string.label_separator)}$basePreview"
    } else {
        basePreview
    }
    val collageMembers = remember(memberProfiles, group?.ownerId) {
        val all = memberProfiles.values.toList()
        all.sortedByDescending { it.id == group?.ownerId }
    }

    LaunchedEffect(dismissState.currentValue) {
        when (dismissState.currentValue) {
            SwipeToDismissBoxValue.StartToEnd -> {
                // §99.3: only when there is unread to mark — with
                // nothing unread the row just bounces back.
                if (summary.unread > 0) {
                    // §53 F1: via the repository so the notification drops too.
                    app.groups.markRead(groupId)
                }
                dismissState.reset()
            }
            SwipeToDismissBoxValue.EndToStart -> {
                // §99.2: the swipe only asks — the dialog confirms.
                onRequestDelete()
                dismissState.reset()
            }
            SwipeToDismissBoxValue.Settled -> Unit
        }
    }

    SwipeToDismissBox(
        state = dismissState,
        backgroundContent = {
            val direction = dismissState.dismissDirection
            val isDelete = direction == SwipeToDismissBoxValue.EndToStart
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        if (isDelete) {
                            MaterialTheme.colorScheme.errorContainer
                        } else {
                            MaterialTheme.colorScheme.primaryContainer
                        }
                    )
                    .padding(horizontal = 20.dp),
                contentAlignment = if (isDelete) Alignment.CenterEnd else Alignment.CenterStart
            ) {
                Text(
                    if (isDelete) stringResource(R.string.main_delete)
                    else if (summary.unread > 0) stringResource(R.string.main_mark_read)
                    else stringResource(R.string.main_already_read),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isDelete) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    }
                )
            }
        }
    ) {
        Surface(
            color = if (summary.pinned) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
            } else {
                MaterialTheme.colorScheme.surface
            }
        ) {
            Box {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .combinedClickable(
                            onClick = {
                                app.haptics.perform(HapticLevel.L1)
                                onOpenGroupChat(groupId)
                            },
                            onLongClick = { menuOpen = true }
                        )
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box {
                        GroupAvatar(members = collageMembers, size = 48)
                        // §122.2: muted + unread → the small red
                        // dot on the avatar (WeChat-style).
                        if (MutedDotLogic.showDot(muted, summary.unread)) {
                            MutedUnreadDot()
                        }
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                group?.displayName ?: stringResource(R.string.main_group_fallback),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                ChatLogic.listTimeLabel(
                                    last.createdMs, zone, System.currentTimeMillis(),
                                    timeLabels
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (draft != null) {
                                Text(
                                    stringResource(R.string.main_draft_prefix) + " " + draft,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            } else {
                                // An unread @-mention leads the
                                // preview in red, WeChat-style (§17.6).
                                if (mentionAlert) {
                                    Text(
                                        stringResource(R.string.main_mention_tag),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.error,
                                        maxLines = 1,
                                        modifier = Modifier.padding(end = 4.dp)
                                    )
                                }
                                Text(
                                    summaryText,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (muted) {
                                Icon(
                                    Icons.Filled.NotificationsOff,
                                    contentDescription = stringResource(R.string.main_mute),
                                    modifier = Modifier
                                        .padding(start = 8.dp)
                                        .size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else if (summary.unread > 0) {
                                // §118.1: the badge drags away to
                                // mark read (WeChat-style).
                                DraggableUnreadBadge(
                                    count = summary.unread,
                                    onClear = {
                                        scope.launch {
                                            app.groups.markRead(groupId)
                                        }
                                    },
                                    modifier = Modifier.padding(start = 8.dp)
                                )
                            }
                        }
                    }
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(if (summary.pinned) stringResource(R.string.main_unpin) else stringResource(R.string.main_pin)) },
                        onClick = {
                            menuOpen = false
                            app.haptics.perform(HapticLevel.L2)
                            scope.launch {
                                app.groupStore.updateConvState(groupId) {
                                    it.copy(pinned = !summary.pinned)
                                }
                            }
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(if (muted) stringResource(R.string.main_unmute) else stringResource(R.string.main_mute)) },
                        onClick = {
                            menuOpen = false
                            app.haptics.perform(HapticLevel.L2)
                            scope.launch {
                                app.groupStore.updateConvState(groupId) {
                                    it.copy(muted = !muted)
                                }
                            }
                        }
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                if (summary.unread > 0) stringResource(R.string.main_mark_read)
                                else stringResource(R.string.main_mark_unread)
                            )
                        },
                        onClick = {
                            menuOpen = false
                            app.haptics.perform(HapticLevel.L1)
                            scope.launch {
                                if (summary.unread > 0) {
                                    app.groups.markRead(groupId)
                                } else {
                                    // §99.1: a local-only reminder —
                                    // the row badges 1 until read.
                                    app.groupStore.updateConvState(groupId) {
                                        it.copy(markedUnread = true)
                                    }
                                }
                            }
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.main_delete_conv)) },
                        onClick = {
                            menuOpen = false
                            app.haptics.perform(HapticLevel.L1)
                            // §99.2: ask first — the dialog confirms.
                            onRequestDelete()
                        }
                    )
                }
            }
        }
    }
}

private sealed interface ContactsUi {
    data object Loading : ContactsUi
    data class Failed(val message: String) : ContactsUi
    data class Loaded(val groups: List<ContactGroup>) : ContactsUi
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ContactsTab(
    app: TuxunChatApp,
    profile: Profile,
    pendingCount: Int,
    onOpenNewFriends: () -> Unit,
    onOpenMyQr: () -> Unit,
    onOpenScan: () -> Unit,
    onOpenFriendProfile: (String) -> Unit,
    onOpenGroups: () -> Unit,
    onOpenTags: () -> Unit,
    onOpenBroadcast: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var ui by remember { mutableStateOf<ContactsUi>(ContactsUi.Loading) }
    // Friend tags (§18.10): the filter chips above the list.
    val tagsState by app.tags.state.collectAsState()
    var selectedTag by remember { mutableStateOf<String?>(null) }
    val contactsNotReadyText = stringResource(R.string.main_contacts_not_ready)
    // Remarks rename + re-sort the contact list live (§13.2).
    val remarksMap by app.remarks.remarks.collectAsState()

    suspend fun load() {
        when (val outcome = app.friends.loadFriendships()) {
            is RepoOutcome.Ok -> {
                val ids = Relations.friendIds(profile.id, outcome.value)
                when (val profiles = app.friends.loadProfiles(ids)) {
                    is RepoOutcome.Ok -> {
                        ui = ContactsUi.Loaded(
                            ContactGroups.group(
                                profiles.value.values.map { p ->
                                    com.tuxunchat.android.data.DisplayNames
                                        .withRemark(p, remarksMap[p.id])
                                }
                            )
                        )
                    }
                    is RepoOutcome.Failed -> ui = ContactsUi.Failed(profiles.message)
                    RepoOutcome.NotConfigured ->
                        ui = ContactsUi.Failed(contactsNotReadyText)
                }
            }
            is RepoOutcome.Failed -> ui = ContactsUi.Failed(outcome.message)
            RepoOutcome.NotConfigured ->
                ui = ContactsUi.Failed(contactsNotReadyText)
        }
    }

    LaunchedEffect(remarksMap) { load() }

    // §161 F1: the list used to reload only on a remark change or
    // on re-entry — a request accepted elsewhere (or a friend
    // deleting me) while this tab sat open left the list stale
    // even though the tab badge already followed the same signal
    // (C11). The new-friends page (73 F1) and the conversation
    // list's profile reload (C11) both follow friendshipChanges;
    // the contacts tab now does the same. load() never blanks
    // the list first, so the live reload does not flicker, and
    // the LazyColumn keeps its scroll position.
    val friendshipChanges by app.chat.friendshipChanges.collectAsState()
    LaunchedEffect(friendshipChanges) {
        if (friendshipChanges == 0) return@LaunchedEffect
        load()
    }

    // §26: the whole tab is ONE LazyColumn — the entry card, the
    // tag filter row, the letter sections and the empty/failed
    // states are all items of the same list, so the page scrolls
    // as a whole at any height. The alphabet index bar floats
    // over the list area.
    val listState = rememberLazyListState()
    val loadedGroups = (ui as? ContactsUi.Loaded)?.groups
    val visibleGroups = remember(loadedGroups, selectedTag, tagsState) {
        val groups = loadedGroups ?: return@remember emptyList()
        if (selectedTag == null) {
            groups
        } else {
            val memberIds = app.tags.friendsWithTag(selectedTag!!)
            groups.mapNotNull { group ->
                val kept = group.friends.filter { it.id in memberIds }
                if (kept.isEmpty()) null else group.copy(friends = kept)
            }
        }
    }
    val showChips = tagsState.tags.isNotEmpty() && loadedGroups != null
    // Flat position of each section header inside the LazyColumn:
    // the entry card (1 item) and the chips row (0/1 item) lead.
    val sectionStart = remember(visibleGroups, showChips) {
        val map = mutableMapOf<String, Int>()
        var index = 1 + if (showChips) 1 else 0
        for (group in visibleGroups) {
            map[group.letter] = index
            index += 1 + group.friends.size
        }
        map
    }
    var activeLetter by remember { mutableStateOf<String?>(null) }

    fun jumpTo(letter: String) {
        val target = sectionStart[letter] ?: return
        if (activeLetter != letter) {
            activeLetter = letter
            app.haptics.perform(HapticLevel.L1)
        }
        scope.launch { listState.animateScrollToItem(target) }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(title = { Text(stringResource(R.string.main_contacts_title)) })
        Box(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize()
            ) {
                item(key = "entries") {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                    ) {
                        Column {
                            ListItem(
                                headlineContent = { Text(stringResource(R.string.main_new_friends)) },
                                leadingContent = {
                                    Icon(Icons.Filled.PersonAdd, contentDescription = null)
                                },
                                trailingContent = {
                                    if (pendingCount > 0) {
                                        Badge { Text(pendingCount.toString()) }
                                    }
                                },
                                colors = CardRowColors(),
                                modifier = Modifier.clickableRow {
                                    app.haptics.perform(HapticLevel.L1)
                                    onOpenNewFriends()
                                }
                            )
                            GroupDivider(56.dp)
                            ListItem(
                                headlineContent = { Text(stringResource(R.string.main_groups)) },
                                leadingContent = {
                                    Icon(Icons.Filled.Groups, contentDescription = null)
                                },
                                colors = CardRowColors(),
                                modifier = Modifier.clickableRow {
                                    app.haptics.perform(HapticLevel.L1)
                                    onOpenGroups()
                                }
                            )
                            GroupDivider(56.dp)
                            ListItem(
                                headlineContent = { Text(stringResource(R.string.main_my_qr)) },
                                leadingContent = {
                                    Icon(Icons.Filled.QrCode, contentDescription = null)
                                },
                                colors = CardRowColors(),
                                modifier = Modifier.clickableRow {
                                    app.haptics.perform(HapticLevel.L1)
                                    onOpenMyQr()
                                }
                            )
                            GroupDivider(56.dp)
                            ListItem(
                                headlineContent = { Text(stringResource(R.string.main_broadcast)) },
                                supportingContent = {
                                    Text(stringResource(R.string.main_broadcast_sub))
                                },
                                leadingContent = {
                                    Icon(Icons.Filled.Campaign, contentDescription = null)
                                },
                                colors = CardRowColors(),
                                modifier = Modifier.clickableRow {
                                    app.haptics.perform(HapticLevel.L1)
                                    onOpenBroadcast()
                                }
                            )
                            GroupDivider(56.dp)
                            ListItem(
                                headlineContent = { Text(stringResource(R.string.main_tags)) },
                                supportingContent = {
                                    Text(stringResource(R.string.main_tags_sub))
                                },
                                leadingContent = {
                                    Icon(Icons.Filled.Label, contentDescription = null)
                                },
                                colors = CardRowColors(),
                                modifier = Modifier.clickableRow {
                                    app.haptics.perform(HapticLevel.L1)
                                    onOpenTags()
                                }
                            )
                        }
                    }
                }
                if (showChips) {
                    item(key = "tag-chips") {
                        com.tuxunchat.android.ui.contacts.TagFilterChips(
                            tags = tagsState.tags,
                            selected = selectedTag,
                            onSelect = { selectedTag = it }
                        )
                    }
                }
                when (val state = ui) {
                    ContactsUi.Loading -> item(key = "loading") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 48.dp),
                            contentAlignment = Alignment.Center
                        ) { CircularProgressIndicator() }
                    }
                    is ContactsUi.Failed -> item(key = "failed") {
                        EmptyStateContent(
                            icon = Icons.Filled.WifiOff,
                            title = state.message,
                            subtitle = stringResource(R.string.main_load_failed_sub),
                            buttonText = stringResource(R.string.common_retry),
                            onButton = {
                                ui = ContactsUi.Loading
                                scope.launch { load() }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 32.dp, vertical = 48.dp)
                        )
                    }
                    is ContactsUi.Loaded -> {
                        if (visibleGroups.isEmpty()) {
                            item(key = "empty") {
                                // Audit U17: filtering by a tag with
                                // no members showed the "you have no
                                // friends at all" state — wrong words
                                // and a wrong button. The tag state
                                // says which tag and offers to clear.
                                if (selectedTag != null) {
                                    EmptyStateContent(
                                        icon = Icons.Filled.Contacts,
                                        title = stringResource(
                                            R.string.contacts_tag_empty,
                                            selectedTag!!
                                        ),
                                        buttonText = stringResource(
                                            R.string.contacts_tag_clear
                                        ),
                                        onButton = {
                                            app.haptics.perform(HapticLevel.L1)
                                            selectedTag = null
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 32.dp, vertical = 48.dp)
                                    )
                                } else {
                                    EmptyStateContent(
                                        icon = Icons.Filled.Contacts,
                                        title = stringResource(R.string.main_no_friends_title),
                                        subtitle = stringResource(R.string.main_no_friends_sub),
                                        buttonText = stringResource(R.string.main_scan_add_friend),
                                        onButton = {
                                            app.haptics.perform(HapticLevel.L1)
                                            onOpenScan()
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 32.dp, vertical = 48.dp)
                                    )
                                }
                            }
                        } else {
                            for (group in visibleGroups) {
                                stickyHeader(key = "h-" + group.letter) {
                                    Text(
                                        text = group.letter,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            // §28.4-3: the letter strip takes
                                            // the page-ground tone, so it
                                            // glides over the rows as a grey
                                            // band instead of cutting hard
                                            // against the list area.
                                            .background(MaterialTheme.colorScheme.background)
                                            .padding(horizontal = 16.dp, vertical = 6.dp)
                                    )
                                }
                                itemsIndexed(
                                    group.friends,
                                    key = { _, friend -> friend.id }
                                ) { index, friend ->
                                    Column(modifier = Modifier.animateItem()) {
                                        ListItem(
                                            headlineContent = { Text(friend.shownName) },
                                            supportingContent = { Text(stringResource(R.string.me_username_line, friend.shownTChatId)) },
                                            leadingContent = {
                                                AvatarBlock(
                                                    displayName = friend.shownName,
                                                    username = friend.username,
                                                    size = 48,
                                                    avatarPath = friend.avatarPath
                                                )
                                            },
                                            modifier = Modifier.clickableRow {
                                                app.haptics.perform(HapticLevel.L1)
                                                onOpenFriendProfile(friend.id)
                                            }
                                        )
                                        if (index < group.friends.lastIndex) {
                                            GroupDivider(72.dp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (visibleGroups.isNotEmpty()) {
                AlphabetIndexBar(
                    letters = visibleGroups.map { it.letter },
                    activeLetter = activeLetter,
                    onJump = { jumpTo(it) },
                    modifier = Modifier.align(Alignment.CenterEnd)
                )
            }
        }
    }
}

/** Alphabet index bar overlaid on the contacts list: tap a letter, or drag across letters. */
@Composable
private fun AlphabetIndexBar(
    letters: List<String>,
    activeLetter: String?,
    onJump: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var barHeightPx by remember { mutableIntStateOf(0) }
    Column(
        modifier = modifier
            .padding(end = 4.dp)
            .onSizeChanged { barHeightPx = it.height }
            .pointerInput(letters) {
                detectVerticalDragGestures { change, _ ->
                    if (barHeightPx > 0 && letters.isNotEmpty()) {
                        val slot = barHeightPx.toFloat() / letters.size
                        val idx = (change.position.y / slot)
                            .toInt()
                            .coerceIn(0, letters.lastIndex)
                        onJump(letters[idx])
                    }
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        for (letter in letters) {
            // The visual dot stays 22dp, but the tap slot is a
            // 36x24dp area and the whole bar also drags (§14.1).
            Box(
                modifier = Modifier
                    .size(width = 36.dp, height = 24.dp)
                    .clickableRow { onJump(letter) },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(
                            if (letter == activeLetter) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = letter,
                        style = MaterialTheme.typography.labelSmall,
                        textAlign = TextAlign.Center,
                        color = if (letter == activeLetter) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DiscoverTab(
    app: TuxunChatApp,
    profile: Profile,
    momentsUnseen: Boolean,
    onOpenMoments: () -> Unit,
    onOpenScan: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenVideos: () -> Unit = {},
    // §170.1: the TXBot entry, after the videos card.
    onOpenTxBot: () -> Unit = {}
) {
    var latestAuthor by remember { mutableStateOf<Profile?>(null) }
    // §30.6: the Moments entry hides while the flag is off.
    val siteConfig by app.siteConfig.state.collectAsState()

    // Preview on the moments row: avatar of whoever posted last.
    // §128.2: the newest moment I may actually see — a blocked /
    // hidden / out-of-range author's avatar no longer shows here.
    // Declared before both effects that use it (local-fun ordering).
    suspend fun loadLatestAuthor() {
        val outcome = app.moments.latestVisibleMoment()
        if (outcome is MomentsOutcome.Ok) {
            val latest = outcome.value
            if (latest != null && latest.authorId != profile.id) {
                val author = app.friends.profileById(latest.authorId)
                if (author is RepoOutcome.Ok) latestAuthor = author.value
            }
        }
    }

    LaunchedEffect(Unit) { loadLatestAuthor() }

    // §144 F2: the avatar follows a new post live — the dot
    // already lit on the realtime trigger while the avatar still
    // showed the previous poster. Same mayShowMoment gate as the
    // dot, so a blocked / hidden / out-of-range author's post
    // changes neither.
    LaunchedEffect(Unit) {
        app.moments.incomingMoments.collect { moment ->
            if (moment.authorId != profile.id && app.moments.mayShowMoment(moment)) {
                loadLatestAuthor()
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(title = { Text(stringResource(R.string.main_discover_title)) })
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (siteConfig.momentsEnabled) {
                Card {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.main_moments)) },
                    supportingContent = { Text(stringResource(R.string.main_moments_sub)) },
                    leadingContent = {
                        Icon(Icons.Filled.PhotoLibrary, contentDescription = null)
                    },
                    trailingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (momentsUnseen) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.error)
                                )
                            }
                            val author = latestAuthor
                            if (author != null) {
                                AvatarBlock(
                                    displayName = app.displayName(author),
                                    username = author.username,
                                    size = 36,
                                    avatarPath = author.avatarPath,
                                    modifier = Modifier.padding(start = 8.dp)
                                )
                            }
                        }
                    },
                        colors = CardRowColors(),
                        modifier = Modifier.clickableRow {
                            app.haptics.perform(HapticLevel.L1)
                            onOpenMoments()
                        }
                    )
                }
            }
            Card {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.videos_title)) },
                    supportingContent = { Text(stringResource(R.string.videos_entry_sub)) },
                    leadingContent = {
                        Icon(Icons.Filled.PlayCircle, contentDescription = null)
                    },
                    colors = CardRowColors(),
                    modifier = Modifier.clickableRow {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenVideos()
                    }
                )
            }
            // §170.1: TXBot — bring your own AI. Its own card
            // between the videos card and the scan/search card;
            // no red dot, no nagging, the user opens it.
            Card {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.txbot_title)) },
                    supportingContent = {
                        Text(stringResource(R.string.txbot_entry_sub))
                    },
                    leadingContent = {
                        Icon(Icons.Filled.SmartToy, contentDescription = null)
                    },
                    trailingContent = {
                        Icon(
                            Icons.Filled.ChevronRight,
                            contentDescription = null
                        )
                    },
                    colors = CardRowColors(),
                    modifier = Modifier.clickableRow {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenTxBot()
                    }
                )
            }
            Card {
                Column {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.main_scan)) },
                        supportingContent = { Text(stringResource(R.string.main_scan_sub)) },
                        leadingContent = {
                            Icon(Icons.Filled.QrCodeScanner, contentDescription = null)
                        },
                        colors = CardRowColors(),
                        modifier = Modifier.clickableRow {
                            app.haptics.perform(HapticLevel.L1)
                            onOpenScan()
                        }
                    )
                    GroupDivider(56.dp)
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.main_search_title)) },
                        supportingContent = { Text(stringResource(R.string.main_search_sub)) },
                        leadingContent = {
                            Icon(Icons.Filled.Search, contentDescription = null)
                        },
                        colors = CardRowColors(),
                        modifier = Modifier.clickableRow {
                            app.haptics.perform(HapticLevel.L1)
                            onOpenSearch()
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MeTab(
    app: TuxunChatApp,
    profile: Profile,
    onOpenProfile: () -> Unit,
    onOpenMyQr: () -> Unit,
    onOpenFavorites: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenStatusFeed: () -> Unit = {},
    // §85.1: the TCPay wallet entry.
    onOpenWallet: () -> Unit = {},
    // §87.4: the fullscreen music player for an owner id.
    onOpenMusicPlayer: (String) -> Unit = {}
) {
    // My status (§59.13) and the friends-in-status heads for the
    // second capsule (§84.1); both refresh together.
    var myStatus by remember {
        mutableStateOf<com.tuxunchat.android.data.StatusRow?>(null)
    }
    var statusTick by remember { mutableIntStateOf(0) }
    var statusEditorOpen by remember { mutableStateOf(false) }
    var statusViewOpen by remember { mutableStateOf(false) }
    var friendsInStatus by remember {
        mutableStateOf<List<com.tuxunchat.android.data.StatusFeedLogic.Entry>>(
            emptyList()
        )
    }
    LaunchedEffect(statusTick) {
        myStatus = app.statuses.myStatus()
        friendsInStatus = runCatching {
            com.tuxunchat.android.ui.me.loadFriendsInStatus(app)
        }.getOrDefault(emptyList())
    }
    // §84.1: the Me tab follows the WeChat reference's layout —
    // no top bar, a full-width identity block (avatar 72 + name +
    // TChatID line, QR glyph top-right, chevron at the edge), the
    // status capsules under the text column, then full-width
    // groups on the gray page ground. Functions are unchanged.
    // §107.6: the Me tab has no top bar — the page is edge to
    // edge, so the outer (non-scrolling) column takes the status
    // bar inset itself; the inset never scrolls away and the
    // identity block can never slide under the status bar.
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .clickableRow {
                            app.haptics.perform(HapticLevel.L1)
                            onOpenProfile()
                        }
                        .padding(start = 20.dp, end = 8.dp, top = 20.dp, bottom = 16.dp)
                ) {
                    Row(verticalAlignment = Alignment.Top) {
                        AvatarBlock(
                            displayName = profile.shownName,
                            username = profile.username,
                            size = 72,
                            avatarPath = profile.avatarPath,
                            localAvatarFile = if (profile.avatarPath == null) {
                                app.localAvatarFile()
                            } else {
                                null
                            }
                        )
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 16.dp, top = 4.dp)
                        ) {
                            Text(
                                profile.shownName,
                                style = MaterialTheme.typography.headlineSmall
                            )
                            Text(
                                stringResource(
                                    R.string.me_tchatid_line, profile.shownTChatId
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 6.dp)
                            )
                        }
                        IconButton(onClick = {
                            app.haptics.perform(HapticLevel.L1)
                            onOpenMyQr()
                        }) {
                            Icon(
                                Icons.Filled.QrCode,
                                contentDescription = stringResource(R.string.main_my_qr)
                            )
                        }
                        Icon(
                            Icons.Filled.ChevronRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .padding(top = 12.dp, end = 8.dp)
                                .size(20.dp)
                        )
                    }
                    // Status capsules, aligned with the text column
                    // (avatar 72 + gap 16 = 88dp in).
                    Row(
                        modifier = Modifier.padding(start = 88.dp, top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        MeStatusCapsule(
                            // §143 F2: my capsule yields first — its
                            // text already ellipsises — so the
                            // friends pill always stays on screen.
                            modifier = Modifier.weight(1f, fill = false),
                            label = if (myStatus != null) {
                                buildString {
                                    if (myStatus!!.emoji.isNotEmpty()) {
                                        append(myStatus!!.emoji).append(' ')
                                    }
                                    append(myStatus!!.body)
                                }
                            } else {
                                stringResource(R.string.status_capsule_set)
                            },
                            onClick = {
                                app.haptics.perform(HapticLevel.L1)
                                if (myStatus != null) {
                                    statusViewOpen = true
                                } else {
                                    statusEditorOpen = true
                                }
                            }
                        )
                        if (friendsInStatus.isNotEmpty()) {
                            MeStatusCapsule(
                                label = stringResource(
                                    R.string.me_status_friends_live,
                                    friendsInStatus.size
                                ),
                                leadingEmoji = friendsInStatus.first()
                                    .status.emoji.takeIf { it.isNotEmpty() },
                                onClick = {
                                    app.haptics.perform(HapticLevel.L1)
                                    onOpenStatusFeed()
                                }
                            )
                        }
                    }
                }
            }
            // My homepage music (§87.4): the capsule under the
            // identity block, with a manage line into edit-profile
            // — absent entirely when no song is set.
            if (profile.hasMusic) {
                Spacer(Modifier.height(10.dp))
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        com.tuxunchat.android.ui.music.ProfileMusicCapsule(
                            app = app,
                            profile = profile,
                            onOpenPlayer = { onOpenMusicPlayer(profile.id) }
                        )
                        TextButton(
                            onClick = {
                                app.haptics.perform(HapticLevel.L1)
                                onOpenProfile()
                            },
                            modifier = Modifier.padding(top = 4.dp)
                        ) {
                            Text(stringResource(R.string.music_capsule_manage))
                        }
                    }
                }
            }
            // Groups: service, favorites and settings, each alone
            // — the reference's standalone-group rhythm.
            Spacer(Modifier.height(10.dp))
            // §85.1: the service group, in the reference's service
            // slot: one row, the TCPay wallet. No other service is
            // invented; the group grows only when a real one lands.
            Surface(
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                ListItem(
                    headlineContent = {
                        Text(
                            stringResource(R.string.tcpay_wallet_title),
                            style = MaterialTheme.typography.bodyLarge
                        )
                    },
                    leadingContent = {
                        Icon(
                            Icons.Filled.AccountBalanceWallet,
                            contentDescription = null,
                            modifier = Modifier.size(28.dp)
                        )
                    },
                    trailingContent = {
                        Icon(
                            Icons.Filled.ChevronRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    },
                    colors = CardRowColors(),
                    modifier = Modifier.height(58.dp).clickableRow {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenWallet()
                    }
                )
            }
            Spacer(Modifier.height(10.dp))
            Surface(
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                ListItem(
                    headlineContent = {
                        Text(
                            stringResource(R.string.main_favorites),
                            style = MaterialTheme.typography.bodyLarge
                        )
                    },
                    leadingContent = {
                        Icon(
                            Icons.Filled.Star,
                            contentDescription = null,
                            modifier = Modifier.size(28.dp)
                        )
                    },
                    trailingContent = {
                        Icon(
                            Icons.Filled.ChevronRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    },
                    colors = CardRowColors(),
                    modifier = Modifier.height(58.dp).clickableRow {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenFavorites()
                    }
                )
            }
            Spacer(Modifier.height(10.dp))
            Surface(
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                ListItem(
                    headlineContent = {
                        Text(
                            stringResource(R.string.main_settings),
                            style = MaterialTheme.typography.bodyLarge
                        )
                    },
                    leadingContent = {
                        Icon(
                            Icons.Filled.Settings,
                            contentDescription = null,
                            modifier = Modifier.size(28.dp)
                        )
                    },
                    trailingContent = {
                        Icon(
                            Icons.Filled.ChevronRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    },
                    colors = CardRowColors(),
                    modifier = Modifier.height(58.dp).clickableRow {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenSettings()
                    }
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (statusEditorOpen) {
        com.tuxunchat.android.ui.me.StatusEditorSheet(
            app = app,
            current = myStatus,
            onDismiss = { statusEditorOpen = false },
            onChanged = { statusTick++ }
        )
    }
    if (statusViewOpen && myStatus != null) {
        com.tuxunchat.android.ui.me.StatusViewSheet(
            app = app,
            status = myStatus!!,
            author = profile,
            myId = profile.id,
            onDismiss = { statusViewOpen = false }
        )
    }
}

/**
 * One outlined status capsule on the Me tab (§84.1): the
 * reference's pill under the identity text column — my own
 * status (or the set prompt), and the friends-in-status pill
 * when any friend is in one.
 */
@Composable
private fun MeStatusCapsule(
    label: String,
    leadingEmoji: String? = null,
    // §143 F2: the caller may shrink this capsule — the Me tab
    // passes weight(1f, fill = false) for my own capsule so the
    // friends-in-status pill is never pushed off screen.
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        shape = androidx.compose.foundation.shape.RoundedCornerShape(15.dp),
        color = androidx.compose.ui.graphics.Color.Transparent,
        border = androidx.compose.foundation.BorderStroke(
            1.dp, MaterialTheme.colorScheme.outline
        ),
        modifier = modifier
            .height(30.dp)
            .clickableRow(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 12.dp)
        ) {
            if (leadingEmoji != null) {
                Text(
                    leadingEmoji,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(end = 6.dp)
                )
            }
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 170.dp)
            )
        }
    }
}

/**
 * The site announcement bar (§30.6): pinned between the chats top
 * bar and the conversation list. Two lines at most in the bar;
 * tapping opens the full text; the × dismisses this exact text
 * for this account (a changed announcement hashes differently
 * and shows again).
 */
@Composable
private fun AnnouncementBar(
    app: TuxunChatApp,
    profile: Profile,
    text: String
) {
    val scope = rememberCoroutineScope()
    var fullOpen by remember { mutableStateOf(false) }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .clickableRow {
                app.haptics.perform(HapticLevel.L1)
                fullOpen = true
            }
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)
        ) {
            Icon(
                Icons.Filled.Campaign,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 10.dp)
            )
            IconButton(onClick = {
                app.haptics.perform(HapticLevel.L1)
                scope.launch {
                    app.settings.dismissAnnouncement(
                        com.tuxunchat.android.data.SiteConfigLogic
                            .announcementKey(profile.id, text)
                    )
                }
            }) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = stringResource(R.string.site_announcement_close)
                )
            }
        }
    }
    if (fullOpen) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { fullOpen = false },
            title = { Text(stringResource(R.string.site_announcement_title)) },
            // §41 F2: the announcement body can run to 500 chars;
            // an unscrolled dialog text pushes the close button
            // off screen at large font sizes. Scroll it (§39 F4
            // shape).
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState())
                ) {
                    Text(text)
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = { fullOpen = false }
                ) {
                    Text(stringResource(R.string.common_close))
                }
            }
        )
    }
}
