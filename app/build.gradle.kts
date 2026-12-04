plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    // §119: FCM system push (Firebase project Tuxun / tuxun79).
    id("com.google.gms.google-services")
}

android {
    namespace = "com.tuxunchat.android"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "com.tuxunchat.android"
        minSdk = 29
        targetSdk = 36
        versionCode = 155
        versionName = "2.3.103"
    }

    // §73.7 introduced a "twin" edition (same app under a second
    // applicationId for two-account testing); §78.3 retired it on
    // the owner's order (2026-12-03) — from v2.3.20 only the main
    // package shipped. §162 revived it on the owner's order
    // (2026-12-04): the twin flavor is back, same app under
    // com.tuxunchat.android2, no FCM, twin ships arm64 only as a
    // Release attachment. The edition dimension and the "standard"
    // flavor stay so variant and CI task names
    // (testStandardDebugUnitTest, standard/release outputs) do
    // not move.
    flavorDimensions += "edition"
    productFlavors {
        create("standard") {
            dimension = "edition"
        }
        create("twin") {
            dimension = "edition"
            applicationId = "com.tuxunchat.android2"
        }
    }

    // Pinned signing for every build: the keystore committed at
    // tools/test-signing.keystore is a throwaway TEST key (alias
    // "tuxuntest"). Pinning it explicitly means every CI build is
    // signed with the same certificate, so versions can always be
    // installed over each other. The CI workflow asserts the built
    // APK's certificate SHA-256 against this key's fingerprint.
    signingConfigs {
        create("testPin") {
            storeFile = rootProject.file("tools/test-signing.keystore")
            storePassword = "tuxunchat"
            keyAlias = "tuxuntest"
            keyPassword = "tuxunchat"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("testPin")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("testPin")
        }
    }

    // Deliverable APKs are per-ABI so the arm64 build can be shipped
    // on its own.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources {
            excludes += "DebugProbesKt.bin"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.11.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.navigation:navigation-compose:2.10.2")
    implementation("androidx.datastore:datastore-preferences:1.2.1")
    // EXIF orientation reading for the photo pipeline (ImageShrink).
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    // Supabase Kotlin SDK (versions locked).
    val supabase = "3.9.0"
    implementation("io.github.jan-tennert.supabase:auth-kt:$supabase")
    implementation("io.github.jan-tennert.supabase:postgrest-kt:$supabase")
    implementation("io.github.jan-tennert.supabase:realtime-kt:$supabase")
    implementation("io.github.jan-tennert.supabase:storage-kt:$supabase")
    implementation("io.ktor:ktor-client-okhttp:3.6.0")

    // libsodium via Lazysodium (mature binding; no hand-rolled crypto).
    implementation("com.goterl:lazysodium-android:5.2.0@aar")
    implementation("net.java.dev.jna:jna:5.14.0@aar")

    // WebRTC for 1:1 voice/video calls (§18.16); Stream's maintained
    // fork of the official Android SDK, classic org.webrtc API.
    implementation("io.getstream:stream-webrtc-android:1.3.9")
    implementation("androidx.biometric:biometric:1.1.0")

    // §118.1: home-screen launcher badge (unread count on the app
    // icon). The AAR merges its own manifest entries.
    implementation("me.leolin:ShortcutBadger:1.1.22@aar")

    // §119: Firebase Cloud Messaging — system push so messages and
    // calls arrive even after the system kills the app. BoM 35.2.0
    // is the latest in Firebase's 2026-11-19 release notes; only
    // firebase-messaging is pulled in (no Analytics, no Crashlytics).
    implementation(platform("com.google.firebase:firebase-bom:35.2.0"))
    implementation("com.google.firebase:firebase-messaging")

    // QR codes: ZXing core encodes and decodes; CameraX feeds it frames.
    implementation("com.google.zxing:core:3.5.3")
    // §76.6: OpenStreetMap via osmdroid — open source, no key, no
    // account, no commercial SDK. Tiles download from OSM's public
    // tile servers at view time (the picker/viewer pages say so).
    implementation("org.osmdroid:osmdroid-android:6.1.20")

    // zxing-cpp 3.0.2 (§82.1): the native reader is the scan
    // surfaces' primary engine, the Java chain above its
    // fallback. Since 2.3.21 it is built in-house from the
    // pinned source tarball (tools/build-zxing-native.sh,
    // QR reader only) instead of the published AAR; the Kotlin
    // wrapper is vendored at src/main/java/zxingcpp and the
    // .so lands in src/main/jniLibs via CI, never committed.
    val camerax = "1.4.2"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")

    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
    // Desktop libsodium so unit tests can run real crypto roundtrips
    // (the Android AAR's classes need Java 21, hence CI on JDK 21).
    testImplementation("com.goterl:lazysodium-java:5.2.0")
    testImplementation("net.java.dev.jna:jna:5.17.0")
}

// §162: the twin flavor has no Firebase client (no FCM — same as
// v2.3.19, which predates the google-services plugin §119). The
// plugin fails the twin build with "No matching client found for
// package name 'com.tuxunchat.android2'". Skip its per-variant
// tasks for twin only; the twin APK ships without google-services
// values. Safe at runtime: no code path calls
// FirebaseMessaging.getInstance() — the only Firebase touchpoint
// is TuxunMessagingService.onNewToken, which never fires without
// an initialized FirebaseApp, and the FirebaseInitProvider no-op
// (logs only) when the values are absent. Do NOT "fix" this by
// inventing a client entry in google-services.json — the twin app
// is not registered in the Firebase project.
tasks.configureEach {
    if (name.startsWith("processTwin") && name.endsWith("GoogleServices")) {
        enabled = false
    }
}
