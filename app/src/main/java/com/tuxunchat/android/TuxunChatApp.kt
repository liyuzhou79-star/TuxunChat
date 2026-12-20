package com.tuxunchat.android

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Bundle
import androidx.core.content.ContextCompat
import com.tuxunchat.android.crypto.GroupKeyVault
import com.tuxunchat.android.crypto.KeyVault
import com.tuxunchat.android.crypto.LazysodiumIdentityKeyGenerator
import com.tuxunchat.android.crypto.MessageCrypto
import com.tuxunchat.android.crypto.MessageCryptoFactory
import com.tuxunchat.android.data.AdminRepository
import com.tuxunchat.android.data.AuthRepository
import com.tuxunchat.android.data.CallController
import com.tuxunchat.android.data.CallForegroundService
import com.tuxunchat.android.data.ChatRepository
import com.tuxunchat.android.data.FriendsRepository
import com.tuxunchat.android.data.GroupRepository
import com.tuxunchat.android.data.GroupStore
import com.tuxunchat.android.data.LocalChatStore
import com.tuxunchat.android.data.MomentsRepository
import com.tuxunchat.android.data.ProfileRepository
import com.tuxunchat.android.data.TcpayRepository
import com.tuxunchat.android.settings.SettingsStore
import com.tuxunchat.android.ui.common.RemoteImageCache
import com.tuxunchat.android.util.CallForegroundLogic
import com.tuxunchat.android.util.Haptics
import com.tuxunchat.android.util.MessageNotifier
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Tiny hand-wired container; the app is small enough to not need a DI framework. */
class TuxunChatApp : Application() {

    lateinit var settings: SettingsStore
        private set
    lateinit var haptics: Haptics
        private set
    lateinit var keyVault: KeyVault
        private set
    lateinit var auth: AuthRepository
        private set
    lateinit var admin: AdminRepository
    lateinit var siteConfig: com.tuxunchat.android.data.SiteConfigRepository
    lateinit var friends: FriendsRepository
        private set
    lateinit var chatStore: LocalChatStore
        private set
    lateinit var destroySchedule: com.tuxunchat.android.data.DestroyScheduleStore
        private set
    lateinit var chat: ChatRepository
        private set
    /** Conversation-list preview decryption, off the main thread (§36.1). */
    lateinit var previews: com.tuxunchat.android.data.PreviewAssembler
        private set
    lateinit var groupStore: GroupStore
        private set
    lateinit var groupKeyVault: GroupKeyVault
        private set
    lateinit var groups: GroupRepository
        private set
    lateinit var moments: MomentsRepository
        private set
    /** TCPay wallet / transfers / ledger (§85.5). */
    lateinit var tcpay: TcpayRepository
        private set
    /** TXBot pairing / binding status (§170, schema-v31). */
    lateinit var txbot: com.tuxunchat.android.data.TxBotRepository
        private set
    lateinit var favorites: com.tuxunchat.android.data.FavoritesStore
        private set
    lateinit var stickers: com.tuxunchat.android.data.StickersStore
        private set
    lateinit var drafts: com.tuxunchat.android.data.DraftsStore
        private set
    /** An unfinished moments post, kept on this device only (§96.2). */
    lateinit var momentsDrafts: com.tuxunchat.android.data.MomentsDraftStore
        private set
    /** Whether the pinned section of the list is expanded (§103.4). */
    lateinit var pinnedFold: com.tuxunchat.android.data.PinnedFoldStore
        private set
    /** Pinned messages, kept per conversation on this device only (§110.1). */
    lateinit var pinnedMessages: com.tuxunchat.android.data.PinnedMessagesStore
        private set
    /** Recalled-text snapshots for re-editing, kept on this device only (§116.1). */
    lateinit var recalledTexts: com.tuxunchat.android.data.RecalledTextsStore
        private set
    lateinit var remarks: com.tuxunchat.android.data.RemarksStore
        private set
    /** Cached friend profiles (§120): names and avatar paths, per account. */
    lateinit var profileCache: com.tuxunchat.android.data.ProfileCache
        private set
    lateinit var tags: com.tuxunchat.android.data.TagsStore
        private set
    lateinit var forwarder: com.tuxunchat.android.data.Forwarder
        private set
    lateinit var profileRepo: ProfileRepository
        private set
    /** Homepage music (§87): storage + the single player. */
    lateinit var music: com.tuxunchat.android.data.MusicRepository
        private set
    lateinit var musicPlayer: com.tuxunchat.android.util.MusicPlayer
        private set
    lateinit var notifier: MessageNotifier
        private set
    /** This device's FCM token store + uploader (§119, schema-v26). */
    lateinit var pushTokens: com.tuxunchat.android.data.PushTokenStore
        private set
    lateinit var push: com.tuxunchat.android.data.PushRepository
        private set
    /** Interaction notifications (§59.5): poster + realtime watcher. */
    lateinit var interactionNotifier: com.tuxunchat.android.util.InteractionNotifier
        private set
    lateinit var interactionWatcher: com.tuxunchat.android.data.InteractionWatcher
        private set
    /** Statuses (§59.13). */
    lateinit var statuses: com.tuxunchat.android.data.StatusRepository
        private set
    /** Screenshot-blocked temp conversations (§59.17). */
    lateinit var tempConvs: com.tuxunchat.android.data.TempRepository
        private set
    /** Unclaimed transfers per peer, for the list flag (§118.1). */
    lateinit var pendingTransfers: com.tuxunchat.android.data.PendingTransfersStore
        private set
    /** Temporary-room pins and destructions, per account (§118.1). */
    lateinit var tempRoomPrefs: com.tuxunchat.android.data.TempRoomPrefsStore
        private set
    /** Message reminders (§59.10), per-account store. */
    lateinit var reminders: com.tuxunchat.android.data.RemindersStore
        private set
    /** Media & server-storage policy (§59.19): 7-day fallback + quota. */
    lateinit var mediaPolicy: com.tuxunchat.android.data.MediaPolicyRepository
    lateinit var videos: com.tuxunchat.android.data.VideosRepository
        private set
    /** Channel subscriptions (§59.25): per-account local store + RSS puller. */
    lateinit var videoSubs: com.tuxunchat.android.data.VideoSubscriptionsStore
        private set
    lateinit var subscriptions: com.tuxunchat.android.data.SubscriptionsRepository
        private set
    /** Message translation (§59.6): honest on-device capability probe. */
    val translator: com.tuxunchat.android.data.Translator =
        com.tuxunchat.android.data.NoDeviceTranslator
    lateinit var voicePlayer: com.tuxunchat.android.util.VoicePlayer
        private set
    lateinit var appLock: com.tuxunchat.android.util.AppLock
        private set

