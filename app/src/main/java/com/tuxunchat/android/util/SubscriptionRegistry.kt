package com.tuxunchat.android.util

/**
 * Per-account realtime subscription registry (design card §27.2).
 *
 * supabase-kt caches channels by name, and a channel that has
 * already joined refuses new postgresChangeFlow calls with an
 * IllegalStateException. Subscriptions are therefore registered
 * once per account for the life of the process: [register] returns
 * true only for the first caller, and every later call for the
 * same account is a no-op — the live subscription (whose collectors
 * already drop events for accounts that are not current) simply
 * keeps working when its account comes back.
 *
 * Pure and unit-tested; the repositories own the actual channels.
 */
class SubscriptionRegistry {

    private val accounts = mutableSetOf<String>()

    /** True when this call is the first registration for [account]. */
    @Synchronized
    fun register(account: String): Boolean = accounts.add(account)

    @Synchronized
    fun isRegistered(account: String): Boolean = account in accounts

    @Synchronized
    fun unregister(account: String) {
        accounts.remove(account)
    }

    @Synchronized
    fun clear() {
        accounts.clear()
    }
}
