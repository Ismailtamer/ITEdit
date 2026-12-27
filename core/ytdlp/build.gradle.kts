plugins {
    alias(libs.plugins.android.library)
}

// On-device page-link downloader: yt-dlp inside youtubedl-android (GPL-3.0, same engine as Seal and YTDLnis).
// The library's FFmpeg module is NOT used: separate video/audio streams are joined with core:ffmpeg (stream copy).
android {
    namespace = "dev.itedit.core.ytdlp"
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
    api(project(":core:ai"))
    implementation(project(":core:ffmpeg"))
    implementation(libs.youtubedl.android.library)
    implementation(libs.kotlinx.coroutines.android)
}
