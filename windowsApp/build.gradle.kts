import java.security.MessageDigest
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

group = "com.yfuse.windows"
version = appVersionName

val generateWinBuildConfig by tasks.registering {
    val outputDir = layout.buildDirectory.dir("generated/source/yfuseBuildConfig/main/kotlin")
    inputs.property("versionName", appVersionName)
    inputs.property("versionCode", appVersionCode)
    outputs.dir(outputDir)
    doLast {
        val file = outputDir.get().file("com/yfuse/windows/WinBuildConfig.kt").asFile
        file.parentFile.mkdirs()
        file.writeText(
            """
            package com.yfuse.windows

            internal object WinBuildConfig {
                const val VERSION_NAME: String = "$appVersionName"
                const val VERSION_CODE: String = "$appVersionCode"
            }
            """.trimIndent() + "\n",
        )
    }
}

// The independent JVM target compiles the same UI files as Android. Only the bindings
// listed with @ need substitutions (Android window options, image loader, navigation host).
val mobileSources = file("../composeApp/src/commonMain/kotlin/com/yfuse").canonicalFile
val selected = file("shared-ui.txt").readLines()
    .filter { it.endsWith(".kt") && !it.startsWith("@") }.toSet()
val generatedBindings = layout.buildDirectory.dir("generated/windowsBindings")
val prepareSharedUi by tasks.registering(Exec::class) {
    inputs.files("shared-ui.txt", "prepare_shared.py")
    inputs.dir(mobileSources)
    inputs.file("../yfuseBackendClient/src/commonMain/kotlin/com/yfuse/backend/BackendAccess.kt")
    outputs.dir(generatedBindings)
    commandLine(providers.environmentVariable("PYTHON").getOrElse(if (File.separatorChar == '/') "python3" else "python"), "-B", "prepare_shared.py", generatedBindings.get().asFile)
}

kotlin {
    // Allow local compilation with Android Studio's JBR without provisioning a JDK.
    // Distribution builds still default to the original 17 toolchain.
    if (!providers.gradleProperty("yfuseUseRunningJdk").isPresent) jvmToolchain(17)
    jvm {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
            freeCompilerArgs.add("-Xjdk-release=17")
        }
    }
    sourceSets {
        commonMain {
            kotlin.srcDirs(mobileSources, "src/sharedMain/kotlin", "../watchTogetherProtocol/src/commonMain/kotlin")
            kotlin.srcDir(prepareSharedUi)
            kotlin.include { entry ->
                val path = entry.file.toPath()
                entry.isDirectory || !path.startsWith(mobileSources.toPath()) ||
                    mobileSources.toPath().relativize(path).joinToString("/") in selected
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
            kotlin.srcDirs("src/main/kotlin", "src/desktopMain/kotlin")
            kotlin.srcDir(generateWinBuildConfig)
            dependencies {
                implementation(compose.desktop.currentOs)
                implementation("net.java.dev.jna:jna-platform:5.9.0")
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.11.0")
                implementation("io.ktor:ktor-client-okhttp:3.6.3")
            }
        }
        jvmTest {
            kotlin.srcDirs("src/test/kotlin", "src/desktopTest/kotlin")
            dependencies {
                implementation(kotlin("test-junit5"))
                implementation("io.ktor:ktor-client-mock:3.6.3")
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
                runtimeOnly("org.junit.platform:junit-platform-launcher:1.12.2")
            }
        }
    }
}

// Keep the existing standalone packaging command and workflow entry point.
tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    System.getProperty("yfuse.uiEvidence")?.let { systemProperty("yfuse.uiEvidence", it) }
}
tasks.maybeCreate("test").dependsOn("jvmTest")

tasks.named<ProcessResources>("jvmProcessResources") {
    from("../composeApp/src/androidMain/res/font/manrope_variable.ttf")
    from("assets")
}

compose.desktop {
    application {
        mainClass = "com.yfuse.windows.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Exe, TargetFormat.Msi)
            packageName = "Yfuse"
            packageVersion = appVersionName
            vendor = "Yfuse"
            description = "Yfuse for Windows"
            modules("java.net.http", "java.logging", "jdk.crypto.ec", "java.management", "jdk.unsupported", "java.naming", "jdk.charsets")
            windows {
                perUserInstall = true
                menu = true
                shortcut = true
                upgradeUuid = "321b6db1-09fd-44c0-a01e-4bc30c5732c1"
            }
        }
    }
}

// Opt in from a Windows x64 developer prompt. No external build tools are provisioned.
if (providers.gradleProperty("windowsYCore").orNull == "true") {
    check(System.getProperty("os.name").startsWith("Windows") &&
        System.getProperty("os.arch") in setOf("amd64", "x86_64"))
    val nativeOutput = layout.buildDirectory.dir("windowsNative")
    val compileWindowsYCore by tasks.registering(Exec::class) {
        inputs.files("native/WindowsMedia.cpp", "../ycore-native/src/ycore.cpp", "../ycore-native/src/ycore_build.cpp")
        inputs.dir("../ycore-native/include")
        outputs.dir(nativeOutput)
        workingDir(nativeOutput.get().asFile)
        doFirst { nativeOutput.get().asFile.mkdirs() }
        commandLine("cl.exe", "/nologo", "/std:c++17", "/O2", "/EHsc", "/MT", "/LD",
            "/DYCORE_BUILDING_LIBRARY=1", "/D_WIN32_WINNT=0x0A00", "/I" + file("../ycore-native/include").absolutePath,
            file("native/WindowsMedia.cpp"), file("../ycore-native/src/ycore.cpp"), file("../ycore-native/src/ycore_build.cpp"),
            "/link", "/MACHINE:X64", "/OUT:ycore.dll", "mfplat.lib", "mfuuid.lib", "ole32.lib", "oleaut32.lib", "user32.lib")
        doLast {
            val dir = nativeOutput.get().asFile
            val digest = MessageDigest.getInstance("SHA-256").digest(dir.resolve("ycore.dll").readBytes())
            dir.resolve("ycore.sha256").writeText(digest.joinToString("") { "%02x".format(it) })
        }
    }
    tasks.named<ProcessResources>("jvmProcessResources") {
        from(compileWindowsYCore) { include("ycore.dll", "ycore.sha256") }
    }
}
