package com.tuxunchat.android

import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.activity.ComponentActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.tuxunchat.android.data.Backend
import com.tuxunchat.android.data.MomentJumpBus
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.ProfileLookup
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.data.displayName
import com.tuxunchat.android.ui.auth.ActivationScreen
import com.tuxunchat.android.ui.auth.AuthScreen
import com.tuxunchat.android.ui.auth.KeyRecoveryScreen
import com.tuxunchat.android.ui.call.CallHost
import com.tuxunchat.android.ui.chats.ChatFilesScreen
import com.tuxunchat.android.ui.chats.ChatInfoScreen
import com.tuxunchat.android.ui.chats.ChatScreen
import com.tuxunchat.android.ui.chats.ForwardPickerScreen
import com.tuxunchat.android.ui.chats.GroupChatFilesScreen
import com.tuxunchat.android.ui.chats.ImageViewerScreen
import com.tuxunchat.android.ui.chats.SearchScreen
import com.tuxunchat.android.ui.contacts.AddFriendScreen
import com.tuxunchat.android.ui.contacts.BroadcastScreen
import com.tuxunchat.android.ui.contacts.FriendProfileScreen
import com.tuxunchat.android.ui.contacts.MyQrScreen
import com.tuxunchat.android.ui.contacts.NewFriendsScreen
import com.tuxunchat.android.ui.contacts.ScanScreen
import com.tuxunchat.android.ui.contacts.TagManageScreen
import com.tuxunchat.android.ui.discover.MomentsComposeScreen
import com.tuxunchat.android.ui.discover.MomentsInteractionsScreen
import com.tuxunchat.android.ui.discover.MomentsScreen
import com.tuxunchat.android.ui.groups.CreateGroupScreen
import com.tuxunchat.android.ui.groups.GroupChatScreen
import com.tuxunchat.android.ui.groups.GroupInviteLinkScreen
import com.tuxunchat.android.ui.groups.GroupInviteScreen
import com.tuxunchat.android.ui.groups.GroupJoinScreen
import com.tuxunchat.android.ui.groups.GroupListScreen
import com.tuxunchat.android.ui.groups.GroupManageScreen
import com.tuxunchat.android.ui.main.MainScreen
import com.tuxunchat.android.ui.me.AboutScreen
import com.tuxunchat.android.ui.me.AdminToolsScreen
import com.tuxunchat.android.ui.me.AppLockSettingsScreen
import com.tuxunchat.android.ui.me.AppLockUnlockScreen
import com.tuxunchat.android.ui.me.ChangePasswordScreen
import com.tuxunchat.android.ui.me.ChatBackgroundScreen
import com.tuxunchat.android.ui.me.DeleteAccountScreen
import com.tuxunchat.android.ui.me.EncryptionInfoScreen
import com.tuxunchat.android.ui.me.FavoritesScreen
import com.tuxunchat.android.ui.me.FingerprintScreen
import com.tuxunchat.android.ui.me.InviteCodesScreen
import com.tuxunchat.android.ui.me.ProfileScreen
import com.tuxunchat.android.ui.me.SettingsAccountScreen
import com.tuxunchat.android.ui.me.SettingsGeneralScreen
import com.tuxunchat.android.ui.me.SettingsNotificationsScreen
import com.tuxunchat.android.ui.me.SettingsPrivacyScreen
import com.tuxunchat.android.ui.me.SettingsScreen
import com.tuxunchat.android.ui.me.DataExportDestroyScreen
import com.tuxunchat.android.ui.me.DestroyDueHost
import com.tuxunchat.android.ui.me.SettingsDataScreen
import com.tuxunchat.android.ui.me.SwitchAccountScreen
import com.tuxunchat.android.ui.tcpay.TcpayAppreciatePayScreen
import com.tuxunchat.android.ui.tcpay.TcpayAppreciateQrScreen
import com.tuxunchat.android.ui.tcpay.TcpayAppreciateSettingsScreen
import com.tuxunchat.android.ui.tcpay.TcpayCollectionCreateScreen
import com.tuxunchat.android.ui.tcpay.TcpayCollectionDetailScreen
import com.tuxunchat.android.ui.tcpay.TcpayCosmeticsScreen
import com.tuxunchat.android.ui.tcpay.TcpayPacketDetailScreen
import com.tuxunchat.android.ui.tcpay.TcpayPacketSendScreen
import com.tuxunchat.android.ui.tcpay.TcpayPinMode
import com.tuxunchat.android.ui.tcpay.TcpayPinScreen
import com.tuxunchat.android.ui.tcpay.TcpayReceiveCodeScreen
import com.tuxunchat.android.ui.tcpay.TcpayStatsScreen
import com.tuxunchat.android.ui.tcpay.TcpayTransferScreen
import com.tuxunchat.android.ui.tcpay.TcpayAdminScreen
import com.tuxunchat.android.ui.tcpay.TcpayWalletScreen
import com.tuxunchat.android.ui.theme.TuxunChatTheme
import com.tuxunchat.android.util.CrashGuard
import com.tuxunchat.android.util.StoreRecovery
import com.tuxunchat.android.util.ShortcutBus
import com.tuxunchat.android.util.UiPrefs
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.status.SessionStatus
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.first
import java.util.Locale
import kotlinx.coroutines.launch

private enum class Gate { Loading, Auth, Activation, Recovery, Main }

/** Page-transition motion (§28.6, retuned §67 F8): M3 emphasized easing. */
private val NavMotionEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
private const val NAV_MOTION_MS = 340

/**
 * §67 F8: the pop pair's settle spec. On release the spring
 * animates the remainder — a spring settles with a slight give
 * where the old shared tween's decelerate tail dragged and read
 * as stiffness.
 *
 * §73 F5, stated plainly because §67 got it wrong: the gesture
 * seeking this spec frame-by-frame (predictive back) only
 * exists on Android 14+ (API 34's OnBackAnimationCallback
 * carries gesture progress). On Android 13 the app never sees
 * the drag — the shrinking preview mid-gesture is drawn by the
 * system/ROM window animation, and all the app controls is the
 * settle after the finger lets go. These specs are that settle;
 * on an Android 14+ device the same values are scrubbed by the
 * gesture with no further change needed.
 */
private val NavPopSpring = spring<Float>(
    dampingRatio = 0.90f,
    stiffness = Spring.StiffnessMediumLow
)
private val NavPopSpringOffset = spring<androidx.compose.ui.unit.IntOffset>(
    dampingRatio = 0.90f,
    stiffness = Spring.StiffnessMediumLow
)

// ComponentActivity, deliberately NOT FragmentActivity: the activity
// result registry generates request codes above 0xFFFF by design, and
// FragmentActivity.startActivityForResult rejects those with
// "Can only use lower 16 bits for requestCode" (real-device crash on
// v2.0.1, fixed in v2.0.2). Biometric unlock uses the framework
// BiometricPrompt, which needs no FragmentActivity.
class MainActivity : ComponentActivity() {

    companion object {
        /** Intent extra carrying the peer id a notification tap wants opened. */
        const val EXTRA_OPEN_PEER = "open_peer_id"

        /** Intent extra carrying the group id a group notification tap wants opened. */
        const val EXTRA_OPEN_GROUP = "open_group_id"

        /** Intent extra from launcher shortcuts (§18.13). */
        const val EXTRA_SHORTCUT = "tuxunchat_shortcut"

        /** Intent extra: jump to this message inside the opened conversation (§59.10). */
        const val EXTRA_JUMP_MESSAGE = "jump_message_id"

        /** Intent extra: open the moments page (interaction notifications, §59.5). */
        const val EXTRA_OPEN_MOMENTS = "open_moments"

        /** Intent extra: open the music player for this owner (§87.5, notification tap). */
        const val EXTRA_OPEN_MUSIC_OWNER = "open_music_owner"

        /** Intent extra carrying the caller id a call push wants rung (§119, FCM). */
        const val EXTRA_OPEN_CALL = "open_call_id"

        /** Intent extra: the pushed call is video (§119, FCM). */
        const val EXTRA_OPEN_CALL_VIDEO = "open_call_video"
    }

    /** Appearance choice (§18.1); kept live by [darkModeListener]. */
    private var darkMode by mutableStateOf(UiPrefs.DARK_SYSTEM)

    /**
     * §73 F1: SharedPreferences holds only a weak reference to
     * its change listeners — this field is what keeps the
     * dark-mode live link alive for the activity's lifetime.
     */
    private var darkModeListener:
        android.content.SharedPreferences.OnSharedPreferenceChangeListener? = null

