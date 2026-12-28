import org.gradle.language.jvm.tasks.ProcessResources
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import java.util.Properties

plugins {
    kotlin("multiplatform") version "2.5.0"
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
        ?: error("Missing VERSION_NAME in version.properties")

val appVersionCode: String =
    providers
        .gradleProperty("yfuseVersionCode")
        .orNull
        ?.trim()
        ?.takeIf(String::isNotEmpty)
        ?: rootVersionProps.getProperty("VERSION_CODE")?.trim()?.takeIf(String::isNotEmpty)
        ?: error("Missing VERSION_CODE in version.properties")

group = "com.yfuse.macos"
version = appVersionName

val isMacOs = System.getProperty("os.name").contains("Mac", ignoreCase = true)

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

// Share the exact same composeApp commonMain design system and UI screens as Android & Windows.
val mobileSources = file("../composeApp/src/commonMain/kotlin/com/yfuse").canonicalFile
val sharedDesktopDir = file("../windowsApp").canonicalFile
val selected =
    file("../windowsApp/shared-ui.txt")
        .readLines()
        .filter { it.endsWith(".kt") && !it.startsWith("@") }
        .toSet()
val generatedBindings = layout.buildDirectory.dir("generated/macosBindings")
val prepareSharedUi by tasks.registering(Exec::class) {
    inputs.files("../windowsApp/shared-ui.txt", "../windowsApp/prepare_shared.py")
    inputs.dir(mobileSources)
    inputs.file("../yfuseBackendClient/src/commonMain/kotlin/com/yfuse/backend/BackendAccess.kt")
    outputs.dir(generatedBindings)
    commandLine(
        providers.environmentVariable("PYTHON").getOrElse(if (File.separatorChar == '/') "python3" else "python"),
        "-B",
        file("../windowsApp/prepare_shared.py").absolutePath,
        generatedBindings.get().asFile.absolutePath,
        "com.yfuse.macos",
    )
}

val iconRoot = layout.buildDirectory.dir("generated/yfuseIcon")
val generateMacIcon =
    tasks.register<Exec>("generateMacIcon") {
        onlyIf { isMacOs }
        val master = file("../docs/logo-concepts-20261004/02-water-over-fire-icon.svg")
        val exporter = file("../scripts/macos-icon.swift")
        inputs.files(master, exporter)
        outputs.dir(iconRoot)
        val dest = iconRoot.get().asFile
        commandLine("swift", exporter, master, dest)
        doLast {
            val result =
                ProcessBuilder("iconutil", "-c", "icns", File(dest, "Yfuse.iconset").absolutePath)
                    .inheritIO()
                    .start()
                    .waitFor()
            check(result == 0 && File(dest, "Yfuse.icns").isFile) { "Yfuse icon export failed" }
        }
    }

val sharedDesktopSharedMain = file("../windowsApp/src/sharedMain/kotlin").canonicalFile
val sharedDesktopMain = file("../windowsApp/src/desktopMain/kotlin").canonicalFile
val backendClientMain = file("../yfuseBackendClient/src/commonMain/kotlin").canonicalFile

kotlin {
    if (!providers.gradleProperty("yfuseUseRunningJdk").isPresent) jvmToolchain(17)
    jvm {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
            freeCompilerArgs.add("-Xjdk-release=17")
        }
    }
    sourceSets {
        commonMain {
            kotlin.srcDirs(
                mobileSources,
                "src/sharedMain/kotlin",
                sharedDesktopSharedMain,
                backendClientMain,
                "../watchTogetherProtocol/src/commonMain/kotlin",
            )
            kotlin.srcDir(prepareSharedUi)
            kotlin.include { entry ->
                val path = entry.file.toPath()
                when {
                    entry.isDirectory -> true
                    path.startsWith(mobileSources.toPath()) ->
                        mobileSources.toPath().relativize(path).joinToString("/") in selected
                    path.startsWith(sharedDesktopSharedMain.toPath()) ->
                        !path.endsWith("DesktopPersonalLibrary.kt") &&
                            !path.endsWith("BackendBuildConfig.kt")
                    path.startsWith(backendClientMain.toPath()) -> {
                        val rel = backendClientMain.toPath().relativize(path).joinToString("/")
                        rel != "com/yfuse/backend/BackendAccess.kt" &&
                            (
                                rel.startsWith("com/yfuse/backend/") ||
                                    rel.startsWith("com/yfuse/core/account/") ||
                                    rel.startsWith("com/yfuse/core/sync/playback/")
                            )
                    }
                    else -> true
                }
            }
            dependencies {
                implementation(compose.runtime)
                implementation(compose.foundation)
                implementation(compose.material3)
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
                implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
                implementation("io.ktor:ktor-client-core:3.6.3")
                implementation("io.ktor:ktor-client-content-negotiation:3.6.3")
                implementation("io.ktor:ktor-serialization-kotlinx-json:3.6.3")
            }
        }
        jvmMain {
            kotlin.srcDirs("src/main/kotlin", sharedDesktopMain)
            kotlin.srcDir(generateMacBuildConfig)
            dependencies {
                implementation(compose.desktop.currentOs)
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.11.0")
                implementation("io.ktor:ktor-client-okhttp:3.6.3")
            }
        }
        jvmTest {
            kotlin.srcDirs("src/test/kotlin", "../windowsApp/src/desktopTest/kotlin")
            dependencies {
                implementation(kotlin("test-junit5"))
                implementation("io.ktor:ktor-client-mock:3.6.3")
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
                runtimeOnly("org.junit.platform:junit-platform-launcher:1.12.2")
            }
        }
    }
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    System.getProperty("yfuse.uiEvidence")?.let { systemProperty("yfuse.uiEvidence", it) }
}
tasks.maybeCreate("test").dependsOn("jvmTest")

tasks.named<ProcessResources>("jvmProcessResources") {
    from("../composeApp/src/androidMain/res/font/manrope_variable.ttf")
    if (isMacOs) {
        dependsOn(generateMacIcon)
        from(iconRoot.map { it.dir("assets") })
    } else {
        from("../windowsApp/assets/yfuse-mark.png")
    }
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

            modules("java.net.http", "java.logging", "jdk.crypto.ec", "java.management", "jdk.unsupported", "java.naming", "jdk.charsets")
            appResourcesRootDir.set(project.layout.projectDirectory.dir("resources"))

            macOS {
                bundleID = "com.yfuse.desktop"
                dockName = "Yfuse"
                if (isMacOs) {
                    iconFile.set(generateMacIcon.map { iconRoot.get().file("Yfuse.icns") })
                }
                packageBuildVersion = appVersionCode
                minimumSystemVersion = "13.0"
            }
        }
    }
}
