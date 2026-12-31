# Keep kotlinx.serialization generated serializers (used by project bundles from Phase 1).
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class **$$serializer { *; }
-keepclasseswithmembers class dev.itedit.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Room creates each database's generated <Name>_Impl by reflection. R8 removed WorkManager's WorkDatabase_Impl
# (WorkManager arrives transitively and starts with the app), so every launch crashed (v0.1.2xx, Dec 2026).
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-keep class * extends androidx.room3.RoomDatabase { <init>(); }

# yt-dlp for Android (core:ytdlp): started by reflection-heavy Jackson mapping and native process helpers.
-keep class com.yausername.** { *; }
-keep class com.fasterxml.jackson.** { *; }
-dontwarn com.fasterxml.jackson.databind.**
-dontwarn java.beans.**
-dontwarn org.w3c.dom.bootstrap.**

# MediaPipe Mask Tracker (EdgeTAM): its JNI code looks up the Java classes and methods by name. The data transport
# (telemetry) and language-model libraries are excluded from the build on purpose, so their references are not an error.
-keep class com.google.mediapipe.** { *; }
-keep class com.google.protobuf.** { *; }
-dontwarn com.google.android.datatransport.**
-dontwarn com.google.ai.edge.litertlm.**
-dontwarn com.google.auto.value.**
-dontwarn com.google.mediapipe.proto.**

# DeepFilterNet (AI noise cancel): the native library finds this class and its methods by name.
-keep class com.rikorose.deepfilternet.** { *; }
-dontwarn com.kaleyra.noise_filter.**
