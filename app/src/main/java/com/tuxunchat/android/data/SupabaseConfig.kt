package com.tuxunchat.android.data

/**
 * Single place that holds the backend connection settings.
 *
 * The publishable (anon) key is a public client key by design: it is
 * meant to ship inside the app, and all data access is gated by the
 * row-level security rules on the server. Until the real key is pasted
 * here the app runs in "not configured" mode and account actions fail
 * gracefully with a plain-language message instead of crashing.
 */
object SupabaseConfig {
    const val URL: String = "https://wauzvnboblhmqgwudhiz.supabase.co"
    const val PUBLISHABLE_KEY: String = "sb_publishable_oR0pkOgy1ggOBe4jNG0Whw_mzDcXFrI"

    private const val PLACEHOLDER: String = "PASTE_PUBLISHABLE_KEY"

    val isConfigured: Boolean
        get() = isKeyConfigured(PUBLISHABLE_KEY)

    fun isKeyConfigured(key: String): Boolean =
        key.isNotBlank() && key != PLACEHOLDER && key.length >= 20
}
