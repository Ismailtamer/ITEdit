# Keep kotlinx.serialization generated serializers (used by project bundles from Phase 1).
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class **$$serializer { *; }
-keepclasseswithmembers class dev.itedit.** {
    kotlinx.serialization.KSerializer serializer(...);
}
