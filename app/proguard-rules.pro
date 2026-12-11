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
