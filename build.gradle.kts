// Root build file: declare plugins once, apply them in modules.
// AGP 9 uses built-in Kotlin: do NOT add org.jetbrains.kotlin.android anywhere.
// Declaring the Kotlin compose plugin here aligns the Kotlin Gradle Plugin version
// with libs.versions.toml "kotlin" for every module.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.room3) apply false
    alias(libs.plugins.paparazzi) apply false
}
