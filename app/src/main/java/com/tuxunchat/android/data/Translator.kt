package com.tuxunchat.android.data

/**
 * Message translation (§59.6). The privacy rule is absolute:
 * plaintext NEVER leaves the device for an unapproved third
 * party, so the only acceptable engines are on-device ones.
 * Android exposes no arbitrary-text on-device translation API,
 * and ML Kit's on-device models ride on Google Play services,
 * which the target devices (domestic ROMs) do not have — so the
 * probe honestly reports "unavailable" today and the UI says so
 * in plain words. The day an approved on-device engine exists,
 * it plugs in behind this interface without touching the UI.
 */
interface Translator {
    /** True when an on-device engine can translate right now. */
    fun available(): Boolean

    /** Translates [text] into [targetLanguageTag] (BCP-47); null on failure. */
    suspend fun translate(text: String, targetLanguageTag: String): String?
}

/** The honest built-in: no approved on-device engine on these devices. */
object NoDeviceTranslator : Translator {
    override fun available(): Boolean = false
    override suspend fun translate(text: String, targetLanguageTag: String): String? = null
}
