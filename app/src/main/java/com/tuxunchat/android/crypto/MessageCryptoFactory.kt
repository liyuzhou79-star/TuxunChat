package com.tuxunchat.android.crypto

import com.goterl.lazysodium.LazySodiumAndroid
import com.goterl.lazysodium.Sodium
import com.goterl.lazysodium.SodiumAndroid

/** Builds the production crypto helpers on the Android libsodium binding. */
object MessageCryptoFactory {

    /** The shared libsodium handle (one binding instance per call is fine). */
    fun sodium(): Sodium {
        val lazy = LazySodiumAndroid(SodiumAndroid())
        return lazy.sodium
    }

    fun create(): MessageCrypto = MessageCrypto(sodium())

    fun createExportCrypto(): ChatExportCrypto = ChatExportCrypto(sodium())
}