    /**
     * Language + font scale (§17.4) must be in place before the
     * first frame: wrap the base context with the stored locale and
     * font scale, exactly like the settings page promises.
     */
    override fun attachBaseContext(newBase: Context) {
        val language = UiPrefs.language(newBase)
        val locale = UiPrefs.localeFor(language)
        Locale.setDefault(locale)
        val config = Configuration(newBase.resources.configuration)
        config.setLocale(locale)
        config.fontScale = UiPrefs.fontScale(newBase)
        super.attachBaseContext(newBase.createConfigurationContext(config))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        darkMode = UiPrefs.getDarkMode(this)
        // §73 F1: the settings page writes the choice to
        // SharedPreferences; without this listener nothing in the
        // foreground ever re-read it, so the theme only changed
        // after a background→foreground round trip (the onResume
        // re-read below stays as a backstop).
        if (darkModeListener == null) {
            val listener = UiPrefs.darkModeListener { mode -> darkMode = mode }
            darkModeListener = listener
            UiPrefs.registerDarkModeListener(this, listener)
        }
        handleIntentExtras(intent)
        enableEdgeToEdge()
        val app = application as TuxunChatApp
        // §31.3.4: enforce the media-cache ceiling once per cold start
        // (and on throttled foregrounding since §74.1 F3 — trimCaches).
        lifecycleScope.launch { trimCaches(app) }
        setContent {
            val dynamicColor by app.settings.dynamicColor.collectAsState(initial = false)
            val vibration by app.settings.vibrationEnabled.collectAsState(initial = true)
            val hideInRecents by app.settings.hideInRecents.collectAsState(initial = false)
            // §73 F2: both effect values are read HERE, in the
            // composition body, on purpose. A state read that only
            // happens inside a SideEffect lambda subscribes
            // nothing — SideEffect is not a snapshot observation
            // scope — so when the value flipped, no recomposition
            // was scheduled and the effect never re-ran. That is
            // exactly how the temp room's screenshot protection
            // stayed off for a whole visit (the hold flipped,
            // nobody recomposed, the flag kept its old value),
            // and the vibration switch had the same latent shape.
            val vibrationNow = vibration
            SideEffect { app.haptics.enabled = vibrationNow }
            // §31.3.3: hide chats from the recents screen and
            // screenshots while the privacy switch is on.
            // §60 F3: this is the ONLY writer of FLAG_SECURE —
            // screens that need it (the temp room) hold it through
            // SecureWindowFlag instead of touching the window.
            val secureHeld by com.tuxunchat.android.util.SecureWindowFlag.held
                .collectAsState()
            val secureNow = hideInRecents || secureHeld
            SideEffect {
                if (secureNow) {
                    window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(
                        android.view.WindowManager.LayoutParams.FLAG_SECURE
                    )
                }
            }
            // §141.1 F1: the status-bar / navigation-bar icon
            // contrast must follow the APP's appearance choice, not
            // the phone's. enableEdgeToEdge() picks its icon style
            // from the system night mode (SystemBarStyle.auto reads
            // uiMode), and this app forces dark/light purely in
            // Compose — with the phone in light mode and the app
            // forced dark, the icons were dark on a dark top bar
            // (invisible), and the other way round for forced
            // light on a dark phone. Resolve the same way the
            // theme does and drive the insets controller from it;
            // the SideEffect re-runs on every recomposition, so a
            // settings tap or a system night-mode flip re-applies.
            val darkNow = when (darkMode) {
                UiPrefs.DARK_LIGHT -> false
                UiPrefs.DARK_DARK -> true
                else -> isSystemInDarkTheme()
            }
            SideEffect {
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.isAppearanceLightStatusBars = !darkNow
                controller.isAppearanceLightNavigationBars = !darkNow
            }
            TuxunChatTheme(dynamicColorEnabled = dynamicColor, darkMode = darkMode) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    AppRoot(app)
                }
            }
        }
    }

    /** Last cache-trim run (wall clock); §74.1 F3 throttle stamp. */
    private var lastCacheTrimMs = 0L

    /**
     * The cold-start cache pass (§31.3.4 + audit P6/P7 + §52 F1),
     * factored out so onResume can repeat it: the audit found the
     * user's cache limit was only ever enforced here at cold
     * start and at the moment of selection, so a long-lived
     * process could grow past its own setting indefinitely.
     */
    private suspend fun trimCaches(app: TuxunChatApp) {
        lastCacheTrimMs = System.currentTimeMillis()
        val limit = runCatching { app.settings.cacheLimitMb.first() }
            .getOrDefault(0)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val imgCache = java.io.File(filesDir, "imgcache")
            if (limit > 0) {
                com.tuxunchat.android.util.CacheTrimLogic.trimDirs(
                    listOf(
                        imgCache,
                        java.io.File(filesDir, "mediacache")
                    ),
                    limit
                )
            }
            // Audit P6: the sealed image cache also gets a hard
            // safety ceiling even when the user never picked a
            // limit (0 used to mean "grow forever"). Its files
            // are re-downloadable ciphertext, trimmed oldest
            // first; the media cache stays user-limit-only.
            com.tuxunchat.android.util.CacheTrimLogic.trimDirs(
                listOf(imgCache),
                if (limit > 0) {
                    minOf(limit, com.tuxunchat.android.util.CacheTrimLogic.HARD_CEILING_MB)
                } else {
                    com.tuxunchat.android.util.CacheTrimLogic.HARD_CEILING_MB
                }
            )
            // Audit P7: sweep any video-playback temp files a
            // killed process left behind.
            runCatching {
                java.io.File(cacheDir, "videoplay").deleteRecursively()
            }
            // §52 F1: the data-management export builds a
            // plaintext zip (decrypted records) as a cache temp
            // file and deletes it after the copy — unless the
            // process died in between. Sweep any leftovers so
            // decrypted records never linger in the cache.
            runCatching {
                cacheDir.listFiles()?.forEach { file ->
                    if (file.isFile &&
                        file.name.startsWith("wipe-export-") &&
                        file.name.endsWith(".zip")
                    ) {
                        file.delete()
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        darkMode = UiPrefs.getDarkMode(this)
        // §74.1 F3: re-enforce the cache ceiling on foregrounding,
        // throttled to roughly half an hour — the setting used to
        // be honoured only at cold start and at selection time.
        if (System.currentTimeMillis() - lastCacheTrimMs > 30 * 60 * 1000L) {
            val app = application as TuxunChatApp
            lifecycleScope.launch { trimCaches(app) }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntentExtras(intent)
    }

    private fun handleIntentExtras(intent: android.content.Intent?) {
        // §52 F2: this activity is exported, so the extras are
        // external input — only plausible id shapes reach the
        // navigation buses; anything else is dropped silently.
        intent?.getStringExtra(EXTRA_OPEN_PEER)?.let {
            if (com.tuxunchat.android.util.IntentIds.isPlausibleId(it)) {
                com.tuxunchat.android.util.OpenPeerBus.pending.value = it
            }
        }
        intent?.getStringExtra(EXTRA_OPEN_GROUP)?.let {
            if (com.tuxunchat.android.util.IntentIds.isPlausibleId(it)) {
                com.tuxunchat.android.util.OpenGroupBus.pending.value = it
            }
        }
        intent?.getStringExtra(EXTRA_SHORTCUT)?.let {
            ShortcutBus.pending.value = it
        }
        // §59.10: a fired reminder carries both the conversation
        // (handled above) and the message to land on.
        val jumpMessage = intent?.getStringExtra(EXTRA_JUMP_MESSAGE)
        if (jumpMessage != null &&
            com.tuxunchat.android.util.IntentIds.isPlausibleId(jumpMessage)
        ) {
            val group = intent.getStringExtra(EXTRA_OPEN_GROUP)
            val peer = intent.getStringExtra(EXTRA_OPEN_PEER)
            when {
                group != null &&
                    com.tuxunchat.android.util.IntentIds.isPlausibleId(group) ->
                    com.tuxunchat.android.data.ChatJumpBus.request(true, group, jumpMessage)
                peer != null &&
                    com.tuxunchat.android.util.IntentIds.isPlausibleId(peer) ->
                    com.tuxunchat.android.data.ChatJumpBus.request(false, peer, jumpMessage)
            }
        }
        // §59.5: interaction notifications land on moments or on
        // the interacting friend's profile.
        if (intent?.getBooleanExtra(EXTRA_OPEN_MOMENTS, false) == true) {
            com.tuxunchat.android.util.OpenMomentsBus.pending.value = true
        }
        if (intent?.getBooleanExtra(
                com.tuxunchat.android.util.InteractionNotifier.EXTRA_OPEN_REQUESTS, false
            ) == true
        ) {
            com.tuxunchat.android.util.OpenRequestsBus.pending.value = true
        }
        if (intent?.getBooleanExtra(
                com.tuxunchat.android.util.InteractionNotifier.EXTRA_OPEN_STATUS, false
            ) == true
        ) {
            com.tuxunchat.android.util.OpenStatusBus.pending.value = true
        }
        // §87.5: a music notification tap opens that owner's player.
        intent?.getStringExtra(EXTRA_OPEN_MUSIC_OWNER)?.let {
            if (com.tuxunchat.android.util.IntentIds.isPlausibleId(it)) {
                com.tuxunchat.android.util.OpenMusicBus.pending.value = it
            }
        }
        // §119: a call push carries the caller — ring it once the
        // main gate is up (the offer itself arrives over Realtime).
        intent?.getStringExtra(EXTRA_OPEN_CALL)?.let {
            if (com.tuxunchat.android.util.IntentIds.isPlausibleId(it)) {
                com.tuxunchat.android.util.OpenCallBus.pending.value =
                    com.tuxunchat.android.util.OpenCallBus.Call(
                        it,
                        intent.getBooleanExtra(EXTRA_OPEN_CALL_VIDEO, false)
                    )
            }
        }
        // §59.11 addendum: a friend-code VIEW link from a scanner
        // app. The URI is external input — QrContent's dual-shape
        // parse is the gate; anything else is dropped silently.
        intent?.data?.toString()?.let { uri ->
            com.tuxunchat.android.util.QrContent.parseIdentifier(uri)?.let {
                com.tuxunchat.android.util.OpenFriendCodeBus.pending.value = it
            }
            // §85.4: a TCPay receive-code VIEW link — same gate,
            // the tcpay parser only accepts its own path.
            // §121.8: the fixed-amount code is parsed first —
            // the plain parser rejects the ":amount" suffix, so
            // without this branch a fixed code would be dropped.
            com.tuxunchat.android.util.TcpayQrContent.parseFixed(uri)?.let {
                com.tuxunchat.android.util.OpenTcpayFixedCodeBus.pending.value = it
            } ?: com.tuxunchat.android.util.TcpayQrContent.parseIdentifier(uri)?.let {
                com.tuxunchat.android.util.OpenTcpayCodeBus.pending.value = it
            }
            // §121.18: an appreciation-code VIEW link — its own
            // prefix, its own parser.
            com.tuxunchat.android.util.AppreciateQrContent.parseUserId(uri)?.let {
                com.tuxunchat.android.util.OpenAppreciateCodeBus.pending.value = it
            }
            // §92.5: a group-invite VIEW link — same gate, the
            // group parser only accepts its own path.
            com.tuxunchat.android.util.GroupInviteQrContent.parseToken(uri)?.let {
                com.tuxunchat.android.util.OpenGroupInviteBus.pending.value = it
            }
            // §167.5: an order-code VIEW link — same gate, the
            // order parser only accepts its own path (or a bare
            // 32-char code, which a VIEW URI never is).
            com.tuxunchat.android.util.OrderCodeContent.parseCode(uri)?.let {
                com.tuxunchat.android.util.OpenOrderPayBus.pending.value = it
            }
            // §170.3: a TXBot pairing VIEW link — same gate, the
            // txbot parser only accepts its own exact shape. The
            // one-time code rides the in-memory bus; an external
            // link can only reach the confirmation page, never
            // skip the confirmation.
            com.tuxunchat.android.util.TxBotQrContent.parse(uri)?.let {
                com.tuxunchat.android.util.OpenTxBotPairBus.pending.value = it
            }
        }
        // §59.24: a video link shared INTO the app (ACTION_SEND).
        // The text is external input — VideoLinkLogic's batch
        // parse is the gate; nothing recognised means nothing
        // happens. §138.3 F1/F2: the old shape deduped by a
        // process-lifetime set of text hash codes and overwrote
        // the pending batch — a repeat share of the same link was
        // silently swallowed, and a second batch shared while the
        // first was still unconsumed clobbered it. The pending
        // batch now merges (append + dedupe by (platform,
        // videoId), ShareIntakeLogic): a re-delivered intent
        // merges into an identical list (StateFlow does not
        // re-emit an equal value), a genuine repeat share files
        // once through the idempotent repository (§69 F11), and
        // two different batches accumulate.
        if (intent?.action == android.content.Intent.ACTION_SEND &&
            intent.type?.startsWith("text/") == true
        ) {
            val sharedText = intent.getStringExtra(
                android.content.Intent.EXTRA_TEXT
            )
            if (!sharedText.isNullOrBlank()) {
                val batch =
                    com.tuxunchat.android.util.VideoLinkLogic.extractBatch(sharedText)
                if (batch.supported.isNotEmpty()) {
                    com.tuxunchat.android.util.SharedVideoBus.pending.value =
                        com.tuxunchat.android.util.ShareIntakeLogic.mergeBatches(
                            com.tuxunchat.android.util.SharedVideoBus.pending.value,
                            batch.supported
                        )
                } else {
                    // §69 F10: the user explicitly chose this
                    // app as the share target — "nothing
                    // recognised" must still answer, in the
                    // same words the in-app paste dialog uses,
                    // instead of silently swallowing the share.
                    val message = if (batch.unsupportedCount > 0) {
                        com.tuxunchat.android.util.Str.get(
                            R.string.videos_unsupported_platform
                        )
                    } else {
                        com.tuxunchat.android.util.Str.get(
                            R.string.videos_invalid_link
                        )
                    }
                    if (message.isNotEmpty()) {
                        android.widget.Toast.makeText(
                            this, message, android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }
    }
}

/**
 * Pops back to an already-stacked conversation destination,
 * matched by its route PATTERN plus argument (§74.2 P1).
 *
 * The history-locate handlers used to pop with the CONCRETE
 * route string (the conversation's own path) — but the string
 * pop matches against the registered destination route, which
 * is the pattern ("chat/{userId}"), so the pop never matched,
 * returned false, and the fallback navigate() stacked a SECOND
 * copy of the chat (back from the located message then landed
 * on the history page instead of leaving the chat). The pop
 * itself goes by pattern; the argument check on the topmost
 * matching entry keeps it from landing on a DIFFERENT
 * conversation that happens to share the pattern.
 */
private fun androidx.navigation.NavController.popToConversation(
    pattern: String,
    argKey: String,
    argValue: String
): Boolean {
    val topMatch = currentBackStack.value.lastOrNull {
        it.destination.route == pattern
    } ?: return false
    if (topMatch.arguments?.getString(argKey) != argValue) return false
    return popBackStack(pattern, false)
}

@Composable
private fun AppRoot(app: TuxunChatApp) {
    var gate by remember { mutableStateOf(Gate.Loading) }
    var profile by remember { mutableStateOf<Profile?>(null) }
    var gateError by remember { mutableStateOf<String?>(null) }
    var gateAttempt by remember { mutableIntStateOf(0) }
    // §21.6 escape hatch on the gate failure screen: the other
    // accounts remembered on this device, loaded when an error lands.
    var gateAccounts by remember {
        mutableStateOf<List<com.tuxunchat.android.data.SavedAccount>>(emptyList())
    }
    var gateSwitching by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(gateError) {
        if (gateError != null) {
            gateAccounts = app.auth.savedAccountsSnapshot()
        }
    }

    // ---- site-config blocks (§30.6): a deactivated account,
    // maintenance mode and the force-update floor stand in front
    // of the whole navigation graph. Recomputed whenever the
    // active profile changes (cold start, sign-in, account
    // switch) and when the block screen's retry bumps the attempt.
    var block by remember {
        mutableStateOf(com.tuxunchat.android.data.SiteConfigLogic.Block.NONE)
    }
    var blockConfig by remember {
        mutableStateOf(com.tuxunchat.android.data.SiteConfig.DEFAULT)
    }
    var blockAttempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(profile?.id, blockAttempt) {
        val current = profile ?: return@LaunchedEffect
        val config = app.siteConfig.refresh()
        blockConfig = config
        // The admin check only matters under maintenance: a
        // confirmed non-admin is blocked, the admin passes, and a
        // failed check passes too (never lock the admin out of his
        // own app over a flaky network — audit U4).
        val admin = if (config.maintenance) {
            app.admin.adminCheck()
        } else {
            com.tuxunchat.android.data.AdminCheck.Failed(
                com.tuxunchat.android.data.AdminFailureKind.UNKNOWN
            )
        }
        block = com.tuxunchat.android.data.SiteConfigLogic.blockFor(
            deactivated = current.deactivated,
            config = config,
            admin = admin,
            currentVersion = BuildConfig.VERSION_NAME
        )
    }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    // §65 F2: every sign-out path ends here, on the auth gate —
    // the video player's web residue (cookies are refused at
    // the player, DOM storage is wiped with each player) gets a
    // final sweep so nothing web-shaped follows the next
    // account into the app.
    LaunchedEffect(gate) {
        if (gate == Gate.Auth) {
            com.tuxunchat.android.util.PlayerDataCleaner.clear(context)
        }
    }

    // ---- app lock (§18.2): locked over the main UI until unlocked ----
    var locked by remember { mutableStateOf(false) }
    var backgroundMs by remember { mutableStateOf<Long?>(null) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP ->
                    backgroundMs = System.currentTimeMillis()
                Lifecycle.Event.ON_START -> {
                    // §174.4: foreground return flushes the outbox
                    // and stamps read for the still-open chat (the
                    // background gate withheld it while away).
                    app.chat.startSync()
                    app.chat.openPeerId?.let { peer ->
                        scope.launch { app.chat.markRead(peer) }
                    }
                    if (app.appLock.shouldRelockNow(
                            backgroundMs, System.currentTimeMillis()
                        )
                    ) {
                        locked = true
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(gate) {
        if (gate == Gate.Main && app.appLock.isEnabled()) locked = true
    }

    // ---- last-crash notice (§17.1, §27.4): a record is shown at
    // most once, ever — the shown fingerprint is persisted at
    // display time, so restarts, account switches and re-logins
    // never re-show the same record; a fresh crash (new timestamp)
    // shows once as before. Never a mask.
    var crashNote by remember { mutableStateOf<String?>(null) }
    var crashShown by remember { mutableStateOf(false) }
    LaunchedEffect(gate) {
        if (gate == Gate.Main && !crashShown) {
            crashShown = true
            val record = CrashGuard.peek(context)
            if (CrashGuard.shouldShowNotice(
                    record, CrashGuard.shownFingerprint(context)
                )
            ) {
                record?.let {
                    CrashGuard.markNoticeShown(context, it)
                    crashNote = it
                }
            }
        }
    }

    // ---- store-recovery notice (§51 F2): when a local store
    // found its file damaged and recovered, say so once, in plain
    // language, with the affected areas listed. The pending set is
    // persisted and cleared at display time, so the same recovery
    // is never announced twice; like the crash notice, never a mask.
    var recoveryNote by remember { mutableStateOf<Set<String>>(emptySet()) }
    var recoveryShown by remember { mutableStateOf(false) }
    LaunchedEffect(gate) {
        if (gate == Gate.Main && !recoveryShown) {
            recoveryShown = true
            val pending = StoreRecovery.pending(context)
            if (pending.isNotEmpty()) {
                StoreRecovery.clear(context)
                recoveryNote = pending
            }
        }
    }

    // C9: the gate must wait until the persisted session has been
    // restored from storage — deciding on hasSession() alone races
    // the async restore and can throw a signed-in user back to the
    // login page on a cold start.
    val sessionStatusState = Backend.client?.auth?.sessionStatus?.collectAsState()
    val sessionStatus = sessionStatusState?.value

    // §59.21: while the main UI is up on a cached profile with
    // no live session (offline grace), keep retrying the gate in
    // the background — when the network returns, the normal pass
    // refreshes the profile and the snapshot by itself.
    LaunchedEffect(gate) {
        while (gate == Gate.Main && !app.auth.hasSession()) {
            kotlinx.coroutines.delay(20_000)
            if (gate == Gate.Main && !app.auth.hasSession()) gateAttempt++
        }
    }

    LaunchedEffect(sessionStatus, gateAttempt) {
        if (Backend.client == null) {
            gate = Gate.Auth
            return@LaunchedEffect
        }
        if (sessionStatus is SessionStatus.Initializing) return@LaunchedEffect
        if (!app.auth.hasSession()) {
            // §59.21 fix 4: the SDK's own restore came up empty —
            // that is NOT yet "signed out". Try the most recent
            // saved account's snapshot once; only a server
            // rejection may conclude "expired" here.
            val entry = app.auth.savedAccountsSnapshot().firstOrNull()
            if (entry == null || entry.expired) {
                gate = Gate.Auth
                return@LaunchedEffect
            }
            when (app.auth.tryImportSavedSession(entry)) {
                com.tuxunchat.android.data.AuthRepository.SnapshotImportOutcome.OK ->
                    Unit // fall through to the profile lookup below
                com.tuxunchat.android.data.AuthRepository.SnapshotImportOutcome.REJECTED -> {
                    gate = Gate.Auth
                    return@LaunchedEffect
                }
                com.tuxunchat.android.data.AuthRepository.SnapshotImportOutcome.NO_SESSION -> {
                    gate = Gate.Auth
                    return@LaunchedEffect
                }
                com.tuxunchat.android.data.AuthRepository.SnapshotImportOutcome.NETWORK,
                com.tuxunchat.android.data.AuthRepository.SnapshotImportOutcome.UNKNOWN -> {
                    // Offline grace (§59.21/§59.20): a cached
                    // profile enters the main UI right away and
                    // the retry loop above keeps working on the
                    // session; without a cache, the gate failure
                    // screen (account list + retry) is the landing.
                    val cached = app.auth.cachedProfile(entry.uid)
                    if (cached != null) {
                        app.bindAccount(cached.id)
                        profile = cached
                        gateError = null
                        gate = when {
                            app.auth.recoveryNeeded(cached) ||
                                app.auth.identityMismatch(cached) -> Gate.Recovery
                            cached.activated -> Gate.Main
                            else -> Gate.Activation
                        }
                    } else {
                        gateError = context.getString(
                            com.tuxunchat.android.R.string.auth_switch_network_failed
                        )
                    }
                    return@LaunchedEffect
                }
            }
            if (!app.auth.hasSession()) {
                gate = Gate.Auth
                return@LaunchedEffect
            }
        }
        when (val lookup = app.auth.currentProfileOutcome()) {
            is ProfileLookup.Found -> {
                val loaded = lookup.profile
                app.bindAccount(loaded.id)
                // Multi-account registry (§17.2): keep this device's
                // account list fresh on every gate pass.
                app.auth.rememberAccount(loaded)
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
            // the login page with a misleading message. §59.21: if
            // this device holds a cached profile for the session's
            // account, the main UI opens on it right away and the
            // background retry keeps refreshing.
            is ProfileLookup.Failed -> {
                val uid = Backend.client?.auth?.currentUserOrNull()?.id
                val cached = uid?.let { app.auth.cachedProfile(it) }
                if (cached != null && gate != Gate.Main) {
                    app.bindAccount(cached.id)
                    profile = cached
                    gateError = null
                    gate = when {
                        app.auth.recoveryNeeded(cached) ||
                            app.auth.identityMismatch(cached) -> Gate.Recovery
                        cached.activated -> Gate.Main
                        else -> Gate.Activation
                    }
                } else if (gate != Gate.Main) {
                    gateError = lookup.message
                }
            }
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
                    modifier = Modifier
                        // Audit U5 (§32.5): with several remembered
                        // accounts this column grows past a small
                        // screen; it must scroll so the retry and
                        // sign-out buttons stay reachable.
                        .verticalScroll(rememberScrollState())
                        .padding(32.dp)
                ) {
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(onClick = { gateError = null; gateAttempt++ }) {
                        Text(stringResource(R.string.retry))
                    }
                    // §21.6: nobody stays trapped on this screen —
                    // switch to another remembered account, or sign
                    // out back to the login page.
                    val currentUid =
                        Backend.client?.auth?.currentUserOrNull()?.id
                    val others = gateAccounts.filter {
                        it.uid != currentUid && !it.expired
                    }
                    if (others.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(24.dp))
                        Text(
                            text = stringResource(R.string.gate_or_switch),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        others.forEach { account ->
                            Spacer(modifier = Modifier.height(10.dp))
                            androidx.compose.material3.OutlinedButton(
                                enabled = gateSwitching == null,
                                onClick = {
                                    gateSwitching = account.uid
                                    scope.launch {
                                        when (val result =
                                            app.auth.switchToAccount(account.uid)) {
                                            is com.tuxunchat.android.data
                                                .SwitchResult.Ok -> {
                                                gateSwitching = null
                                                gateError = null
                                                gateAttempt++
                                            }
                                            is com.tuxunchat.android.data
                                                .SwitchResult.Failed -> {
                                                gateSwitching = null
                                                gateError = result.message
                                            }
                                        }
                                    }
                                }
                            ) {
                                Text(
                                    stringResource(
                                        R.string.gate_switch_to,
                                        account.displayName
                                            .ifBlank { account.username }
                                    )
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    androidx.compose.material3.TextButton(
                        onClick = {
                            scope.launch {
                                app.auth.signOut()
                                gate = Gate.Auth
                            }
                        }
                    ) {
                        Text(stringResource(R.string.settings_logout))
                    }
                }
            }
        }
        return
    }

    if (locked && gate == Gate.Main) {
        AppLockUnlockScreen(app = app, onUnlocked = { locked = false })
        return
    }

    // §30.6: the site-config block covers everything below it,
    // navigation included, until a retry re-derives "no block".
    if (block != com.tuxunchat.android.data.SiteConfigLogic.Block.NONE &&
        profile != null
    ) {
        com.tuxunchat.android.ui.BlockScreen(
            block = block,
            config = blockConfig,
            onRetry = { blockAttempt++ },
            onLogout = {
                scope.launch { app.auth.signOut() }
                app.bindAccount(null)
                profile = null
                block = com.tuxunchat.android.data.SiteConfigLogic.Block.NONE
                gate = Gate.Auth
            }
        )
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

    // §87.5: a music notification tap opens that owner's player.
    val pendingMusicOwner by com.tuxunchat.android.util.OpenMusicBus.pending.collectAsState()
    LaunchedEffect(gate, pendingMusicOwner) {
        val owner = pendingMusicOwner
        if (gate == Gate.Main && owner != null) {
            com.tuxunchat.android.util.OpenMusicBus.pending.value = null
            navController.navigate("music_player/$owner")
        }
    }

    // Launcher shortcuts (§18.13).
    val pendingShortcut by ShortcutBus.pending.collectAsState()
    LaunchedEffect(gate, pendingShortcut, profile?.id) {
        val shortcut = pendingShortcut
        if (gate == Gate.Main && shortcut != null) {
            ShortcutBus.pending.value = null
            when (shortcut) {
                "scan" -> navController.navigate("scan")
                "my_qr" -> navController.navigate("my_qr")
                "self_chat" -> profile?.id?.let {
                    navController.navigate("chat/$it")
                }
            }
        }
    }

    // ---- calls (§18.16): listen while signed in, land call logs ----
    val callState by app.callController.state.collectAsState()
    var callPeerProfiles by remember {
        mutableStateOf<Map<String, Profile>>(emptyMap())
    }
    LaunchedEffect(gate, profile?.id) {
        if (gate == Gate.Main && profile != null) {
            app.callController.startListening()
        }
    }
    // §119: a call push rings once the main gate is up — the
    // controller asks the caller for a fresh offer, so the ring
    // does not need the invite that died with the old process.
    // Stale pushes (older than the ring window) are dropped.
    val pendingCall by com.tuxunchat.android.util.OpenCallBus.pending.collectAsState()
    LaunchedEffect(gate, pendingCall, profile?.id) {
        val call = pendingCall
        if (gate == Gate.Main && call != null && profile != null) {
            com.tuxunchat.android.util.OpenCallBus.pending.value = null
            if (call.isFresh()) {
                com.tuxunchat.android.util.IncomingCallNotifier(context).cancel()
                app.callController.ringFromPush(call.peerId, call.video)
            }
        }
    }
    DisposableEffect(gate, profile?.id) {
        onDispose {
            if (gate != Gate.Main) app.callController.stopListening()
        }
    }
    LaunchedEffect(gate) {
        if (gate == Gate.Main) {
            app.callController.callLogEvents.collect { event ->
                app.chat.sendCallog(event.peerId, event.kind, event.durationSec)
            }
        }
    }
    // §79: share-session facts become the conversation's share
    // rows — "started" writes sharebegin, either terminal outcome
    // writes shareend (the controller guarantees the sharer side
    // emits each exactly once).
    LaunchedEffect(gate) {
        if (gate == Gate.Main) {
            app.callController.shareSessionEvents.collect { event ->
                when (event.outcome) {
                    "started" -> app.chat.sendShareBegin(
                        event.peerId, event.requestId
                    )
                    else -> app.chat.sendShareEnd(
                        event.peerId, event.requestId
                    )
                }
            }
        }
    }
    val callPeerId = when (val state = callState) {
        is com.tuxunchat.android.data.CallState.Outgoing -> state.peerId
        is com.tuxunchat.android.data.CallState.Incoming -> state.peerId
        is com.tuxunchat.android.data.CallState.InCall -> state.peerId
        else -> null
    }
    LaunchedEffect(callPeerId) {
        val peerId = callPeerId ?: return@LaunchedEffect
        if (peerId !in callPeerProfiles) {
            val outcome = app.friends.profileById(peerId)
            if (outcome is RepoOutcome.Ok) {
                outcome.value?.let { loadedProfile ->
                    callPeerProfiles = callPeerProfiles +
                        (peerId to app.displayProfile(loadedProfile))
                }
            }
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
        app.auth.rememberAccount(signedIn)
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
        locked = false
        block = com.tuxunchat.android.data.SiteConfigLogic.Block.NONE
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

    Box(modifier = Modifier.fillMaxSize()) {
        NavHost(
            navController = navController,
            startDestination = start,
            // §28.6: ONE paired push/pop parallax for the whole graph,
            // retuned in §67 F8 and §73 F5. What made the old set
            // feel stiff: both pages cross-faded at full amplitude
            // for the whole 300 ms (a smear, not layers), nothing
            // ever scaled, and the pop settle rode the same
            // decelerate tween whose long tail dragged after the
            // finger let go. Now: forward — the new page slides
            // the full width over a 30% parallax of the old, its
            // fade finishes in the first 160 ms so the page reads
            // solid early, and the old page only dims to 0.88 (a
            // scrim over the exposed parallax strip, not a vanish).
            // Back — the page underneath returns from the same
            // 30% / 0.88 state while scaling 0.96→1, and the
            // leaving page slides out while scaling to 0.90, both
            // pop legs on the spring spec. §73 F5 enlarged the
            // shrink (0.93→0.90) and softened the spring
            // (0.86→0.90 damping) because on Android 13 this
            // release settle is the ONLY part of the back motion
            // the app owns — mid-gesture, the shrinking preview is
            // the ROM's own window animation (see the NavPopSpring
            // note); the old 0.93 settle was small enough to read
            // as "nothing changed". The scaled page's edges reveal
            // the theme background, which reads as a floating
            // sheet; the transition DSL has no per-destination
            // clip, so literal corner rounding is approximated
            // this way (§67 F8 card). The manifest enables
            // OnBackInvokedCallback; on Android 14+ navigation-
            // compose additionally scrubs these specs by gesture
            // progress.
            enterTransition = {
                slideInHorizontally(
                    animationSpec = tween(NAV_MOTION_MS, easing = NavMotionEasing)
                ) { it } +
                    fadeIn(animationSpec = tween(160, easing = NavMotionEasing))
            },
            exitTransition = {
                slideOutHorizontally(
                    animationSpec = tween(NAV_MOTION_MS, easing = NavMotionEasing)
                ) { -(it * 0.3f).toInt() } +
                    fadeOut(
                        animationSpec = tween(NAV_MOTION_MS, easing = NavMotionEasing),
                        targetAlpha = 0.88f
                    )
            },
            popEnterTransition = {
                slideInHorizontally(
                    animationSpec = tween(NAV_MOTION_MS, easing = NavMotionEasing)
                ) { -(it * 0.3f).toInt() } +
                    fadeIn(
                        animationSpec = tween(NAV_MOTION_MS, easing = NavMotionEasing),
                        initialAlpha = 0.88f
                    ) +
                    androidx.compose.animation.scaleIn(
                        animationSpec = tween(NAV_MOTION_MS, easing = NavMotionEasing),
                        initialScale = 0.96f
                    )
            },
            popExitTransition = {
                slideOutHorizontally(
                    animationSpec = NavPopSpringOffset
                ) { it } +
                    scaleOut(
                        animationSpec = NavPopSpring,
                        targetScale = 0.90f
                    ) +
                    fadeOut(animationSpec = tween(200, easing = NavMotionEasing))
            }
        ) {
            composable(
                // §28.5: optional args let the switch-account page hand an
                // expired account straight to the login form (username
                // prefilled, expired notice shown). Plain "auth" from the
                // gate / add-account keeps the defaults.
                route = "auth?username={username}&expired={expired}",
                arguments = listOf(
                    navArgument("username") {
                        type = NavType.StringType
                        defaultValue = ""
                    },
                    navArgument("expired") {
                        type = NavType.BoolType
                        defaultValue = false
                    }
                )
            ) { entry ->
                AuthScreen(
                    app = app,
                    prefillUsername = entry.arguments?.getString("username").orEmpty(),
                    expiredNotice = entry.arguments?.getBoolean("expired") == true,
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
                } else {
                    // §74.2 P2: the gate can route here a beat
                    // before the profile state lands — a bare
                    // blank read as a hang. Show the loading
                    // state instead of nothing.
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        androidx.compose.material3.CircularProgressIndicator()
                    }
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
                        onOpenStatusFeed = { navController.navigate("status_feed") },
                        onOpenSettings = { navController.navigate("settings") },
                        // §143 F3: the media-over-limit dialog's
                        // "去清理" lands straight in data management.
                        onOpenDataSettings = { navController.navigate("settings_data") },
                        onOpenFriendProfile = { navController.navigate("friend_profile/$it") },
                        onOpenChat = { navController.navigate("chat/$it") },
                        onOpenCreateGroup = { navController.navigate("create_group") },
                        onOpenGroups = { navController.navigate("groups") },
                        onOpenGroupChat = { navController.navigate("group_chat/$it") },
                        onOpenTags = { navController.navigate("tags") },
                        onOpenBroadcast = { navController.navigate("broadcast") },
                        onOpenTempRoom = { navController.navigate("temp_chat/$it") },
                        onOpenVideos = { navController.navigate("videos") },
                        onOpenWallet = { navController.navigate("tcpay_wallet") },
                        onOpenMusicPlayer = {
                            navController.navigate("music_player/$it")
                        },
                        onOpenTransferTo = { peerId ->
                            navController.navigate("tcpay_transfer/$peerId")
                        },
                        // §121.8/§121.18: the fixed-amount code and
                        // the appreciation code from a deep link.
                        onOpenTransferToFixed = { peerId, amount ->
                            navController.navigate(
                                "tcpay_transfer/$peerId?fixed=$amount"
                            )
                        },
                        onOpenAppreciatePay = { userId ->
                            navController.navigate("tcpay_appreciate_pay/$userId")
                        },
                        onOpenGroupJoin = { token ->
                            navController.navigate("group_join/$token")
                        },
                        // §167.5: an order-code deep link lands on
                        // the order-confirm page.
                        onOpenOrderPay = { code ->
                            navController.navigate("tcpay_order_pay/$code")
                        },
                        // §170.1/§170.3: the TXBot entry and a
                        // pairing deep link's confirmation page.
                        onOpenTxBot = { navController.navigate("txbot") },
                        onOpenTxBotPair = {
                            navController.navigate("txbot_pair")
                        }
                    )
                }
            }
            composable("videos") {
                val current = profile
                if (current != null) {
                    com.tuxunchat.android.ui.videos.VideosScreen(
                        app = app,
                        profile = current,
                        onBack = { navController.popBackStack() },
                        onOpenSubscriptions = { navController.navigate("video_subs") }
                    )
                }
            }
            composable("video_subs") {
                val current = profile
                if (current != null) {
                    com.tuxunchat.android.ui.videos.SubscriptionsScreen(
                        app = app,
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            // §170.2: TXBot introduction + status page.
            composable("txbot") {
                val current = profile
                if (current != null) {
                    com.tuxunchat.android.ui.discover.TxBotScreen(
                        app = app,
                        onBack = { navController.popBackStack() },
                        onOpenScan = { navController.navigate("scan") },
                        onOpenChat = { navController.navigate("chat/$it") }
                    )
                }
            }
            // §170.3: TXBot pairing confirmation. The one-time
            // code is read from the in-memory bus, never from a
            // route argument.
            composable("txbot_pair") {
                val current = profile
                if (current != null) {
                    val pair by com.tuxunchat.android.util
                        .OpenTxBotPairBus.pending.collectAsState()
                    com.tuxunchat.android.ui.discover.TxBotPairScreen(
                        app = app,
                        pair = pair,
                        onBack = { navController.popBackStack() },
                        onOpenChat = { navController.navigate("chat/$it") }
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
                        onOpenGroupChat = { navController.navigate("group_chat/$it") },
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
                        onOpenMyQr = { navController.navigate("my_qr") },
                        onOpenTransferTo = { peerId ->
                            navController.navigate("tcpay_transfer/$peerId")
                        },
                        // §121.8/§121.18: the fixed-amount code and
                        // the appreciation code from a deep link.
                        onOpenTransferToFixed = { peerId, amount ->
                            navController.navigate(
                                "tcpay_transfer/$peerId?fixed=$amount"
                            )
                        },
                        onOpenAppreciatePay = { userId ->
                            navController.navigate("tcpay_appreciate_pay/$userId")
                        },
                        onOpenGroupJoin = { token ->
                            navController.navigate("group_join/$token")
                        },
                        // §167.4: a scanned or manually typed order
                        // code lands on the order-confirm page.
                        onOpenOrderPay = { code ->
                            navController.navigate("tcpay_order_pay/$code")
                        },
                        // §170.3: a scanned TXBot pairing code
                        // lands on the confirmation page.
                        onOpenTxBotPair = {
                            navController.navigate("txbot_pair")
                        },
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
                    // Call start from the profile page (§36.2): the
                    // same permission gate as the chat destination —
                    // site-flag backstop, microphone is the hard
                    // requirement (audit U3), launches via SafeLaunch.
                    var pendingProfileCall by remember {
                        mutableStateOf<Pair<String, Boolean>?>(null)
                    }
                    val profileCallPermissions =
                        androidx.activity.compose.rememberLauncherForActivityResult(
                            androidx.activity.result.contract.ActivityResultContracts
                                .RequestMultiplePermissions()
                        ) { result ->
                            val call = pendingProfileCall
                            pendingProfileCall = null
                            if (call != null &&
                                result[android.Manifest.permission.RECORD_AUDIO] == true
                            ) {
                                app.callController.startCall(call.first, call.second)
                            } else if (call != null) {
                                // §50 F2: microphone denied — the
                                // tap must not die silently (same
                                // wording as the incoming gate).
                                android.widget.Toast.makeText(
                                    context,
                                    com.tuxunchat.android.util.Str.get(
                                        R.string.call_mic_permission_needed
                                    ),
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    FriendProfileScreen(
                        app = app,
                        myProfile = current,
                        userId = userId,
                        onOpenChat = { navController.navigate("chat/$it") },
                        onOpenMusicPlayer = {
                            navController.navigate("music_player/$it")
                        },
                        onOpenPermissions = {
                            navController.navigate("friend_permissions/$userId")
                        },
                        onOpenFriendSettings = {
                            navController.navigate("friend_settings/$userId")
                        },
                        onOpenCommonGroups = {
                            navController.navigate("common_groups/$userId")
                        },
                        onOpenFriendMoments = {
                            navController.navigate("friend_moments/$userId")
                        },
                        onStartCall = { peerId, video ->
                            if (!app.siteConfig.current.callsEnabled) {
                                android.widget.Toast.makeText(
                                    context,
                                    com.tuxunchat.android.util.Str.get(
                                        R.string.feature_calls_off
                                    ),
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                pendingProfileCall = peerId to video
                                val permissions = if (video) {
                                    arrayOf(
                                        android.Manifest.permission.RECORD_AUDIO,
                                        android.Manifest.permission.CAMERA
                                    )
                                } else {
                                    arrayOf(android.Manifest.permission.RECORD_AUDIO)
                                }
                                com.tuxunchat.android.util.SafeLaunch.launch(
                                    profileCallPermissions, permissions
                                )
                            }
                        },
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            // §84.2b: friend settings — reached from the profile
            // page's "···"; delete pops back through the profile.
            composable(
                route = "friend_settings/{userId}",
                arguments = listOf(navArgument("userId") { type = NavType.StringType })
            ) { entry ->
                val current = profile
                val userId = entry.arguments?.getString("userId")
                if (current != null && userId != null) {
                    com.tuxunchat.android.ui.contacts.FriendSettingsScreen(
                        app = app,
                        userId = userId,
                        onOpenPermissions = {
                            navController.navigate("friend_permissions/$userId")
                        },
                        onDeleted = {
                            navController.popBackStack()
                            navController.popBackStack()
                        },
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            composable(
                route = "common_groups/{userId}",
                arguments = listOf(navArgument("userId") { type = NavType.StringType })
            ) { entry ->
                val current = profile
                val userId = entry.arguments?.getString("userId")
                if (current != null && userId != null) {
                    com.tuxunchat.android.ui.contacts.CommonGroupsScreen(
                        app = app,
                        userId = userId,
                        onOpenGroupChat = { navController.navigate("group_chat/$it") },
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            composable(
                route = "friend_moments/{userId}?highlight={highlight}",
                arguments = listOf(
                    navArgument("userId") { type = NavType.StringType },
                    navArgument("highlight") { type = NavType.StringType; nullable = true }
                )
            ) { entry ->
                val current = profile
                val userId = entry.arguments?.getString("userId")
                val siteConfig by app.siteConfig.state.collectAsState()
                if (current != null && userId != null && !siteConfig.momentsEnabled) {
                    com.tuxunchat.android.ui.FeatureOffScreen(
                        titleRes = R.string.main_moments,
                        messageRes = R.string.feature_moments_off,
                        onBack = { navController.popBackStack() }
                    )
                } else if (current != null && userId != null) {
                    com.tuxunchat.android.ui.contacts.FriendMomentsScreen(
                        app = app,
                        myProfile = current,
                        userId = userId,
                        highlightMomentId = entry.arguments?.getString("highlight"),
                        onOpenImage = { navController.navigate("image_viewer") },
                        onOpenVideo = { navController.navigate("video_player") },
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
                    // Call start (§18.16): mic always, camera for video.
                    var pendingCall by remember {
                        mutableStateOf<Pair<String, Boolean>?>(null)
                    }
                    val callPermissions =
                        androidx.activity.compose.rememberLauncherForActivityResult(
                            androidx.activity.result.contract.ActivityResultContracts
                                .RequestMultiplePermissions()
                        ) { result ->
                            val call = pendingCall
                            pendingCall = null
                            // Audit U3: "any granted" used to start
                            // the call when only the CAMERA was
                            // granted and the microphone denied — a
                            // call the other side could not hear. The
                            // microphone is the hard requirement.
                            if (call != null &&
                                result[android.Manifest.permission.RECORD_AUDIO] == true
                            ) {
                                app.callController.startCall(call.first, call.second)
                            } else if (call != null) {
                                // §50 F2: microphone denied — the
                                // tap must not die silently (same
                                // wording as the incoming gate).
                                android.widget.Toast.makeText(
                                    context,
                                    com.tuxunchat.android.util.Str.get(
                                        R.string.call_mic_permission_needed
                                    ),
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    ChatScreen(
                        app = app,
                        myProfile = current,
                        peerId = userId,
                        onOpenEncryptionInfo = { navController.navigate("encryption_info") },
                        onOpenChatInfo = { navController.navigate("chat_info/$userId") },
                        onOpenCardProfile = {
                            navController.navigate("friend_profile/$it")
                        },
                        onOpenImage = { navController.navigate("image_viewer") },
                        onOpenVideo = { navController.navigate("video_player") },
                        onOpenForward = { navController.navigate("forward_picker") },
                        onOpenMergedRecord = { navController.navigate("merged_record") },
                        onStartCall = { peerId, video ->
                            // §30.6: the calls feature flag gates the
                            // start of a call here as a backstop (the
                            // chat screen also hides its call button).
                            if (!app.siteConfig.current.callsEnabled) {
                                android.widget.Toast.makeText(
                                    context,
                                    com.tuxunchat.android.util.Str.get(
                                        R.string.feature_calls_off
                                    ),
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                pendingCall = peerId to video
                                val permissions = if (video) {
                                    arrayOf(
                                        android.Manifest.permission.RECORD_AUDIO,
                                        android.Manifest.permission.CAMERA
                                    )
                                } else {
                                    arrayOf(android.Manifest.permission.RECORD_AUDIO)
                                }
                                com.tuxunchat.android.util.SafeLaunch.launch(
                                    callPermissions, permissions
                                )
                            }
                        },
                        onBack = { navController.popBackStack() },
                        onOpenTempRoom = { roomId ->
                            navController.navigate("temp_chat/$roomId")
                        },
                        onOpenLocationPicker = {
                            navController.navigate("location_picker")
                        },
                        onOpenLocationView = {
                            navController.navigate("location_view")
                        },
                        onOpenShareRisk = { sharePeerId, requestId ->
                            navController.navigate(
                                "share_risk/$sharePeerId/$requestId"
                            )
                        },
                        // §85.2/§85.3: the transfer page (attach
                        // tile) and the wallet (tap a transfer card).
                        onStartTransfer = {
                            navController.navigate("tcpay_transfer/$userId")
                        },
                        onOpenWallet = {
                            navController.navigate("tcpay_wallet")
                        },
                        // §86.2/§86.3/§86.4: the packet page, the
                        // gift page (attach tiles) and the packet
                        // detail page (claim sheet link). A sent
                        // packet pops back into the chat it was
                        // sent from.
                        onStartPacket = {
                            navController.navigate("tcpay_packet_dm/$userId")
                        },
                        onStartGift = {
                            navController.navigate("tcpay_gift/$userId")
                        },
                        onOpenPacketDetail = { packetId ->
                            navController.navigate("tcpay_packet_detail/$packetId")
                        }
                    )
                }
            }
            composable(
                // §79: the screen-share risk gate — the sharer
                // reads the risks and confirms before any capture.
                route = "share_risk/{peerId}/{requestId}",
                arguments = listOf(
                    navArgument("peerId") { type = NavType.StringType },
                    navArgument("requestId") { type = NavType.StringType }
                )
            ) { entry ->
                val sharePeerId = entry.arguments?.getString("peerId")
                val shareRequestId = entry.arguments?.getString("requestId")
                if (sharePeerId != null && shareRequestId != null) {
                    com.tuxunchat.android.ui.chats.ShareRiskScreen(
                        app = app,
                        peerId = sharePeerId,
                        requestId = shareRequestId,
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            composable(
                // §59.17: the screenshot-blocked temp room.
                route = "temp_chat/{roomId}",
                arguments = listOf(navArgument("roomId") { type = NavType.StringType })
            ) { entry ->
                val current = profile
                val roomId = entry.arguments?.getString("roomId")
                if (current != null && roomId != null) {
                    com.tuxunchat.android.ui.chats.TempChatScreen(
                        app = app,
                        myProfile = current,
                        roomId = roomId,
                        onOpenImage = { navController.navigate("image_viewer") },
                        onOpenVideo = { navController.navigate("video_player") },
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            composable(
                route = "chat_info/{userId}",
                arguments = listOf(navArgument("userId") { type = NavType.StringType })
            ) { entry ->
                val current = profile
                val userId = entry.arguments?.getString("userId")
                if (current != null && userId != null) {
                    ChatInfoScreen(
                        app = app,
                        myProfile = current,
                        peerId = userId,
                        onOpenPeerProfile = {
                            navController.navigate("friend_profile/$userId")
                        },
                        onOpenChatBackground = {
                            navController.navigate("chat_background")
                        },
                        onOpenChatFiles = {
                            navController.navigate("chat_files/$userId")
                        },
                        onOpenHistory = {
                            navController.navigate("chat_history/$userId")
                        },
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            composable(
                route = "chat_history/{userId}",
                arguments = listOf(navArgument("userId") { type = NavType.StringType })
            ) { entry ->
                val current = profile
                val userId = entry.arguments?.getString("userId")
                if (current != null && userId != null) {
                    com.tuxunchat.android.ui.chats.ChatHistoryScreen(
                        app = app,
                        myProfile = current,
                        peerId = userId,
                        onLocate = { messageId ->
                            // §29.2: hand the target to the chat page
                            // already on the stack and pop back to it.
                            com.tuxunchat.android.data.ChatJumpBus.request(
                                isGroup = false,
                                conversationId = userId,
                                messageId = messageId
                            )
                            if (!navController.popToConversation("chat/{userId}", "userId", userId)) {
                                navController.navigate("chat/$userId")
                            }
                        },
                        onOpenImage = { navController.navigate("image_viewer") },
                        onOpenVideo = { navController.navigate("video_player") },
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            composable(
                route = "group_history/{groupId}",
                arguments = listOf(navArgument("groupId") { type = NavType.StringType })
            ) { entry ->
                val current = profile
                val groupId = entry.arguments?.getString("groupId")
                if (current != null && groupId != null) {
                    com.tuxunchat.android.ui.chats.GroupChatHistoryScreen(
                        app = app,
                        myProfile = current,
                        groupId = groupId,
                        onLocate = { messageId ->
                            com.tuxunchat.android.data.ChatJumpBus.request(
                                isGroup = true,
                                conversationId = groupId,
                                messageId = messageId
                            )
                            if (!navController.popToConversation("group_chat/{groupId}", "groupId", groupId)) {
                                navController.navigate("group_chat/$groupId")
                            }
                        },
                        onOpenImage = { navController.navigate("image_viewer") },
                        onOpenVideo = { navController.navigate("video_player") },
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            composable(
                route = "friend_permissions/{userId}",
                arguments = listOf(navArgument("userId") { type = NavType.StringType })
            ) { entry ->
                val current = profile
                val userId = entry.arguments?.getString("userId")
                if (current != null && userId != null) {
                    com.tuxunchat.android.ui.contacts.FriendPermissionsScreen(
                        app = app,
                        myProfile = current,
                        userId = userId,
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            composable("pat_settings") {
                val current = profile
                if (current != null) {
                    com.tuxunchat.android.ui.me.PatSettingsScreen(
                        app = app,
                        profile = current,
                        onProfileUpdated = { updated -> profile = updated },
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            composable(
                route = "chat_files/{userId}",
                arguments = listOf(navArgument("userId") { type = NavType.StringType })
            ) { entry ->
                val current = profile
                val userId = entry.arguments?.getString("userId")
                if (current != null && userId != null) {
                    ChatFilesScreen(
                        app = app,
                        myProfile = current,
                        peerId = userId,
                        onOpenImage = { navController.navigate("image_viewer") },
                        onOpenVideo = { navController.navigate("video_player") },
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            composable(
                route = "group_files/{groupId}",
                arguments = listOf(navArgument("groupId") { type = NavType.StringType })
            ) { entry ->
                val groupId = entry.arguments?.getString("groupId")
                if (profile != null && groupId != null) {
                    GroupChatFilesScreen(
                        app = app,
                        groupId = groupId,
                        onOpenImage = { navController.navigate("image_viewer") },
                        onOpenVideo = { navController.navigate("video_player") },
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            composable("image_viewer") {
                ImageViewerScreen(onBack = { navController.popBackStack() })
            }
            // §76.6: the OpenStreetMap picker (send a location) and
            // viewer (tap a location bubble). Targets and payloads
            // ride the one-shot buses, like the other media pages.
            composable("location_picker") {
                com.tuxunchat.android.ui.chats.LocationPickerScreen(
                    app = app,
                    onBack = { navController.popBackStack() }
                )
            }
            composable("location_view") {
                com.tuxunchat.android.ui.chats.LocationViewScreen(
                    onBack = { navController.popBackStack() }
                )
            }
            composable("video_player") {
                com.tuxunchat.android.ui.chats.VideoPlayerScreen(
                    onBack = { navController.popBackStack() }
                )
            }
            // §112.1: the merged-forward record detail. The record
            // and its pointer loader ride MergedRecordState (the
            // same one-shot pattern as the image viewer); leaving
            // clears the hand-off so a stale record never shows.
            composable("merged_record") {
                com.tuxunchat.android.ui.chats.MergedRecordScreen(
                    app = app,
                    onBack = {
                        com.tuxunchat.android.ui.chats.MergedRecordState.clear()
                        navController.popBackStack()
                    },
                    onOpenImage = { navController.navigate("image_viewer") },
                    onOpenVideo = { navController.navigate("video_player") }
                )
            }
            composable("create_group") {
                val current = profile
                val siteConfig by app.siteConfig.state.collectAsState()
                if (current != null && !siteConfig.groupsEnabled) {
                    com.tuxunchat.android.ui.FeatureOffScreen(
                        titleRes = R.string.main_create_group,
                        messageRes = R.string.feature_groups_off,
                        onBack = { navController.popBackStack() }
                    )
                } else if (current != null) {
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
                        onOpenMergedRecord = { navController.navigate("merged_record") },
                        onOpenCardProfile = {
                            navController.navigate("friend_profile/$it")
                        },
                        onBack = { navController.popBackStack() },
                        onOpenLocationPicker = {
                            navController.navigate("location_picker")
                        },
                        onOpenLocationView = {
                            navController.navigate("location_view")
                        },
                        // §86.2/§86.4: the group packet page (attach
                        // tile), the packet detail page (claim sheet
                        // link) and the wallet (tap a card).
                        onOpenPacketSend = { targetGroupId, members ->
                            navController.navigate(
                                "tcpay_packet_group/$targetGroupId/$members"
                            )
                        },
                        onOpenPacketDetail = { packetId ->
                            navController.navigate("tcpay_packet_detail/$packetId")
                        },
                        // §121.9: the collection create page
                        // (attach tile) and detail page (tap a card).
                        onOpenCollectionCreate = { targetGroupId, members ->
                            navController.navigate(
                                "tcpay_collect_create/$targetGroupId/$members"
                            )
                        },
                        onOpenCollectionDetail = { collectionId ->
                            navController.navigate(
                                "tcpay_collect_detail/$collectionId"
                            )
                        },
                        onOpenWallet = { navController.navigate("tcpay_wallet") }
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
                        onOpenInviteLink = {
                            navController.navigate("group_invite_link/$groupId")
                        },
                        onOpenChatFiles = { navController.navigate("group_files/$groupId") },
                        onOpenHistory = { navController.navigate("group_history/$groupId") },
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
            // §92.5: the invite-link page (link + QR + pending
            // applications) and the application page a link or a
            // scanned code lands on.
            composable(
                route = "group_invite_link/{groupId}",
                arguments = listOf(navArgument("groupId") { type = NavType.StringType })
            ) { entry ->
                val current = profile
                val groupId = entry.arguments?.getString("groupId")
                if (current != null && groupId != null) {
                    GroupInviteLinkScreen(
                        app = app,
                        myProfile = current,
                        groupId = groupId,
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            composable(
                route = "group_join/{token}",
                arguments = listOf(navArgument("token") { type = NavType.StringType })
            ) { entry ->
                val current = profile
                val token = entry.arguments?.getString("token")
                if (current != null && token != null) {
                    GroupJoinScreen(
                        app = app,
                        myProfile = current,
                        token = token,
                        onOpenGroupChat = {
                            navController.navigate("group_chat/$it")
                        },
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
            // §85: TCPay — the wallet, the transfer page and my
            // receive code. The transfer page pops back into the
            // chat it was sent from.
            // §121: the wallet takes an optional ?filter= query —
            // the appreciation records entry lands pre-filtered.
            composable(
                route = "tcpay_wallet?filter={filter}",
                arguments = listOf(
                    navArgument("filter") {
                        type = NavType.StringType
                        defaultValue = "all"
                    }
                )
            ) { entry ->
                val filterArg = entry.arguments?.getString("filter") ?: "all"
                val initialFilter =
                    com.tuxunchat.android.data.TcpayLogic.LedgerFilter.entries
                        .firstOrNull {
                            it.name.equals(filterArg, ignoreCase = true)
                        } ?: com.tuxunchat.android.data.TcpayLogic.LedgerFilter.ALL
                TcpayWalletScreen(
                    app = app,
                    onBack = { navController.popBackStack() },
                    onOpenTransfer = { peerId ->
                        navController.navigate("tcpay_transfer/$peerId")
                    },
                    onOpenReceiveCode = {
                        navController.navigate("tcpay_receive_code")
                    },
                    initialFilter = initialFilter,
                    // §121.1: one PIN entry — the route resolves
                    // SET vs CHANGE from the server status.
                    onOpenPin = { navController.navigate("tcpay_pin/auto") },
                    onOpenStats = { navController.navigate("tcpay_stats") },
                    onOpenCosmetics = {
                        navController.navigate("tcpay_cosmetics")
                    },
                    onOpenAppreciateQr = {
                        navController.navigate("tcpay_appreciate_qr")
                    },
                    // §167.4: the wallet's scan-to-pay entry — the
                    // scan page itself (order codes included).
                    onOpenScanPay = { navController.navigate("scan") },
                    onOpenChat = { peerId ->
                        navController.navigate("chat/$peerId")
                    },
                    onOpenGroup = { groupId ->
                        navController.navigate("group_chat/$groupId")
                    }
                )
            }
            composable(
                route = "tcpay_transfer/{peerId}?fixed={fixed}",
                arguments = listOf(
                    navArgument("peerId") { type = NavType.StringType },
                    navArgument("fixed") {
                        type = NavType.StringType
                        defaultValue = ""
                    }
                )
            ) { entry ->
                val transferPeerId = entry.arguments?.getString("peerId")
                // §121.8: a fixed receive code locks the amount.
                val fixedAmount = entry.arguments?.getString("fixed")
                    ?.toLongOrNull()?.takeIf { it in 1..1000 }
                if (transferPeerId != null) {
                    TcpayTransferScreen(
                        app = app,
                        peerId = transferPeerId,
                        fixedAmount = fixedAmount,
                        onBack = { navController.popBackStack() },
                        onSent = {
                            val transferRoute =
                                "tcpay_transfer/$transferPeerId" +
                                    if (fixedAmount != null) {
                                        "?fixed=$fixedAmount"
                                    } else {
                                        ""
                                    }
                            navController.navigate("chat/$transferPeerId") {
                                popUpTo(transferRoute) {
                                    inclusive = true
                                }
                            }
                        },
                        // §89.1: a wallet that was never opened
                        // guides the user to the wallet page.
                        onOpenWallet = { navController.navigate("tcpay_wallet") }
                    )
                }
            }
            composable("tcpay_receive_code") {
                val current = profile
                if (current != null) {
                    TcpayReceiveCodeScreen(
                        app = app,
                        profile = current,
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            // §86: TCPay packets and gifts — the send pages and the
            // detail page. A sent packet pops back into the chat or
            // group it was sent from.
            composable(
                route = "tcpay_packet_dm/{peerId}",
                arguments = listOf(
                    navArgument("peerId") { type = NavType.StringType }
                )
            ) { entry ->
                val packetPeerId = entry.arguments?.getString("peerId")
                if (packetPeerId != null) {
                    TcpayPacketSendScreen(
                        app = app,
                        packetScope = "dm",
                        peerOrGroupId = packetPeerId,
                        memberCount = 0,
                        giftMode = false,
                        onBack = { navController.popBackStack() },
                        onSent = {
                            navController.navigate("chat/$packetPeerId") {
                                popUpTo("tcpay_packet_dm/$packetPeerId") {
                                    inclusive = true
                                }
                            }
                        },
                        // §89.1: a wallet that was never opened
                        // guides the user to the wallet page.
                        onOpenWallet = { navController.navigate("tcpay_wallet") }
                    )
                }
            }
            composable(
                route = "tcpay_packet_group/{groupId}/{memberCount}",
                arguments = listOf(
                    navArgument("groupId") { type = NavType.StringType },
                    navArgument("memberCount") { type = NavType.IntType }
                )
            ) { entry ->
                val packetGroupId = entry.arguments?.getString("groupId")
                val packetMembers = entry.arguments?.getInt("memberCount") ?: 0
                if (packetGroupId != null) {
                    TcpayPacketSendScreen(
                        app = app,
                        packetScope = "group",
                        peerOrGroupId = packetGroupId,
                        memberCount = packetMembers,
                        giftMode = false,
                        onBack = { navController.popBackStack() },
                        onSent = {
                            navController.navigate("group_chat/$packetGroupId") {
                                popUpTo(
                                    "tcpay_packet_group/$packetGroupId/$packetMembers"
                                ) {
                                    inclusive = true
                                }
                            }
                        },
                        // §89.1: a wallet that was never opened
                        // guides the user to the wallet page.
                        onOpenWallet = { navController.navigate("tcpay_wallet") }
                    )
                }
            }
            composable(
                route = "tcpay_gift/{peerId}",
                arguments = listOf(
                    navArgument("peerId") { type = NavType.StringType }
                )
            ) { entry ->
                val giftPeerId = entry.arguments?.getString("peerId")
                if (giftPeerId != null) {
                    TcpayPacketSendScreen(
                        app = app,
                        packetScope = "dm",
                        peerOrGroupId = giftPeerId,
                        memberCount = 0,
                        giftMode = true,
                        onBack = { navController.popBackStack() },
                        onSent = {
                            navController.navigate("chat/$giftPeerId") {
                                popUpTo("tcpay_gift/$giftPeerId") {
                                    inclusive = true
                                }
                            }
                        },
                        // §89.1: a wallet that was never opened
                        // guides the user to the wallet page.
                        onOpenWallet = { navController.navigate("tcpay_wallet") }
                    )
                }
            }
            composable(
                route = "tcpay_packet_detail/{packetId}",
                arguments = listOf(
                    navArgument("packetId") { type = NavType.StringType }
                )
            ) { entry ->
                val detailPacketId = entry.arguments?.getString("packetId")
                if (detailPacketId != null) {
                    TcpayPacketDetailScreen(
                        app = app,
                        packetId = detailPacketId,
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            // §121: the wallet's new pages — PIN, packet stats,
            // cosmetics, appreciation and group collections.
            // §167: the order-confirm page — the code is 32 lowercase
            // hex chars, route-safe; anything else never reaches
            // here (the parsers gate it first).
            composable(
                route = "tcpay_order_pay/{code}",
                arguments = listOf(
                    navArgument("code") { type = NavType.StringType }
                )
            ) { entry ->
                val orderCode = entry.arguments?.getString("code")
                if (orderCode != null) {
                    com.tuxunchat.android.ui.tcpay.TcpayOrderPayScreen(
                        app = app,
                        code = orderCode,
                        onBack = { navController.popBackStack() },
                        onOpenForgotPin = {
                            navController.navigate("tcpay_pin/forgot")
                        }
                    )
                }
            }
            composable(
                route = "tcpay_pin/{mode}",
                arguments = listOf(
                    navArgument("mode") { type = NavType.StringType }
                )
            ) { entry ->
                val modeArg = entry.arguments?.getString("mode") ?: "set"
                val pinMode = when (modeArg) {
                    "change" -> TcpayPinMode.CHANGE
                    "forgot" -> TcpayPinMode.FORGOT
                    "set" -> TcpayPinMode.SET
                    else -> null
                }
                if (pinMode != null) {
                    TcpayPinScreen(
                        app = app,
                        mode = pinMode,
                        onBack = { navController.popBackStack() },
                        onDone = { navController.popBackStack() },
                        onOpenForgot = {
                            navController.navigate("tcpay_pin/forgot")
                        }
                    )
                } else {
                    // "auto": the wallet's single PIN entry —
                    // SET when no PIN is set, CHANGE otherwise.
                    var resolved by androidx.compose.runtime.remember {
                        androidx.compose.runtime.mutableStateOf<TcpayPinMode?>(null)
                    }
                    LaunchedEffect(Unit) {
                        resolved = when (
                            val status = app.tcpay.payPasswordStatus()
                        ) {
                            is com.tuxunchat.android.data.TcpayRepository
                                .Outcome.Ok ->
                                if (status.value.hasPassword) {
                                    TcpayPinMode.CHANGE
                                } else {
                                    TcpayPinMode.SET
                                }
                            else -> TcpayPinMode.SET
                        }
                    }
                    val mode = resolved
                    if (mode != null) {
                        TcpayPinScreen(
                            app = app,
                            mode = mode,
                            onBack = { navController.popBackStack() },
                            onDone = { navController.popBackStack() },
                            onOpenForgot = {
                                navController.navigate("tcpay_pin/forgot")
                            }
                        )
                    } else {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator()
                        }
                    }
                }
            }
            composable("tcpay_stats") {
                TcpayStatsScreen(
                    app = app,
                    onBack = { navController.popBackStack() }
                )
            }
            composable("tcpay_cosmetics") {
                val current = profile
                if (current != null) {
                    TcpayCosmeticsScreen(
                        app = app,
                        profile = current,
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            composable("tcpay_appreciate_settings") {
                TcpayAppreciateSettingsScreen(
                    app = app,
                    onBack = { navController.popBackStack() }
                )
            }
            composable("tcpay_appreciate_qr") {
                val current = profile
                if (current != null) {
                    TcpayAppreciateQrScreen(
                        app = app,
                        profile = current,
                        onBack = { navController.popBackStack() },
                        onOpenSettings = {
                            navController.navigate("tcpay_appreciate_settings")
                        },
                        onOpenRecords = {
                            navController.navigate(
                                "tcpay_wallet?filter=appreciation"
                            )
                        }
                    )
                }
            }
            composable(
                route = "tcpay_appreciate_pay/{userId}",
                arguments = listOf(
                    navArgument("userId") { type = NavType.StringType }
                )
            ) { entry ->
                val targetId = entry.arguments?.getString("userId")
                if (targetId != null) {
                    TcpayAppreciatePayScreen(
                        app = app,
                        userId = targetId,
                        onBack = { navController.popBackStack() },
                        onDone = { navController.popBackStack() }
                    )
                }
            }
            composable(
                route = "tcpay_collect_create/{groupId}/{memberCount}",
                arguments = listOf(
                    navArgument("groupId") { type = NavType.StringType },
                    navArgument("memberCount") { type = NavType.IntType }
                )
            ) { entry ->
                val collectGroupId = entry.arguments?.getString("groupId")
                val collectMembers = entry.arguments?.getInt("memberCount") ?: 0
                if (collectGroupId != null) {
                    TcpayCollectionCreateScreen(
                        app = app,
                        groupId = collectGroupId,
                        groupName = app.groups.groupById(collectGroupId)
                            ?.displayName ?: "",
                        memberCount = collectMembers,
                        onBack = { navController.popBackStack() },
                        onSent = {
                            navController.navigate("group_chat/$collectGroupId") {
                                popUpTo(
                                    "tcpay_collect_create/$collectGroupId/$collectMembers"
                                ) {
                                    inclusive = true
                                }
                            }
                        },
                        onOpenWallet = { navController.navigate("tcpay_wallet") }
                    )
                }
            }
            composable(
                route = "tcpay_collect_detail/{collectionId}",
                arguments = listOf(
                    navArgument("collectionId") { type = NavType.StringType }
                )
            ) { entry ->
                val collectionId = entry.arguments?.getString("collectionId")
                if (collectionId != null) {
                    TcpayCollectionDetailScreen(
                        app = app,
                        collectionId = collectionId,
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            composable("moments") {
                val current = profile
                val siteConfig by app.siteConfig.state.collectAsState()
                if (current != null && !siteConfig.momentsEnabled) {
                    com.tuxunchat.android.ui.FeatureOffScreen(
                        titleRes = R.string.main_moments,
                        messageRes = R.string.feature_moments_off,
                        onBack = { navController.popBackStack() }
                    )
                } else if (current != null) {
                    MomentsScreen(
                        app = app,
                        profile = current,
                        onOpenCompose = { navController.navigate("moments_compose") },
                        onOpenImage = { navController.navigate("image_viewer") },
                        onOpenVideo = { navController.navigate("video_player") },
                        onOpenInteractions = { navController.navigate("moments_interactions") },
                        onOpenAuthorMoments = { authorId, momentId ->
                            navController.navigate("friend_moments/$authorId?highlight=$momentId")
                        },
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
                        onOpenPatSettings = { navController.navigate("pat_settings") },
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            // §87.4: the fullscreen music player, reached from any
            // profile capsule or from the playback notification.
            composable(
                route = "music_player/{ownerId}",
                arguments = listOf(navArgument("ownerId") { type = NavType.StringType })
            ) { entry ->
                val current = profile
                val ownerId = entry.arguments?.getString("ownerId")
                if (current != null && ownerId != null) {
                    com.tuxunchat.android.ui.music.MusicPlayerScreen(
                        app = app,
                        ownerId = ownerId,
                        myProfile = current,
                        onOpenManage = { navController.navigate("profile") },
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            composable("settings") {
                SettingsScreen(
                    app = app,
                    onOpenAccount = { navController.navigate("settings_account") },
                    onOpenNotifications = {
                        navController.navigate("settings_notifications")
                    },
                    onOpenGeneral = { navController.navigate("settings_general") },
                    onOpenPrivacy = { navController.navigate("settings_privacy") },
                    onOpenData = { navController.navigate("settings_data") },
                    onOpenAbout = { navController.navigate("about") },
                    onOpenSwitchAccount = { navController.navigate("switch_account") },
                    onLogout = ::onLogout,
                    onBack = { navController.popBackStack() }
                )
            }
            composable("settings_account") {
                val current = profile
                if (current != null) {
                    SettingsAccountScreen(
                        app = app,
                        profile = current,
                        onOpenProfile = { navController.navigate("profile") },
                        onOpenMyQr = { navController.navigate("my_qr") },
                        onOpenAccountSecurity = {
                            navController.navigate("account_security")
                        },
                        onOpenEncryptionInfo = {
                            navController.navigate("encryption_info")
                        },
                        onOpenAppLock = { navController.navigate("app_lock") },
                        onOpenAdminTools = { navController.navigate("admin_tools") },
                        onOpenDeleteAccount = {
                            navController.navigate("delete_account")
                        },
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            composable("settings_notifications") {
                SettingsNotificationsScreen(
                    app = app,
                    onBack = { navController.popBackStack() }
                )
            }
            composable("settings_general") {
                SettingsGeneralScreen(
                    app = app,
                    onOpenChatBackground = { navController.navigate("chat_background") },
                    onBack = { navController.popBackStack() }
                )
            }
            composable("settings_data") {
                SettingsDataScreen(
                    app = app,
                    onOpenExportDestroy = {
                        navController.navigate("data_export_destroy")
                    },
                    onOpenServerCleanup = {
                        navController.navigate("server_cleanup")
                    },
                    onBack = { navController.popBackStack() }
                )
            }
            composable("data_export_destroy") {
                val current = profile
                if (current != null) {
                    DataExportDestroyScreen(
                        app = app,
                        profile = current,
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            composable("server_cleanup") {
                val current = profile
                if (current != null) {
                    com.tuxunchat.android.ui.me.ServerCleanupScreen(
                        app = app,
                        profile = current,
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            composable("settings_privacy") {
                SettingsPrivacyScreen(
                    app = app,
                    onOpenFavorites = { navController.navigate("favorites") },
                    onOpenEncryptionInfo = { navController.navigate("encryption_info") },
                    onBack = { navController.popBackStack() }
                )
            }
            composable("switch_account") {
                val current = profile
                if (current != null) {
                    SwitchAccountScreen(
                        app = app,
                        currentProfile = current,
                        onAccountSwitched = { switched ->
                            app.bindAccount(switched.id)
                            profile = switched
                            callPeerProfiles = emptyMap()
                            navController.navigate("main") {
                                popUpTo(0) { inclusive = true }
                            }
                        },
                        onAddAccount = { navController.navigate("auth") },
                        onRelogin = { username ->
                            navController.navigate(
                                "auth?username=" +
                                    android.net.Uri.encode(username) +
                                    "&expired=true"
                            )
                        },
                        onLogout = ::onLogout,
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            composable("app_lock") {
                AppLockSettingsScreen(
                    app = app,
                    onBack = { navController.popBackStack() }
                )
            }
            composable("change_password") {
                val current = profile
                if (current != null) {
                    ChangePasswordScreen(
                        app = app,
                        profile = current,
                        onDone = { navController.popBackStack() },
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            composable("admin_tools") {
                AdminToolsScreen(
                    app = app,
                    onOpenInviteCodes = { navController.navigate("invite_codes") },
                    onOpenUsers = { navController.navigate("admin_users") },
                    onOpenAnnouncement = { navController.navigate("admin_announcement") },
                    onOpenRegistration = { navController.navigate("admin_registration") },
                    onOpenFeatures = { navController.navigate("admin_features") },
                    onOpenMaintenance = { navController.navigate("admin_maintenance") },
                    onOpenMinVersion = { navController.navigate("admin_min_version") },
                    // §90.3: the TCPay coin-management page.
                    onOpenTcpayAdmin = { navController.navigate("tcpay_admin") },
                    onBack = { navController.popBackStack() }
                )
            }
            composable("tcpay_admin") {
                TcpayAdminScreen(
                    app = app,
                    onBack = { navController.popBackStack() }
                )
            }
            composable("invite_codes") {
                InviteCodesScreen(
                    app = app,
                    onBack = { navController.popBackStack() }
                )
            }
            composable("admin_users") {
                val current = profile
                if (current != null) {
                    com.tuxunchat.android.ui.me.AdminUsersScreen(
                        app = app,
                        myProfile = current,
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            composable("admin_announcement") {
                com.tuxunchat.android.ui.me.AdminAnnouncementScreen(
                    app = app,
                    onBack = { navController.popBackStack() }
                )
            }
            composable("admin_registration") {
                com.tuxunchat.android.ui.me.AdminRegistrationScreen(
                    app = app,
                    onBack = { navController.popBackStack() }
                )
            }
            composable("admin_features") {
                com.tuxunchat.android.ui.me.AdminFeaturesScreen(
                    app = app,
                    onBack = { navController.popBackStack() }
                )
            }
            composable("admin_maintenance") {
                com.tuxunchat.android.ui.me.AdminMaintenanceScreen(
                    app = app,
                    onBack = { navController.popBackStack() }
                )
            }
            composable("admin_min_version") {
                com.tuxunchat.android.ui.me.AdminMinVersionScreen(
                    app = app,
                    onBack = { navController.popBackStack() }
                )
            }
            composable("delete_account") {
                val current = profile
                if (current != null) {
                    DeleteAccountScreen(
                        app = app,
                        profile = current,
                        onDeleted = {
                            app.auth.removeSavedAccount(current.id)
                            // §51 F3: the scoped settings keys go too.
                            app.settings.forgetAccount(current.id)
                            // §63 F4: and its cloud-backup bookkeeping.
                            com.tuxunchat.android.ui.me.clearCloudBackupPrefs(
                                app, current.id
                            )
                            com.tuxunchat.android.data.AccountScope
                                .deleteAccountFiles(app.filesDir, current.id)
                            onLogout()
                        },
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            composable("tags") {
                val current = profile
                if (current != null) {
                    var friends by remember {
                        mutableStateOf<List<Profile>>(emptyList())
                    }
                    val toastContext = androidx.compose.ui.platform.LocalContext.current
                    LaunchedEffect(current.id) {
                        // §74.2 P6: a failed load used to leave an
                        // empty list indistinguishable from "no
                        // friends yet" — say so.
                        val friendships = app.friends.loadFriendships()
                        if (friendships is RepoOutcome.Ok) {
                            val ids = friendships.value.map {
                                it.otherId(current.id)
                            }
                            val loaded = app.friends.loadProfiles(ids)
                            if (loaded is RepoOutcome.Ok) {
                                friends = loaded.value.values.map {
                                    app.displayProfile(it)
                                }
                            } else {
                                android.widget.Toast.makeText(
                                    toastContext,
                                    com.tuxunchat.android.R.string.friends_load_failed,
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                        } else {
                            android.widget.Toast.makeText(
                                toastContext,
                                com.tuxunchat.android.R.string.friends_load_failed,
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                    TagManageScreen(
                        app = app,
                        friends = friends,
                        onOpenFriend = {
                            navController.navigate("friend_profile/$it")
                        },
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            composable("broadcast") {
                val current = profile
                if (current != null) {
                    var friends by remember {
                        mutableStateOf<List<Profile>>(emptyList())
                    }
                    val toastContext = androidx.compose.ui.platform.LocalContext.current
                    LaunchedEffect(current.id) {
                        // §74.2 P6: same silent-empty fix as tags.
                        val friendships = app.friends.loadFriendships()
                        if (friendships is RepoOutcome.Ok) {
                            val ids = friendships.value.map {
                                it.otherId(current.id)
                            }
                            val loaded = app.friends.loadProfiles(ids)
                            if (loaded is RepoOutcome.Ok) {
                                friends = loaded.value.values.map {
                                    app.displayProfile(it)
                                }
                            } else {
                                android.widget.Toast.makeText(
                                    toastContext,
                                    com.tuxunchat.android.R.string.friends_load_failed,
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                        } else {
                            android.widget.Toast.makeText(
                                toastContext,
                                com.tuxunchat.android.R.string.friends_load_failed,
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                    BroadcastScreen(
                        app = app,
                        myProfile = current,
                        friends = friends,
                        onBack = { navController.popBackStack() }
                    )
                }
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
            composable("account_security") {
                val current = profile
                if (current != null) {
                    com.tuxunchat.android.ui.me.AccountSecurityScreen(
                        app = app,
                        profile = current,
                        onOpenKeyQr = { navController.navigate("key_qr") },
                        onOpenChangePassword = {
                            navController.navigate("change_password")
                        },
                        onOpenDataExport = {
                            navController.navigate("data_export_destroy")
                        },
                        onOpenDataSettings = {
                            navController.navigate("settings_data")
                        },
                        onOpenEncryptionInfo = {
                            navController.navigate("encryption_info")
                        },
                        onProfileUpdated = { profile = it },
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            composable("key_qr") {
                com.tuxunchat.android.ui.me.KeyQrScreen(
                    app = app,
                    onBack = { navController.popBackStack() }
                )
            }
            composable("encryption_info") {
                EncryptionInfoScreen(onBack = { navController.popBackStack() })
            }
            composable("about") {
                AboutScreen(app = app, onBack = { navController.popBackStack() })
            }
            composable("favorites") {
                FavoritesScreen(
                    app = app,
                    onOpenChat = { navController.navigate("chat/$it") },
                    onOpenGroupChat = { navController.navigate("group_chat/$it") },
                    onOpenImage = { navController.navigate("image_viewer") },
                    onBack = { navController.popBackStack() }
                )
            }
            // §84.3: the friends status feed (Me tab's second capsule).
            composable("status_feed") {
                val current = profile
                if (current != null) {
                    com.tuxunchat.android.ui.me.StatusFeedScreen(
                        app = app,
                        myProfile = current,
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
                        onOpenMoment = { momentId, authorId ->
                            MomentJumpBus.pending.value =
                                MomentJumpBus.Target(momentId, authorId)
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

        // Export-and-destroy due host (§31.4): asks for the final
        // confirmation when a countdown runs out. Suppressed on the
        // export page itself, which runs the same flow inline.
        val wipeCurrent = profile
        val currentRoute = navController
            .currentBackStackEntryAsState().value?.destination?.route
        if (gate == Gate.Main && wipeCurrent != null && !locked &&
            currentRoute != "data_export_destroy"
        ) {
            DestroyDueHost(app = app, profile = wipeCurrent)
        }

        // Call overlay (§18.16): above every route while a call runs.
        val current = profile
        if (gate == Gate.Main && current != null && !locked) {
            CallHost(
                app = app,
                myProfile = current,
                peerProfile = { peerId -> callPeerProfiles[peerId] },
                onOpenChat = { navController.navigate("chat/$it") }
            )
        }
    }

    if (crashNote != null) {
        AlertDialog(
            onDismissRequest = { crashNote = null },
            title = { Text(stringResource(R.string.crash_title)) },
            text = { Text(stringResource(R.string.crash_body)) },
            confirmButton = {
                TextButton(onClick = { crashNote = null }) {
                    Text(stringResource(R.string.crash_ok))
                }
            }
        )
    }

    if (recoveryNote.isNotEmpty()) {
        val itemResources = mapOf(
            StoreRecovery.CHAT to R.string.recovery_item_chat,
            StoreRecovery.GROUP to R.string.recovery_item_group,
            StoreRecovery.FAVORITES to R.string.recovery_item_favorites,
            StoreRecovery.DRAFTS to R.string.recovery_item_drafts,
            StoreRecovery.REMARKS to R.string.recovery_item_remarks,
            StoreRecovery.STICKERS to R.string.recovery_item_stickers,
            StoreRecovery.TAGS to R.string.recovery_item_tags,
            StoreRecovery.DESTROY to R.string.recovery_item_destroy,
            StoreRecovery.ACCOUNTS to R.string.recovery_item_accounts,
            StoreRecovery.SETTINGS to R.string.recovery_item_settings,
            StoreRecovery.VIDEO_SUBS to R.string.recovery_item_video_subs,
            StoreRecovery.REMINDERS to R.string.recovery_item_reminders,
            StoreRecovery.MOMENTS_DRAFT to R.string.recovery_item_moments_draft
        )
        AlertDialog(
            onDismissRequest = { recoveryNote = emptySet() },
            title = { Text(stringResource(R.string.recovery_title)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(stringResource(R.string.recovery_body))
                    for (label in StoreRecovery.ALL_LABELS) {
                        if (label in recoveryNote) {
                            itemResources[label]?.let { res ->
                                Text("· " + stringResource(res))
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { recoveryNote = emptySet() }) {
                    Text(stringResource(R.string.crash_ok))
                }
            }
        )
    }
}
