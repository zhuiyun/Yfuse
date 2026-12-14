import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.serialization)
}

kotlin {
    android {
        namespace = "com.yfuse.tvshared"
        compileSdk { version = release(37) { minorApiLevel = 1 } }
        minSdk = 26
        androidResources { enable = true }
        withHostTest { isReturnDefaultValues = true }
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
        localDependencySelection { selectBuildTypeFrom.set(listOf("debug", "release")) }
    }
    sourceSets {
        all { languageSettings.optIn("kotlinx.coroutines.ExperimentalCoroutinesApi") }
        // The base contains the shared player, stores and resources. Compile it once for both shells.
        commonMain {
            dependencies {
                api(project(":phoneShared"))
            }
        }
        androidMain {
            kotlin.srcDir("../tvApp/src/androidMain/kotlin")
            dependencies {
                api(project.dependencies.platform(libs.okhttp.bom))
                implementation(libs.widget.quickjs)
                implementation(libs.widget.jsoup)
                compileOnly(libs.bundles.shared.android)
                compileOnly(libs.androidx.window)
                compileOnly(libs.media3.common)
                compileOnly(libs.media3.database)
                compileOnly(libs.media3.datasource)
                compileOnly(libs.androidx.lifecycle.process)
                compileOnly(libs.google.cast.base)
                compileOnly(libs.androidx.tvprovider)
            }
        }

        getByName("androidHostTest") {
            kotlin.srcDirs(
                "../composeApp/src/androidUnitTest/kotlin/com/yfuse/tv",
                "../tvApp/src/androidUnitTest/kotlin",
            )
            dependencies {
                runtimeOnly(
                    files(
                        providers.provider {
                            tasks
                                .named("generateAndroidMainRFile")
                                .get()
                                .outputs.files
                        },
                    ).builtBy("generateAndroidMainRFile"),
                )
                implementation(libs.bundles.shared.android)
                implementation(libs.media3.common)
                implementation(libs.media3.database)
                implementation(libs.media3.datasource)
                implementation(libs.androidx.lifecycle.process)
                implementation(libs.google.cast.base)
                implementation(libs.androidx.tvprovider)

                implementation(kotlin("test"))
                implementation(libs.coroutines.test)
            }
        }
    }
}

// Both shells are part of the same application. Keep shared implementation details internal
// while migrating TV callers, without re-compiling the entire mobile source tree for TV.
val sharedModule = project(":phoneShared")
val sharedClasses = sharedModule.tasks.named("bundleAndroidMainClassesToCompileJar")
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    friendPaths.from(sharedClasses)
}

tasks.withType<Test>().configureEach {
    workingDir(rootProject.file("tvApp"))
}
