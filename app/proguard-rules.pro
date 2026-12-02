# kotlinx.serialization: keep serializers of our own models.
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod
-keep @kotlinx.serialization.Serializable class com.tuxunchat.android.** { *; }
-keep class com.tuxunchat.android.**$$serializer { *; }
-keep class kotlinx.serialization.** { *; }
-dontwarn kotlinx.serialization.**

# Supabase / Ktor.
-dontwarn io.github.jan.supabase.**
-dontwarn io.ktor.**

# ZXing core is plain Java; CameraX ships its own consumer rules.
-dontwarn com.google.zxing.**

# Lazysodium + JNA: native bindings look classes up by name.
-keep class com.goterl.lazysodium.** { *; }
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.Library { *; }
-dontwarn com.sun.jna.**
-dontwarn com.goterl.lazysodium.**
# zxing-cpp wrapper (§82.1): its own consumer rule, carried over
# with the vendored BarcodeReader.kt — JNI looks these up by name.
-keep class zxingcpp.** { *; }