    /** True while any activity of this app is started (foreground). */
    @Volatile
    var inForeground: Boolean = false
        private set

    private var startedActivities = 0

    /** §94.3: application-lifetime scope for the voice completion callback. */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val messageCrypto: MessageCrypto by lazy { MessageCryptoFactory.create() }

    /** 1:1 voice/video calls (§18.16): WebRTC + Realtime-broadcast signaling. */
    val callController: CallController by lazy { CallController(this) }

    /** Chat-history export/import (§14.2); stores are wired by first use. */
    val chatExporter: com.tuxunchat.android.data.ChatExporter by lazy {
        com.tuxunchat.android.data.ChatExporter(
            chatStore, groupStore, favorites, drafts, remarks,
            MessageCryptoFactory.createExportCrypto(),
            ownerId = { com.tuxunchat.android.data.AccountScope.currentUid }
        )
    }

    /** Where the on-device-only avatar photo lives (upload fallback). Per-account since 1.9.2. */
    fun localAvatarFile(): File {
        val uid = com.tuxunchat.android.data.AccountScope.currentUid
            ?: return File(filesDir, "local_avatar.jpg")
        return com.tuxunchat.android.data.AccountScope.scopedFile(
            filesDir, "local_avatar.jpg", "local_avatar_$uid.jpg"
        )
    }

