package com.tuxunchat.android.data

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.realtime.Realtime
import io.github.jan.supabase.storage.Storage
import kotlin.time.Duration.Companion.seconds

/**
 * Lazily built Supabase client. Null while [SupabaseConfig] still holds
 * the placeholder key, so the whole app can run (and be reviewed)
 * without a configured backend.
 */
object Backend {

    val client: SupabaseClient? by lazy {
        if (!SupabaseConfig.isConfigured) {
            null
        } else {
            createSupabaseClient(
                supabaseUrl = SupabaseConfig.URL,
                supabaseKey = SupabaseConfig.PUBLISHABLE_KEY
            ) {
                // §49 F1: the whole-request deadline, written down
                // here instead of inherited invisibly. The SDK
                // default is 10 s for EVERY request — a 25 MB video
                // upload on a slow uplink could never finish inside
                // it, and every retry died the same way. 300 s only
                // ever binds a transfer that keeps moving: a dead
                // or stalled connection is still cut in ~10 s by
                // the engine's connect/read inactivity timeouts,
                // which the SDK leaves at the OkHttp defaults.
                requestTimeout = 300.seconds
                install(Auth)
                install(Postgrest)
                install(Realtime)
                install(Storage)
            }
        }
    }

    val isReady: Boolean
        get() = client != null
}
