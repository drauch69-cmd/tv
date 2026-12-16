pluginManagement {
    repositories {
        google()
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

rootProject.name = "StreamLink"
include(":app")
// Pure Kotlin rules (no Android code), shared by the apps. Agent sessions have no Android SDK: they build and test
// it alone with `gradle -p core test` (core/settings.gradle.kts makes it a build of its own there).
include(":core")