    /**
     * Binds every on-device store and vault to [uid] (audit A1):
     * called when an account becomes active (cold-start restore,
     * login, registration) and with null on logout, so a different
     * account on the same phone starts from its own empty stores
     * and can never touch the previous account's rows or keys.
     */
    fun bindAccount(uid: String?) {
        // Audit D1/D19 (§32.4): before anything is (re)bound, the
        // repositories drop the outgoing account's in-memory state
        // and the moments watch ends — a late callback or a stale
        // cache must have nothing of the old account left to show
        // under the new one. (The repositories are lateinit and
        // bindAccount first runs after onCreate wired them; the
        // runCatching covers the theoretical early call.)
        runCatching { chat.resetSessionState() }
        runCatching { groups.resetSessionState() }
        // §87.5: a song belongs to the outgoing account's context
        // — stop it on any account change, like the call above.
        runCatching { musicPlayer.stop() }
        // §85.5: the outgoing account's transfer-card states go
        // with it — a pending card must never render under the
        // new account.
        runCatching { tcpay.resetSessionState() }
        runCatching { moments.stopWatching() }
        runCatching { interactionWatcher.stop() }
        // §36.1: preview decryptions are account-bound too — void
        // the outgoing account's results and in-flight work so its
        // plaintext can never land in the new account's list.
        runCatching { previews.invalidateAll() }
        // Audit D1 (§32.4): on an actual account change (not the
        // same account re-binding at process start), the shared
        // image cache goes too — it is keyed by storage path, not
        // by account, and the incoming account must not be served
        // the outgoing one's pictures from it.
        val previousUid = com.tuxunchat.android.data.AccountScope.currentUid
        if (previousUid != null && previousUid != uid) {
            // §57 F6: a live call belongs to the outgoing account.
            // End it before anything rebinds — its teardown signals
            // still carry the call's own identity, and no call-log
            // row may be written under the incoming account.
            runCatching { callController.endForAccountChange() }
            runCatching { RemoteImageCache.clearAll() }
            // §53 F3: the outgoing account's posted notifications go
            // too — they name no account, and a tap after the switch
            // would land in the new account's conversation with the
            // same person. (Same-account rebinds at process start
            // keep theirs: previousUid == uid is excluded above.)
            runCatching { notifier.cancelAllMessages() }
        }
        com.tuxunchat.android.data.AccountScope.set(uid)
        // Audit D7 (§33.2): the settings store scopes its five
        // per-account values (moments watermarks, recent searches,
        // avatar flag, chat background) to this account.
        settings.bindAccount(uid)
        keyVault.bindAccount(uid)
        runCatching { chat.peerArchive.bindAccount(uid) }
        groupKeyVault.bindAccount(uid)
        chatStore.bindAccount(uid)
        destroySchedule.bindAccount(uid)
        groupStore.bindAccount(uid)
        favorites.bindAccount(uid)
        stickers.bindAccount(uid)
        drafts.bindAccount(uid)
        momentsDrafts.bindAccount(uid)
        pinnedFold.bindAccount(uid)
        pinnedMessages.bindAccount(uid)
        recalledTexts.bindAccount(uid)
        remarks.bindAccount(uid)
        // §120: the profile cache follows the account like every
        // other store — the incoming account reads its own file,
        // never the outgoing account's names and avatars.
        profileCache.bindAccount(uid)
        // §119: the push token follows the account like every
        // other store; a token that arrived before login (fresh
        // install) is re-uploaded now that a session exists.
        pushTokens.bindAccount(uid)
        if (uid != null) {
            appScope.launch {
                runCatching { push.reuploadStoredToken() }
            }
        }
        pendingTransfers.bindAccount(uid)
        tempRoomPrefs.bindAccount(uid)
        tags.bindAccount(uid)
        // §66 F2: reminder alarms follow the account. Alarms are
        // system-held and know nothing of accounts: without this,
        // a switched-away account's reminders still fired under
        // the new one, and after a reboot (which wipes every
        // alarm) nothing ever re-armed them. Cancel the outgoing
        // set against the still-bound store, then arm the
        // incoming account's set — the same wiring covers
        // cold-start restore, account switches and sign-out
        // (a null uid arms nothing). A same-account rebind at
        // process start cancels and re-arms the same set at the
        // same times, which is a no-op in effect.
        // §121.14: the check-in reminder alarm follows the account
        // the same way — cancel the outgoing account's alarm on any
        // change or logout. The wallet check-in card re-arms it when
        // its toggle is on (the reminder itself is not re-armed
        // here, because this layer does not read the toggle).
        runCatching {
            com.tuxunchat.android.data.TcpayCheckinReminder.cancel(this)
        }
        runCatching {
            com.tuxunchat.android.data.ReminderScheduler.cancelAll(this, reminders.all())
        }
        reminders.bindAccount(uid)
        if (uid != null) {
            runCatching {
                com.tuxunchat.android.data.ReminderScheduler.rescheduleAll(this, reminders.all())
            }
        }
        videoSubs.bindAccount(uid)
    }

