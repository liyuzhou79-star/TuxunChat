package com.tuxunchat.android

import android.app.Application
import com.tuxunchat.android.crypto.KeyVault
import com.tuxunchat.android.crypto.LazysodiumIdentityKeyGenerator
import com.tuxunchat.android.crypto.MessageCrypto
import com.tuxunchat.android.crypto.MessageCryptoFactory
import com.tuxunchat.android.data.AuthRepository
import com.tuxunchat.android.data.ChatRepository
import com.tuxunchat.android.data.FriendsRepository
import com.tuxunchat.android.data.LocalChatStore
import com.tuxunchat.android.data.MomentsRepository
import com.tuxunchat.android.settings.SettingsStore
import com.tuxunchat.android.util.Haptics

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
    lateinit var moments: MomentsRepository
        private set

    val messageCrypto: MessageCrypto by lazy { MessageCryptoFactory.create() }

    override fun onCreate() {
        super.onCreate()
        settings = SettingsStore(this)
        haptics = Haptics(this)
        keyVault = KeyVault(this)
        auth = AuthRepository(LazysodiumIdentityKeyGenerator(), keyVault)
        friends = FriendsRepository()
        chatStore = LocalChatStore(this)
        chatStore.loadAsync()
        chat = ChatRepository(chatStore, keyVault, messageCrypto, friends, this)
        moments = MomentsRepository()
    }
}
