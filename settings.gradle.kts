rootProject.name = "Yfuse"

pluginManagement {
    // Both Kotlin plugin markers point to this module. Resolve the pinned implementation directly
    // so a missing marker on a cold runner cannot stop Android or JVM compilation.
    resolutionStrategy {
        eachPlugin {
            if (requested.id.id in setOf("org.jetbrains.kotlin.multiplatform", "org.jetbrains.kotlin.jvm")) {
                requested.version?.let { version -> useModule("org.jetbrains.kotlin:kotlin-gradle-plugin:$version") }
            }
        }
    }
    repositories {
        // Resolve Plugin Portal-only coordinates at their publisher before contacting Central.
        gradlePluginPortal {
            name = "GradlePluginPortalPlugins"
            content {
                includeGroup("org.gradle.toolchains.foojay-resolver-convention")
                includeGroup("org.gradle.toolchains")
                includeGroup("org.jlleitschuh.gradle.ktlint")
                includeGroup("org.jlleitschuh.gradle")
            }
        }
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
                includeGroup("org.chromium.net")
            }
        }
        if (System.getenv("GITHUB_ACTIONS") == "true") {
            // Hosted runners share Maven Central's IP rate limit across unrelated builds.
            maven("https://maven-central.storage-download.googleapis.com/maven2/")
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    // Every module declares `jvmToolchain(17)`. Without a toolchain resolver a machine (or CI
    // image) that lacks a local JDK 17 fails at configuration time instead of provisioning one.
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
                includeGroup("org.chromium.net")
            }
        }
        if (System.getenv("GITHUB_ACTIONS") == "true") {
            // Hosted runners share Maven Central's IP rate limit across unrelated builds.
            maven("https://maven-central.storage-download.googleapis.com/maven2/")
        }
        mavenCentral()
    }
}

include(":composeApp")
// App shells own packaging; KMP libraries own the existing shared source trees.
include(":phoneShared")
include(":tvShared")
include(":tvApp")
include(":macrobenchmark")
include(":watchTogetherProtocol")
include(":yfuseBackendClient")
include(":watchTogetherServer")