    /** The name to show for [profile] anywhere in the app (§13.2: remark > nickname). */
    fun displayName(profile: com.tuxunchat.android.data.Profile): String =
        com.tuxunchat.android.data.DisplayNames.resolve(
            profile, remarks.remarks.value[profile.id]
        )

    /** A copy of [profile] carrying my remark as its display name, for name-driven UI. */
    fun displayProfile(profile: com.tuxunchat.android.data.Profile): com.tuxunchat.android.data.Profile =
        com.tuxunchat.android.data.DisplayNames.withRemark(
            profile, remarks.remarks.value[profile.id]
        )

    override fun onCreate() {
        super.onCreate()
        // §17.1: record the last crash for the next cold start's
        // notice; §17.4: non-Composable layers resolve strings
        // through Str (refreshed with the activity context later).
        com.tuxunchat.android.util.CrashGuard.install(this)
        com.tuxunchat.android.util.Str.init(this)
        settings = SettingsStore(this)
        haptics = Haptics(this)
        keyVault = KeyVault(this)
        auth = AuthRepository(
            LazysodiumIdentityKeyGenerator(),
            keyVault,
            registryFile = File(filesDir, "accounts_registry.json")
        )
        // §51 F2: a recovered registry joins the one-time
        // plain-language recovery notice (AuthRepository itself
        // holds no Context to record with).
        auth.onRegistryRecovered = {
            com.tuxunchat.android.util.StoreRecovery.record(
                this, com.tuxunchat.android.util.StoreRecovery.ACCOUNTS
            )
        }
        // §59.21: the registry session snapshots follow the SDK's
        // own token rotations from now on.
        auth.startSessionSnapshotSync()
        admin = AdminRepository()
        siteConfig = com.tuxunchat.android.data.SiteConfigRepository()
        friends = FriendsRepository()
        previews = com.tuxunchat.android.data.PreviewAssembler()
        chatStore = LocalChatStore(this)
        destroySchedule = com.tuxunchat.android.data.DestroyScheduleStore(this)
        moments = MomentsRepository()
        tcpay = TcpayRepository()
        txbot = com.tuxunchat.android.data.TxBotRepository()
        pendingTransfers = com.tuxunchat.android.data.PendingTransfersStore(this)
        tempRoomPrefs = com.tuxunchat.android.data.TempRoomPrefsStore(this)
        profileRepo = ProfileRepository()
        // §120: one profile cache feeds every reader — the list,
        // the feed, the profile pages and the auth flows all read
        // through it instead of fetching on every open.
        profileCache = com.tuxunchat.android.data.ProfileCache(this)
        friends.profileCache = profileCache
        auth.profileCache = profileCache
        moments.profileCache = profileCache
        profileRepo.profileCache = profileCache
        music = com.tuxunchat.android.data.MusicRepository(profileRepo)
        notifier = MessageNotifier(this)
        notifier.ensureChannel()
        // §119: FCM system push — the token store is per-account
        // like every other store; the uploader writes push_tokens
        // (schema-v26, silent until the stationmaster runs it).
        pushTokens = com.tuxunchat.android.data.PushTokenStore(this)
        push = com.tuxunchat.android.data.PushRepository(pushTokens)
        chat = ChatRepository(
            chatStore, keyVault, messageCrypto, friends, this,
            notifier = notifier,
            settings = settings,
            remarksProvider = { remarks.remarks.value },
            pendingTransfersProvider = { pendingTransfers },
            isForeground = { inForeground },
            callActiveProvider = {
                callController.state.value !is
                    com.tuxunchat.android.data.CallState.Idle
            }
        )
        voicePlayer = com.tuxunchat.android.util.VoicePlayer(this)
        // §94.3: a clip only counts as listened when it plays all
        // the way to the end — the completion callback marks it in
        // both stores (a pause, a switch, a call or leaving the
        // page never reaches here). The stores dedupe by id, and
        // marking both is harmless: ids are UUIDs, and a collision
        // would only ever clear a red dot.
        voicePlayer.onPlaybackCompleted = { id ->
            appScope.launch {
                chatStore.markVoicePlayed(id)
                groupStore.markVoicePlayed(id)
            }
        }
        musicPlayer = com.tuxunchat.android.util.MusicPlayer(this) { path ->
            music.downloadMusicBytes(path)
        }
        // §87.5: starting music stops any voice clip first — the
        // two never overlap on the same speaker.
        musicPlayer.onPlaybackStarted = { voicePlayer.stop() }
        // §129.1: a call start is a deliberate music pause (a
        // user pause clears the pending focus-loss resume, so a
        // call under 60 s no longer auto-resumes the song when
        // it ends — the user taps play to pick up at the
        // breakpoint). No-op while nothing is playing.
        callController.onCallAudioStarted = { runCatching { musicPlayer.pause() } }
        appLock = com.tuxunchat.android.util.AppLock(this)
        groupStore = GroupStore(this)
        groupKeyVault = GroupKeyVault(this)
        groups = GroupRepository(
            groupStore, groupKeyVault, keyVault, messageCrypto, friends, this,
            notifier = notifier,
            settings = settings,
            remarksProvider = { remarks.remarks.value },
            isForeground = { inForeground },
            callActiveProvider = {
                callController.state.value !is
                    com.tuxunchat.android.data.CallState.Idle
            }
        )
        // §23.2: when the one-to-one side's supervisor sees the
        // socket (re)connect, the group side catches up too. The
        // lambda reads `groups` lazily — it only ever runs after
        // onCreate has finished wiring everything.
        chat.onReconnected = {
            runCatching { groups.catchUpAfterReconnect() }
        }
        // §55.3 F2: leaving / being removed from / dissolving a
        // group clears its draft too. The lambda reads `drafts`
        // lazily — it only ever runs after onCreate has finished
        // wiring everything (same pattern as onReconnected above).
        groups.onGroupCleared = { gid ->
            runCatching {
                drafts.setDraft(
                    com.tuxunchat.android.data.DraftLogic.groupKey(gid), ""
                )
            }
        }
        // §60 F2: a two-way wipe (§59.14) clears the pair's draft
        // too — the design card lists it as part of applying a
        // wipe. Same lazy-lambda wiring as onGroupCleared above.
        chat.onConversationWiped = { peerId ->
            runCatching {
                drafts.setDraft(
                    com.tuxunchat.android.data.DraftLogic.peerKey(peerId), ""
                )
            }
        }
        // §28.8: every friendships load observes the accepted set
        // for the local new-friend conversation. Guarded by the
        // account scope so a load racing an account switch can
        // never stamp another account's store.
        friends.onFriendshipsLoaded = { rows ->
            val me = friends.myId()
            if (me != null &&
                com.tuxunchat.android.data.AccountScope.currentUid == me
            ) {
                chatStore.noteAcceptedFriends(
                    com.tuxunchat.android.data.Relations.friendIds(me, rows).toSet(),
                    System.currentTimeMillis()
                )
            }
        }
        interactionNotifier = com.tuxunchat.android.util.InteractionNotifier(this)
        interactionNotifier.ensureChannel()
        interactionWatcher = com.tuxunchat.android.data.InteractionWatcher(
            interactionNotifier,
            settings,
            permissionGranted = { notifier.permissionGranted() }
        )
        statuses = com.tuxunchat.android.data.StatusRepository(this)
        tempConvs = com.tuxunchat.android.data.TempRepository()
        reminders = com.tuxunchat.android.data.RemindersStore(this)
        mediaPolicy = com.tuxunchat.android.data.MediaPolicyRepository(
            com.tuxunchat.android.data.ServerFilesRepository(),
            profileRepo
        )
        // §60 F9: persist the quota auto-clean stamp per account
        // so the grace month survives restarts (see the
        // repository's seedAutoCleanedStamp).
        mediaPolicy.onAutoCleanedStamp = { stampMs ->
            settings.persistMediaAutocleanStamp(stampMs)
        }
        // §68 F2: same treatment for the crossing stamp itself —
        // its local mirror is what keeps the grace clock running
        // when a server write fails (see MediaPolicyRepository).
        mediaPolicy.onOverSinceStamp = { stampMs ->
            settings.persistMediaOversinceStamp(stampMs)
        }
        videos = com.tuxunchat.android.data.VideosRepository()
        videoSubs = com.tuxunchat.android.data.VideoSubscriptionsStore(this)
        subscriptions = com.tuxunchat.android.data.SubscriptionsRepository(videoSubs)
        favorites = com.tuxunchat.android.data.FavoritesStore(this)
        stickers = com.tuxunchat.android.data.StickersStore(this)
        drafts = com.tuxunchat.android.data.DraftsStore(this)
        momentsDrafts = com.tuxunchat.android.data.MomentsDraftStore(this)
        pinnedFold = com.tuxunchat.android.data.PinnedFoldStore(this)
        pinnedMessages = com.tuxunchat.android.data.PinnedMessagesStore(this)
        recalledTexts = com.tuxunchat.android.data.RecalledTextsStore(this)
        remarks = com.tuxunchat.android.data.RemarksStore(this)
        tags = com.tuxunchat.android.data.TagsStore(this)
        forwarder = com.tuxunchat.android.data.Forwarder(chat, groups, messageCrypto)
        RemoteImageCache.init(this) { path -> profileRepo.downloadPublicImage(path) }
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                startedActivities++
                inForeground = true
            }

