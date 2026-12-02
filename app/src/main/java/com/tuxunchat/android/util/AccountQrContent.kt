package com.tuxunchat.android.util

import com.tuxunchat.android.crypto.AccountCodeLogic

/**
 * The two account-key QR shapes (design card §75.2, §75.5).
 *
 * Both ride the app's own scheme next to the friend code
 * (`tuxunchat://user/<id>`) but on paths of their own, and the
 * three parsers are mutually exclusive by construction: the
 * friend parser only accepts the `user/` path, these only accept
 * theirs. A scanner (ours or TuxunQR) can therefore never mistake
 * a key for a person or a login code for a key.
 *
 * Key code:   `tuxunchat://key/<32 digits>` — the code itself,
 *             no extra password; the picture IS the key.
 * Login code: `tuxunchat://login/<sealed blob>` — a [com.tuxunchat
 *             .android.crypto.KeyBackup] blob (Base64) holding the
 *             login credential plus the account code, sealed with
 *             the user-set code password (see LoginQrLogic).
 */
object KeyQrContent {

    const val PREFIX = "tuxunchat://key/"

    fun build(code: String): String = PREFIX + code

    /** The 32-digit code when [content] is one of our key codes. */
    fun parseCode(content: String): String? {
        val text = content.trim()
        if (!text.startsWith(PREFIX)) return null
        return AccountCodeLogic.normalize(text.removePrefix(PREFIX))
    }

    fun isOurs(content: String): Boolean = parseCode(content) != null
}

object LoginQrContent {

    const val PREFIX = "tuxunchat://login/"

    fun build(sealedBlob: String): String = PREFIX + sealedBlob.trim()

    /** The sealed payload when [content] is one of our login codes. */
    fun parseSealed(content: String): String? {
        val text = content.trim()
        if (!text.startsWith(PREFIX)) return null
        val blob = text.removePrefix(PREFIX).trim()
        // A KeyBackup blob is standard Base64 (alphabet includes
        // '+' and '/' — both are legitimate payload characters);
        // anything outside the Base64 alphabet is not one of ours.
        if (blob.isEmpty() || !blob.all {
                it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' ||
                    it == '+' || it == '/' || it == '='
            }
        ) {
            return null
        }
        return blob
    }

    fun isOurs(content: String): Boolean = parseSealed(content) != null
}
