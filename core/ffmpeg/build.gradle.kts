plugins {
    alias(libs.plugins.android.library)
}

// FFmpeg behind a small interface (P2-08): formats Media3 can't write, reverse and stabilize (P2-18).
// Library: dev.ffmpegkit-maintained ffmpeg-kit-full, the LGPL build of the maintained FFmpegKit fork (chosen by
// Ismail 2026-12-09). Not the retired com.arthenica artifacts (AGENTS.md rule 3).
android {
    namespace = "dev.itedit.core.ffmpeg"
    compileSdk {
        version = release(libs.versions.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.compileSdkMinor.get().toInt()
        }
    }
    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
    }
    lint {
        abortOnError = true
        checkReleaseBuilds = false
        disable += setOf("NewerVersionAvailable", "GradleDependency", "AndroidGradlePluginVersion", "OldTargetApi")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":core:project"))
    implementation(libs.ffmpeg.kit.full)
    implementation(libs.kotlinx.coroutines.android)
}
