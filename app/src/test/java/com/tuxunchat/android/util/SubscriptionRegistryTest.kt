package com.tuxunchat.android.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Realtime subscription idempotence (§27.2): the first subscribe
 * for an account goes through, repeats are refused — subscribing
 * twice on one cached channel is what threw
 * "You cannot call postgresChangeFlow after joining the channel"
 * on every re-login in v2.1.1.
 */
class SubscriptionRegistryTest {

    @Test
    fun firstRegisterPassesRepeatIsRefused() {
        val registry = SubscriptionRegistry()
        assertTrue(registry.register("alice"))
        assertFalse(registry.register("alice"))
        assertTrue(registry.isRegistered("alice"))
    }

    @Test
    fun accountsAreIndependent() {
        val registry = SubscriptionRegistry()
        assertTrue(registry.register("alice"))
        assertTrue(registry.register("bob"))
        assertFalse(registry.register("bob"))
        assertFalse(registry.isRegistered("carol"))
    }

    @Test
    fun unregisterAllowsARetry() {
        val registry = SubscriptionRegistry()
        assertTrue(registry.register("alice"))
        registry.unregister("alice")
        assertFalse(registry.isRegistered("alice"))
        assertTrue(registry.register("alice"))
    }

    @Test
    fun clearDropsEverything() {
        val registry = SubscriptionRegistry()
        registry.register("alice")
        registry.register("bob")
        registry.clear()
        assertTrue(registry.register("alice"))
        assertTrue(registry.register("bob"))
    }
}
