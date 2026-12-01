package com.tuxunchat.android

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.tuxunchat.android.crypto.GroupKeyVault
import com.tuxunchat.android.crypto.KeyVault
import com.tuxunchat.android.crypto.LazysodiumIdentityKeyGenerator
import com.tuxunchat.android.crypto.MessageCrypto
import com.tuxunchat.android.crypto.MessageCryptoFactory
import com.tuxunchat.android.data.AuthRepository
import com.tuxunchat.android.data.ChatRepository
import com.tuxunchat.android.data.FriendsRepository
import com.tuxunchat.android.data.GroupRepository
import com.tuxunchat.android.data.GroupStore
import com.tuxunchat.android.data.LocalChatStore
import com.tuxunchat.android.data.MomentsRepository
import com.tuxunchat.android.data.ProfileRepository
import com.tuxunchat.android.settings.SettingsStore
import com.tuxunchat.android.ui.common.RemoteImageCache
import com.tuxunchat.android.util.Haptics
import com.tuxunchat.android.util.MessageNotifier
import java.io.File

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
    lateinit var friends: FriendsRepository
        private set
    lateinit var chatStore: LocalChatStore
        private set
    lateinit var chat: ChatRepository
        private set
    lateinit var groupStore: GroupStore
        private set
    lateinit var groupKeyVault: GroupKeyVault
        private set
    lateinit var groups: GroupRepository
        private set
    lateinit var moments: MomentsRepository
        private set
    lateinit var favorites: com.tuxunchat.android.data.FavoritesStore
        private set
    lateinit var forwarder: com.tuxunchat.android.data.Forwarder
        private set
    lateinit var profileRepo: ProfileRepository
        private set
    lateinit var notifier: MessageNotifier
        private set
    lateinit var voicePlayer: com.tuxunchat.android.util.VoicePlayer
        private set

    /** True while any activity of this app is started (foreground). */
    @Volatile
    var inForeground: Boolean = false
        private set

    private var startedActivities = 0

    val messageCrypto: MessageCrypto by lazy { MessageCryptoFactory.create() }

    /** Where the on-device-only avatar photo lives (upload fallback). */
    fun localAvatarFile(): File = File(filesDir, "local_avatar.jpg")

    override fun onCreate() {
        super.onCreate()
        settings = SettingsStore(this)
        haptics = Haptics(this)
        keyVault = KeyVault(this)
        auth = AuthRepository(LazysodiumIdentityKeyGenerator(), keyVault)
        friends = FriendsRepository()
        chatStore = LocalChatStore(this)
        chatStore.loadAsync()
        moments = MomentsRepository()
        profileRepo = ProfileRepository()
        notifier = MessageNotifier(this)
        notifier.ensureChannel()
        chat = ChatRepository(
            chatStore, keyVault, messageCrypto, friends, this,
            notifier = notifier,
            settings = settings,
            isForeground = { inForeground }
        )
        voicePlayer = com.tuxunchat.android.util.VoicePlayer()
        groupStore = GroupStore(this)
        groupStore.loadAsync()
        groupKeyVault = GroupKeyVault(this)
        groups = GroupRepository(
            groupStore, groupKeyVault, keyVault, messageCrypto, friends, this,
            notifier = notifier,
            settings = settings,
            isForeground = { inForeground }
        )
        favorites = com.tuxunchat.android.data.FavoritesStore(this)
        favorites.loadAsync()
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
    }
}
