package com.tuxunchat.android.util

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * One-shot bus for launcher-shortcut intents (§18.13): MainActivity
 * drops the shortcut name here; AppRoot consumes it once the main
 * UI is up and navigates. Values: "scan" / "my_qr" / "self_chat".
 */
object ShortcutBus {
    val pending = MutableStateFlow<String?>(null)
}
