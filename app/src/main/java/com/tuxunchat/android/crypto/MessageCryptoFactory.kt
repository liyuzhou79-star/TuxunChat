package com.tuxunchat.android.crypto

import com.goterl.lazysodium.LazySodiumAndroid
import com.goterl.lazysodium.SodiumAndroid

/** Builds the production [MessageCrypto] on the Android libsodium binding. */
object MessageCryptoFactory {

    fun create(): MessageCrypto {
        val lazy = LazySodiumAndroid(SodiumAndroid())
        return MessageCrypto(lazy.sodium)
    }
}
