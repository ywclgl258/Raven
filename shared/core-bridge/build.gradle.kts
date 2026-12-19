@file:OptIn(org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi::class)

import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
}

kotlin {
    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    android {
        namespace = "com.raven.app.shared.corebridge"
        compileSdk {
            version = release(37) {
                minorApiLevel = 1
            }
        }
        minSdk = 24
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    jvm("desktop") {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    applyDefaultHierarchyTemplate()

    sourceSets {
        named("commonMain") {
            dependencies {
                api(libs.kotlinx.coroutines.core)
            }
        }

        val jvmSharedMain = create("jvmSharedMain") {
            dependsOn(getByName("commonMain"))
            kotlin.srcDir(layout.buildDirectory.dir("generated/uniffi/kotlin"))
            dependencies {
                compileOnly(libs.jna)
            }
        }

        named("androidMain") {
            dependsOn(jvmSharedMain)
            dependencies {
                // @aar ensures Android libjnidispatch.so ABIs are bundled without desktop natives.
                implementation("net.java.dev.jna:jna:${libs.versions.jna.get()}@aar")
            }
        }

        named("desktopMain") {
            dependsOn(jvmSharedMain)
            resources.srcDir(layout.buildDirectory.dir("native/desktop"))
            dependencies {
                implementation(libs.jna)
            }
        }

        named("desktopTest") {
            resources.srcDir(layout.buildDirectory.dir("generated/wasm"))
            dependencies {
                implementation(kotlin("test"))
                implementation(libs.kotlinx.coroutines.test)
            }
        }
    }
}
