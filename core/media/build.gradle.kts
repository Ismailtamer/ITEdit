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
    lint {
        // Any lint error fails CI (P1-11). Version nags are Dependabot's job; targetSdk is chosen on purpose.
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
    api(libs.media3.transformer)
    api(libs.media3.common)
    implementation(libs.media3.effect)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.inspector)
    implementation(libs.lottie)
    implementation(libs.litert)
    implementation(libs.litert.gpu)
    // LiteRT-LM pulls the litert runtime twice (plain and ynnpack build): keep only the plain one ITEdit already uses.
    implementation(libs.litertlm.android) {
        exclude(group = "com.google.ai.edge.litert", module = "litert-ynnpack")
    }
    // EdgeTAM Mask Tracker. No telemetry (hard rule 1): Google's data transport libraries are left out, and nothing in the
    // Java code of the task refers to them. The language-model runtime is only used by other MediaPipe tasks.
    implementation(libs.mediapipe.tasks.vision) {
        exclude(group = "com.google.android.datatransport")
        exclude(group = "com.google.ai.edge.litertlm")
    }
    testImplementation(libs.junit)
}
