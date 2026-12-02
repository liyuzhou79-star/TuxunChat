package com.tuxunchat.android.data

/**
 * One-shot hand-off buses for the map pages (§76.6), same shape as
 * ChatJumpBus: a chat page parks what the map page needs, the map
 * page consumes it on entry. Nothing persists; a process death
 * simply lands the map page on its empty state.
 */
object LocationPickBus {

    sealed interface Target {
        data class Peer(val id: String) : Target
        data class Group(val id: String) : Target
    }

    @Volatile
    private var target: Target? = null

    fun set(value: Target) {
        target = value
    }

    fun consume(): Target? {
        val value = target
        target = null
        return value
    }
}

/** The location a tap on a location bubble asked to view. */
object LocationViewBus {

    @Volatile
    private var data: LocationData? = null

    fun set(value: LocationData) {
        data = value
    }

    fun consume(): LocationData? {
        val value = data
        data = null
        return value
    }
}
