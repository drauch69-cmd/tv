// Used only when :core is built on its own (`gradle -p core test`), e.g. in an agent session with no Android SDK.
// The normal build (repository root) includes :core as a subproject and ignores this file.
pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
    plugins {
        id("org.jetbrains.kotlin.jvm") version "2.2.0"
    }
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

rootProject.name = "core"
