package com.tuxunchat.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.tuxunchat.android.data.Backend
import com.tuxunchat.android.data.MomentJumpBus
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.ProfileLookup
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.status.SessionStatus
import com.tuxunchat.android.ui.auth.ActivationScreen
import com.tuxunchat.android.ui.auth.AuthScreen
import com.tuxunchat.android.ui.auth.KeyRecoveryScreen
import androidx.navigation.NavType
import androidx.navigation.navArgument
import com.tuxunchat.android.ui.chats.ChatScreen
import com.tuxunchat.android.ui.chats.ForwardPickerScreen
import com.tuxunchat.android.ui.chats.ImageViewerScreen
import com.tuxunchat.android.ui.chats.SearchScreen
import com.tuxunchat.android.ui.contacts.AddFriendScreen
import com.tuxunchat.android.ui.contacts.FriendProfileScreen
import com.tuxunchat.android.ui.contacts.MyQrScreen
import com.tuxunchat.android.ui.contacts.NewFriendsScreen
import com.tuxunchat.android.ui.contacts.ScanScreen
import com.tuxunchat.android.ui.discover.MomentsComposeScreen
import com.tuxunchat.android.ui.discover.MomentsInteractionsScreen
import com.tuxunchat.android.ui.discover.MomentsScreen
import com.tuxunchat.android.ui.groups.CreateGroupScreen
import com.tuxunchat.android.ui.groups.GroupChatScreen
import com.tuxunchat.android.ui.groups.GroupInviteScreen
import com.tuxunchat.android.ui.groups.GroupListScreen
import com.tuxunchat.android.ui.groups.GroupManageScreen
import com.tuxunchat.android.ui.main.MainScreen
import com.tuxunchat.android.ui.me.AboutScreen
import com.tuxunchat.android.ui.me.BackupKeyScreen
import com.tuxunchat.android.ui.me.ChatBackgroundScreen
import com.tuxunchat.android.ui.me.EncryptionInfoScreen
import com.tuxunchat.android.ui.me.FavoritesScreen
import com.tuxunchat.android.ui.me.FingerprintScreen
import com.tuxunchat.android.ui.me.ProfileScreen
import com.tuxunchat.android.ui.me.SettingsScreen
import com.tuxunchat.android.ui.theme.TuxunChatTheme
import kotlinx.coroutines.launch

private enum class Gate { Loading, Auth, Activation, Recovery, Main }

class MainActivity : ComponentActivity() {

    companion object {
        /** Intent extra carrying the peer id a notification tap wants opened. */
        const val EXTRA_OPEN_PEER = "open_peer_id"

        /** Intent extra carrying the group id a group notification tap wants opened. */
        const val EXTRA_OPEN_GROUP = "open_group_id"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent?.getStringExtra(EXTRA_OPEN_PEER)?.let {
            com.tuxunchat.android.util.OpenPeerBus.pending.value = it
        }
        intent?.getStringExtra(EXTRA_OPEN_GROUP)?.let {
            com.tuxunchat.android.util.OpenGroupBus.pending.value = it
        }
        enableEdgeToEdge()
        val app = application as TuxunChatApp
        setContent {
            val dynamicColor by app.settings.dynamicColor.collectAsState(initial = false)
            val vibration by app.settings.vibrationEnabled.collectAsState(initial = true)
            SideEffect { app.haptics.enabled = vibration }
            TuxunChatTheme(dynamicColorEnabled = dynamicColor) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    AppRoot(app)
                }
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(EXTRA_OPEN_PEER)?.let {
            com.tuxunchat.android.util.OpenPeerBus.pending.value = it
        }
        intent.getStringExtra(EXTRA_OPEN_GROUP)?.let {
            com.tuxunchat.android.util.OpenGroupBus.pending.value = it
        }
    }
}

