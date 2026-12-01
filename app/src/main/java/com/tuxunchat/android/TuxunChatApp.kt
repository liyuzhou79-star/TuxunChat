package com.tuxunchat.android

import android.app.Application
import com.tuxunchat.android.crypto.KeyVault
import com.tuxunchat.android.crypto.LazysodiumIdentityKeyGenerator
import com.tuxunchat.android.data.AuthRepository
import com.tuxunchat.android.data.FriendsRepository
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

    override fun onCreate() {
        super.onCreate()
        settings = SettingsStore(this)
        haptics = Haptics(this)
        keyVault = KeyVault(this)
        auth = AuthRepository(LazysodiumIdentityKeyGenerator(), keyVault)
        friends = FriendsRepository()
    }
}
