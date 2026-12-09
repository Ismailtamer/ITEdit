plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "dev.itedit.core.media"
    compileSdk {
        version = release(libs.versions.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.compileSdkMinor.get().toInt()
        }
    }
    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":core:project"))
    implementation(libs.kotlinx.coroutines.android)
    api(libs.media3.transformer)
    api(libs.media3.common)
    implementation(libs.media3.effect)
    implementation(libs.media3.exoplayer)
}