            override fun onActivityStopped(activity: Activity) {
                startedActivities--
                if (startedActivities <= 0) {
                    startedActivities = 0
                    inForeground = false
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        // §118.1: the home-screen icon badge follows the same unread
        // total as the bottom tab badge (muted conversations
        // excluded); zero removes it. The collector starts once —
        // chat and groups are wired by now.
        appScope.launch {
            kotlinx.coroutines.flow.combine(
                chat.totalUnread, groups.totalGroupUnread
            ) { oneToOne, group -> oneToOne + group }
                .collect { total ->
                    com.tuxunchat.android.util.LauncherBadge.apply(
                        this@TuxunChatApp, total
                    )
                }
        }
        // §139.3 F1: the call foreground service follows the call
        // state — a real call holds the mic (and the camera) in
        // the background; a screen-share-only session (§79) never
        // starts it, and the service stops when the call ends.
        // The collector starts once, next to the badge collector.
        // A start can still be refused by the platform when the
        // app is backgrounded outside an exemption window — the
        // call then continues exactly as before this version, so
        // the failure is swallowed, never thrown.
        appScope.launch {
            callController.state.collect { state ->
                if (CallForegroundLogic.shouldRun(state)) {
                    runCatching {
                        ContextCompat.startForegroundService(
                            this@TuxunChatApp,
                            Intent(
                                this@TuxunChatApp,
                                CallForegroundService::class.java
                            )
                        )
                    }
                } else {
                    runCatching {
                        stopService(
                            Intent(
                                this@TuxunChatApp,
                                CallForegroundService::class.java
                            )
                        )
                    }
                }
                // §165 F1: a Realtime invite that lands while the
                // app is backgrounded must still ring — the page's
                // ringtone only runs while composed, and the FCM
                // sender that owns the other ring path is not
                // built yet. The full-screen call notification is
                // the only door; the notifier itself no-ops
                // without the notification permission, and the
                // name resolves cache-first (§120) — null falls
                // back to the generic "来电" title and still rings.
                if (CallForegroundLogic.shouldRingBackgroundCall(state, inForeground)) {
                    val incoming =
                        state as com.tuxunchat.android.data.CallState.Incoming
                    val name = runCatching {
                        val outcome = friends.profileById(incoming.peerId)
                        (outcome as? com.tuxunchat.android.data.RepoOutcome.Ok)
                            ?.value?.let { displayName(it) }
                    }.getOrNull()
                    runCatching {
                        com.tuxunchat.android.util.IncomingCallNotifier(
                            this@TuxunChatApp
                        ).notifyIncomingCall(incoming.peerId, name, incoming.video)
                    }
                }
            }
        }
    }
}
