plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "dev.itedit.core.whisper"
    compileSdk {
        version = release(libs.versions.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.compileSdkMinor.get().toInt()
        }
    }
    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
        consumerProguardFiles("consumer-rules.pro")
        // whisper.cpp is only fast enough on 64-bit ARM (docs/ARCHITECTURE.md).
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_STL=c++_static", "-DWHISPER_CPP_TAG=${libs.versions.whisperCpp.get()}")
            }
        }
    }
    externalNativeBuild {
        cmake { path = file("src/main/cpp/CMakeLists.txt") }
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
    implementation(libs.kotlinx.coroutines.android)
}
