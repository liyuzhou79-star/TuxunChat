// Top-level build file
plugins {
    id("com.android.application") version "9.5.3" apply false
    id("org.jetbrains.kotlin.android") version "2.4.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.4.21" apply false
    // §119: FCM system push — the google-services plugin reads
    // app/google-services.json (Firebase project Tuxun / tuxun79).
    // Version 4.6.0 is the latest in Firebase's 2026-11-19 notes.
    id("com.google.gms.google-services") version "4.6.0" apply false
}
