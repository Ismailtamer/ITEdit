import org.gradle.api.GradleException
import org.gradle.api.tasks.CacheableTask
import java.net.URI
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import javax.inject.Inject

plugins {
    alias(libs.plugins.android.library)
}

/**
 * Downloads the sherpa-onnx prebuilt Android libraries (Apache-2.0) for the pinned version and keeps the arm64
 * ones. Logs each library's ELF segment alignment so 16 KB page support can be checked in the CI log.
 */
@CacheableTask
abstract class FetchSherpaLibs @Inject constructor(
    private val archives: ArchiveOperations,
    private val files: FileSystemOperations,
) : DefaultTask() {
    @get:Input abstract val version: Property<String>
    @get:Input abstract val sha256: Property<String>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun fetch() {
        val v = version.get()
        val tar = temporaryDir.resolve("sherpa-onnx-android.tar.bz2")
        val url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$v/sherpa-onnx-v$v-android.tar.bz2"
        URI(url).toURL().openStream().use { input -> tar.outputStream().use { input.copyTo(it) } }
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(8192)
        tar.inputStream().use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                if (read > 0) digest.update(buffer, 0, read)
            }
        }
        val actualSha256 = digest.digest().joinToString("") { "%02x".format(it) }
        val expectedSha256 = sha256.get().lowercase()
        if (actualSha256 != expectedSha256) {
            tar.delete()
            throw GradleException("sherpa-onnx SHA-256 mismatch: expected $expectedSha256, got $actualSha256")
        }
        files.sync {
            from(archives.tarTree(archives.bzip2(tar))) {
                include("**/arm64-v8a/*.so")
                eachFile { path = "arm64-v8a/$name" }
            }
            includeEmptyDirs = false
            into(outputDir)
        }
        tar.delete()
        outputDir.get().asFile.resolve("arm64-v8a").listFiles().orEmpty().forEach { so ->
            val b = ByteBuffer.wrap(so.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
            val phoff = b.getLong(0x20).toInt()
            val size = b.getShort(0x36).toInt()
            val aligns = (0 until b.getShort(0x38).toInt()).map { phoff + it * size }
                .filter { b.getInt(it) == 1 }.map { b.getLong(it + 0x30) }
            logger.lifecycle("sherpa-onnx ${so.name}: ${so.length() / 1024} KB, LOAD align ${aligns.minOrNull()}")
        }
    }
}

val fetchSherpaLibs = tasks.register<FetchSherpaLibs>("fetchSherpaLibs") {
    version.set(libs.versions.sherpaOnnx)
    sha256.set(libs.versions.sherpaOnnxSha256)
    outputDir.set(layout.buildDirectory.dir("sherpa/jniLibs"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.jniLibs?.addGeneratedSourceDirectory(fetchSherpaLibs, FetchSherpaLibs::outputDir)
    }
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
                arguments += listOf(
                    "-DANDROID_STL=c++_static",
                    "-DWHISPER_CPP_TAG=${libs.versions.whisperCpp.get()}",
                    "-DWHISPER_CPP_SHA256=${libs.versions.whisperCppSha256.get()}",
                )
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
    testImplementation(libs.junit)
}
