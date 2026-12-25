import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import java.util.Properties

plugins {
    kotlin("jvm") version "2.5.0"
    id("org.jetbrains.compose") version "1.13.0"
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0"
    kotlin("plugin.serialization") version "2.5.0"
}

val rootVersionProps =
    Properties().apply {
        val file = rootProject.file("../version.properties")
        if (file.isFile) {
            file.inputStream().use(::load)
        }
    }

val appVersionName: String =
    providers
        .gradleProperty("yfuseVersionName")
        .orNull
        ?.trim()
        ?.takeIf(String::isNotEmpty)
        ?: rootVersionProps.getProperty("VERSION_NAME")?.trim()?.takeIf(String::isNotEmpty)
        ?: "3.1.1"

val appVersionCode: String =
    providers
        .gradleProperty("yfuseVersionCode")
        .orNull
        ?.trim()
        ?.takeIf(String::isNotEmpty)
        ?: rootVersionProps.getProperty("VERSION_CODE")?.trim()?.takeIf(String::isNotEmpty)
        ?: "464"

group = "com.yfuse.macos"
version = appVersionName

kotlin {
    jvmToolchain(17)
}

sourceSets {
    main {
        kotlin.srcDir("../watchTogetherProtocol/src/commonMain/kotlin")
    }
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.runtime)
    implementation(compose.foundation)
    implementation(compose.material3)

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")

    implementation("io.ktor:ktor-client-core:3.6.3")
    implementation("io.ktor:ktor-client-okhttp:3.6.3")
    implementation("io.ktor:ktor-client-content-negotiation:3.6.3")
    implementation("io.ktor:ktor-serialization-kotlinx-json:3.6.3")

    testImplementation(kotlin("test-junit5"))
    testImplementation("io.ktor:ktor-client-mock:3.6.3")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.12.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
}

tasks.test {
    useJUnitPlatform()
}

val generateMacBuildConfig by tasks.registering {
    val outputDir = layout.buildDirectory.dir("generated/source/yfuseBuildConfig/main/kotlin")
    inputs.property("versionName", appVersionName)
    inputs.property("versionCode", appVersionCode)
    outputs.dir(outputDir)
    doLast {
        val file = outputDir.get().file("com/yfuse/macos/MacBuildConfig.kt").asFile
        file.parentFile.mkdirs()
        file.writeText(
            """
            package com.yfuse.macos

            internal object MacBuildConfig {
                const val VERSION_NAME: String = "$appVersionName"
                const val VERSION_CODE: String = "$appVersionCode"
            }
            """.trimIndent() + "\n",
        )
    }
}

val sharedMarkers = tasks.register<Sync>("sharedMarkers") {
    from("../composeApp/src/commonMain/kotlin") {
        include("com/yfuse/core/network/IntroDbApi.kt", "com/yfuse/core/model/PlaybackSegment.kt")
    }
    into(layout.buildDirectory.dir("generated/markers"))
}

sourceSets.main {
    kotlin.srcDir(sharedMarkers)
    kotlin.srcDir(generateMacBuildConfig.map { layout.buildDirectory.dir("generated/source/yfuseBuildConfig/main/kotlin") })
}

compose.desktop {
    application {
        mainClass = "com.yfuse.macos.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Dmg)
            packageName = "Yfuse"
            packageVersion = appVersionName
            description = "Yfuse Media Client for macOS"
            vendor = "Yfuse"

            modules("java.net.http", "java.logging", "jdk.crypto.ec", "java.management", "jdk.unsupported", "java.naming")
            appResourcesRootDir.set(project.layout.projectDirectory.dir("resources"))

            macOS {
                bundleID = "com.yfuse.desktop"
                dockName = "Yfuse"
                packageBuildVersion = appVersionCode
                minimumSystemVersion = "13.0"
            }
        }
    }
}