@Composable
private fun AppRoot(app: TuxunChatApp) {
    var gate by remember { mutableStateOf(Gate.Loading) }
    var profile by remember { mutableStateOf<Profile?>(null) }
    var gateError by remember { mutableStateOf<String?>(null) }
    var gateAttempt by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    // C9: the gate must wait until the persisted session has been
    // restored from storage — deciding on hasSession() alone races
    // the async restore and can throw a signed-in user back to the
    // login page on a cold start.
    val sessionStatusState = Backend.client?.auth?.sessionStatus?.collectAsState()
    val sessionStatus = sessionStatusState?.value

    LaunchedEffect(sessionStatus, gateAttempt) {
        if (Backend.client == null) {
            gate = Gate.Auth
            return@LaunchedEffect
        }
        if (sessionStatus is SessionStatus.Initializing) return@LaunchedEffect
        if (!app.auth.hasSession()) {
            gate = Gate.Auth
            return@LaunchedEffect
        }
        when (val lookup = app.auth.currentProfileOutcome()) {
            is ProfileLookup.Found -> {
                val loaded = lookup.profile
                app.bindAccount(loaded.id)
                profile = loaded
                gateError = null
                gate = when {
                    // Session restored on a device without the identity
                    // but with a server backup: recover the key first.
                    // A local key that no longer matches the profile
                    // (C3) goes through the same door.
                    app.auth.recoveryNeeded(loaded) || app.auth.identityMismatch(loaded) ->
                        Gate.Recovery
                    loaded.activated -> Gate.Main
                    else -> Gate.Activation
                }
            }
            // B5: a failed lookup is NOT "signed out" — stay on the
            // loading gate and offer a retry instead of dropping to
            // the login page with a misleading message.
            is ProfileLookup.Failed -> gateError = lookup.message
            ProfileLookup.NotFound -> gate = Gate.Auth
        }
    }

    if (gate == Gate.Loading) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val error = gateError
            if (error == null) {
                CircularProgressIndicator()
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(32.dp)
                ) {
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(onClick = { gateError = null; gateAttempt++ }) {
                        Text("重试")
                    }
                }
            }
        }
        return
    }

    val navController = rememberNavController()

    // A notification tap lands here: once the main UI is up, jump
    // straight into that conversation.
    val pendingPeer by com.tuxunchat.android.util.OpenPeerBus.pending.collectAsState()
    LaunchedEffect(gate, pendingPeer) {
        val peer = pendingPeer
        if (gate == Gate.Main && peer != null) {
            com.tuxunchat.android.util.OpenPeerBus.pending.value = null
            navController.navigate("chat/$peer")
        }
    }

    // Same for a group notification tap: straight into that group.
    val pendingGroup by com.tuxunchat.android.util.OpenGroupBus.pending.collectAsState()
    LaunchedEffect(gate, pendingGroup) {
        val group = pendingGroup
        if (gate == Gate.Main && group != null) {
            com.tuxunchat.android.util.OpenGroupBus.pending.value = null
            navController.navigate("group_chat/$group")
        }
    }

    val start = when (gate) {
        Gate.Main -> "main"
        Gate.Activation -> "activation"
        Gate.Recovery -> "key_recovery"
        else -> "auth"
    }

    fun onSignedIn(signedIn: Profile) {
        // A1: bind every local store/vault to this account before the
        // main UI reads any of them.
        app.bindAccount(signedIn.id)
        profile = signedIn
        val target = if (signedIn.activated) "main" else "activation"
        navController.navigate(target) {
            popUpTo(0) { inclusive = true }
        }
    }

    fun onLogout() {
        scope.launch { app.auth.signOut() }
        // A1: unbind so the next account never sees this one's rows.
        app.bindAccount(null)
        profile = null
        navController.navigate("auth") {
            popUpTo(0) { inclusive = true }
        }
    }

    fun onNeedsRecovery(recover: Profile) {
        app.bindAccount(recover.id)
        profile = recover
        navController.navigate("key_recovery") {
            popUpTo(0) { inclusive = true }
        }
    }

    NavHost(
        navController = navController,
        startDestination = start,
        enterTransition = {
            fadeIn(animationSpec = tween(300)) +
                slideInHorizontally(animationSpec = tween(300)) { it / 4 }
        },
        exitTransition = { fadeOut(animationSpec = tween(300)) },
        popEnterTransition = { fadeIn(animationSpec = tween(300)) },
        popExitTransition = {
            fadeOut(animationSpec = tween(300)) +
                slideOutHorizontally(animationSpec = tween(300)) { it / 4 }
        }
    ) {
        composable("auth") {
            AuthScreen(
                app = app,
                onLoggedIn = ::onSignedIn,
                onRegistered = ::onSignedIn,
                onNeedsRecovery = ::onNeedsRecovery
            )
        }
        composable("key_recovery") {
            val current = profile
            if (current != null) {
                KeyRecoveryScreen(
                    app = app,
                    profile = current,
                    onRecovered = ::onSignedIn,
                    onLogout = ::onLogout
                )
            }
        }
        composable("activation") {
            ActivationScreen(
                app = app,
                profile = profile,
                onActivated = {
                    profile = profile?.copy(activated = true)
                    navController.navigate("main") {
                        popUpTo(0) { inclusive = true }
                    }
                },
                onLogout = ::onLogout
            )
        }
        composable("main") {
            val current = profile
            if (current == null) {
                AuthScreen(
                    app = app,
                    onLoggedIn = ::onSignedIn,
                    onRegistered = ::onSignedIn,
                    onNeedsRecovery = ::onNeedsRecovery
                )
            } else {
                MainScreen(
                    app = app,
                    profile = current,
                    onOpenSearch = { navController.navigate("search") },
                    onOpenAddFriend = { navController.navigate("add_friend") },
                    onOpenScan = { navController.navigate("scan") },
                    onOpenNewFriends = { navController.navigate("new_friends") },
                    onOpenMyQr = { navController.navigate("my_qr") },
                    onOpenMoments = { navController.navigate("moments") },
                    onOpenProfile = { navController.navigate("profile") },
                    onOpenFavorites = { navController.navigate("favorites") },
                    onOpenSettings = { navController.navigate("settings") },
                    onOpenFriendProfile = { navController.navigate("friend_profile/$it") },
                    onOpenChat = { navController.navigate("chat/$it") },
                    onOpenCreateGroup = { navController.navigate("create_group") },
                    onOpenGroups = { navController.navigate("groups") },
                    onOpenGroupChat = { navController.navigate("group_chat/$it") }
                )
            }
        }
        composable("search") {
            val current = profile
            if (current != null) {
                SearchScreen(
                    app = app,
                    profile = current,
                    onOpenFriendProfile = { navController.navigate("friend_profile/$it") },
                    onOpenChat = { navController.navigate("chat/$it") },
                    onBack = { navController.popBackStack() }
                )
            }
        }
        composable("add_friend") {
            val current = profile
            if (current != null) {
                AddFriendScreen(
                    app = app,
                    myProfile = current,
                    onOpenMyQr = { navController.navigate("my_qr") },
                    onOpenNewFriends = { navController.navigate("new_friends") },
                    onOpenFriendProfile = { navController.navigate("friend_profile/$it") },
                    onBack = { navController.popBackStack() }
                )
            }
        }
        composable("scan") {
            val current = profile
            if (current != null) {
                ScanScreen(
                    app = app,
                    myProfile = current,
                    onOpenFriendProfile = { navController.navigate("friend_profile/$it") },
                    onBack = { navController.popBackStack() }
                )
            }
        }
        composable("new_friends") {
            val current = profile
            if (current != null) {
                NewFriendsScreen(
                    app = app,
                    myProfile = current,
                    onOpenFriendProfile = { navController.navigate("friend_profile/$it") },
                    onBack = { navController.popBackStack() }
                )
            }
        }
        composable(
            route = "friend_profile/{userId}",
            arguments = listOf(navArgument("userId") { type = NavType.StringType })
        ) { entry ->
            val current = profile
            val userId = entry.arguments?.getString("userId")
            if (current != null && userId != null) {
                FriendProfileScreen(
                    app = app,
                    myProfile = current,
                    userId = userId,
                    onOpenChat = { navController.navigate("chat/$it") },
                    onBack = { navController.popBackStack() }
                )
            }
        }
        composable(
            route = "chat/{userId}",
            arguments = listOf(navArgument("userId") { type = NavType.StringType })
        ) { entry ->
            val current = profile
            val userId = entry.arguments?.getString("userId")
            if (current != null && userId != null) {
                ChatScreen(
                    app = app,
                    myProfile = current,
                    peerId = userId,
                    onOpenEncryptionInfo = { navController.navigate("encryption_info") },
                    onOpenPeerProfile = { navController.navigate("friend_profile/$userId") },
                    onOpenImage = { navController.navigate("image_viewer") },
                    onOpenVideo = { navController.navigate("video_player") },
                    onOpenForward = { navController.navigate("forward_picker") },
                    onBack = { navController.popBackStack() }
                )
            }
        }
        composable("image_viewer") {
            ImageViewerScreen(onBack = { navController.popBackStack() })
        }
        composable("video_player") {
            com.tuxunchat.android.ui.chats.VideoPlayerScreen(
                onBack = { navController.popBackStack() }
            )
        }
        composable("create_group") {
            val current = profile
            if (current != null) {
                CreateGroupScreen(
                    app = app,
                    myProfile = current,
                    onCreated = { groupId ->
                        navController.navigate("group_chat/$groupId") {
                            popUpTo("create_group") { inclusive = true }
                        }
                    },
                    onBack = { navController.popBackStack() }
                )
            }
        }
        composable("groups") {
            val current = profile
            if (current != null) {
                GroupListScreen(
                    app = app,
                    myProfile = current,
                    onOpenGroupChat = { navController.navigate("group_chat/$it") },
                    onOpenCreateGroup = { navController.navigate("create_group") },
                    onBack = { navController.popBackStack() }
                )
            }
        }
        composable(
            route = "group_chat/{groupId}",
            arguments = listOf(navArgument("groupId") { type = NavType.StringType })
        ) { entry ->
            val current = profile
            val groupId = entry.arguments?.getString("groupId")
            if (current != null && groupId != null) {
                GroupChatScreen(
                    app = app,
                    myProfile = current,
                    groupId = groupId,
                    onOpenManage = { navController.navigate("group_manage/$groupId") },
                    onOpenEncryptionInfo = { navController.navigate("encryption_info") },
                    onOpenImage = { navController.navigate("image_viewer") },
                    onOpenVideo = { navController.navigate("video_player") },
                    onOpenForward = { navController.navigate("forward_picker") },
                    onBack = { navController.popBackStack() }
                )
            }
        }
        composable(
            route = "group_manage/{groupId}",
            arguments = listOf(navArgument("groupId") { type = NavType.StringType })
        ) { entry ->
            val current = profile
            val groupId = entry.arguments?.getString("groupId")
            if (current != null && groupId != null) {
                GroupManageScreen(
                    app = app,
                    myProfile = current,
                    groupId = groupId,
                    onOpenInvite = { navController.navigate("group_invite/$groupId") },
                    onLeftGroup = {
                        if (!navController.popBackStack("main", false)) {
                            navController.navigate("main") {
                                popUpTo(0) { inclusive = true }
                            }
                        }
                    },
                    onBack = { navController.popBackStack() }
                )
            }
        }
        composable(
            route = "group_invite/{groupId}",
            arguments = listOf(navArgument("groupId") { type = NavType.StringType })
        ) { entry ->
            val current = profile
            val groupId = entry.arguments?.getString("groupId")
            if (current != null && groupId != null) {
                GroupInviteScreen(
                    app = app,
                    myProfile = current,
                    groupId = groupId,
                    onDone = { navController.popBackStack() },
                    onBack = { navController.popBackStack() }
                )
            }
        }
        composable("my_qr") {
            val current = profile
            if (current != null) {
                MyQrScreen(
                    app = app,
                    profile = current,
                    onOpenScan = { navController.navigate("scan") },
                    onBack = { navController.popBackStack() }
                )
            }
        }
        composable("moments") {
            val current = profile
            if (current != null) {
                MomentsScreen(
                    app = app,
                    profile = current,
                    onOpenCompose = { navController.navigate("moments_compose") },
                    onOpenImage = { navController.navigate("image_viewer") },
                    onOpenInteractions = { navController.navigate("moments_interactions") },
                    onBack = { navController.popBackStack() }
                )
            }
        }
        composable("moments_compose") {
            val current = profile
            if (current != null) {
                MomentsComposeScreen(
                    app = app,
                    profile = current,
                    onPublished = { navController.popBackStack() },
                    onBack = { navController.popBackStack() }
                )
            }
        }
        composable("profile") {
            val current = profile
            if (current != null) {
                ProfileScreen(
                    app = app,
                    profile = current,
                    onProfileUpdated = { updated -> profile = updated },
                    onBack = { navController.popBackStack() }
                )
            }
        }
        composable("settings") {
            SettingsScreen(
                app = app,
                onOpenFingerprint = { navController.navigate("fingerprint") },
                onOpenBackup = { navController.navigate("backup_key") },
                onOpenEncryptionInfo = { navController.navigate("encryption_info") },
                onOpenChatBackground = { navController.navigate("chat_background") },
                onOpenAbout = { navController.navigate("about") },
                onLogout = ::onLogout,
                onBack = { navController.popBackStack() }
            )
        }
        composable("fingerprint") {
            val current = profile
            if (current != null) {
                FingerprintScreen(
                    app = app,
                    profile = current,
                    onBack = { navController.popBackStack() }
                )
            }
        }
        composable("backup_key") {
            BackupKeyScreen(app = app, onBack = { navController.popBackStack() })
        }
        composable("encryption_info") {
            EncryptionInfoScreen(onBack = { navController.popBackStack() })
        }
        composable("about") {
            AboutScreen(app = app, onBack = { navController.popBackStack() })
        }
        composable("favorites") {
            val current = profile
            if (current != null) {
                FavoritesScreen(
                    app = app,
                    onOpenChat = { navController.navigate("chat/$it") },
                    onOpenGroupChat = { navController.navigate("group_chat/$it") },
                    onOpenImage = { navController.navigate("image_viewer") },
                    onBack = { navController.popBackStack() }
                )
            }
        }
        composable("forward_picker") {
            val current = profile
            if (current != null) {
                ForwardPickerScreen(
                    app = app,
                    myProfile = current,
                    onDone = { navController.popBackStack() },
                    onBack = { navController.popBackStack() }
                )
            }
        }
        composable("moments_interactions") {
            val current = profile
            if (current != null) {
                MomentsInteractionsScreen(
                    app = app,
                    profile = current,
                    onOpenMoment = { momentId ->
                        MomentJumpBus.pending.value = momentId
                        navController.popBackStack()
                    },
                    onBack = { navController.popBackStack() }
                )
            }
        }
        composable("chat_background") {
            ChatBackgroundScreen(
                app = app,
                onBack = { navController.popBackStack() }
            )
        }
    }
}
