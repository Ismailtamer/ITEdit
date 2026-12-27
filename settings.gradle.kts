pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "ITEdit"

include(":app")
include(":core:timeline")
include(":core:subtitle")
// Phase 1 modules are added as they are implemented (see docs/PHASE-1.md):
include(":core:project")
include(":core:storage")
include(":core:media")
include(":core:whisper")
include(":core:ai")
include(":core:ffmpeg")
include(":core:ytdlp")
include(":feature:editor")
