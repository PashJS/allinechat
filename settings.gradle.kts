pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "0.10.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // LiveKit (WatchTogether voice) depends on audioswitch, published only on
        // JitPack. Scoped to that one group so nothing else resolves from there.
        maven {
            url = uri("https://jitpack.io")
            content { includeGroup("com.github.davidliu") }
        }
    }
}
rootProject.name = "AllineChat"
include(":app")
// Standalone staff app for the Alline Advice support inbox — separate
// applicationId, separate install, separate credential from the consumer
// chat app. Lives in the same Gradle project purely for build-tooling
// convenience (shared wrapper/plugin versions); it produces its own APK.
include(":advice")
// Our own Liquid Glass engine, which :app draws all its glass with, and a standalone app
// (liquid_preview.apk) that shows it next to Kyant's glass.
include(":liquidglass")
include(":liquidpreview")
