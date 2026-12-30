@file:OptIn(org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi::class)

import com.android.build.api.variant.KotlinMultiplatformAndroidComponentsExtension
import java.nio.file.Files
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
}

// The host tools can reuse fresh desktop artifacts. Android uses its own Gradle outputs.
val rust = rootProject.file("rust")
val model = rootProject.file("core/model/src/main/kotlin/com/raven/app/core/model")
val siteDefinitions = files(model.resolve("SiteModels.kt"), model.resolve("SiteManifest.kt"))
val nativeInputs = files(
    siteDefinitions,
    rootProject.file("core/database/schemas/com.raven.app.core.database.RavenDatabase/20.json"),
    rootProject.file("app/src/main/res/raw/isrg_root_x1.pem"),
    fileTree(rust) {
        include("Cargo.toml", "Cargo.lock", "crates/**", "tools/site_manifest.rs", "wit/**")
        include("raven-parsers/Cargo.toml")
        include("raven-parsers/crates/raven-library/**", "raven-parsers/crates/raven-transfer/**", "raven-parsers/crates/raven-navigation/**")
        exclude("**/target/**")
    },
)
val offline = gradle.startParameter.isOffline
val androidSdk = extensions.getByType<KotlinMultiplatformAndroidComponentsExtension>().sdkComponents.sdkDirectory
val generated = layout.buildDirectory.dir("generated").get().asFile
val nativeLibs = layout.buildDirectory.dir("native").get().asFile
val hostBinary = rust.resolve("target/debug/${System.mapLibraryName("raven_core")}")
val hostLibrary = if (hostBinary.extension == "dll") nativeLibs.resolve("desktop/win32-x86-64/raven_core.dll") else hostBinary
val bindings = generated.resolve("uniffi/kotlin")
val wasm = generated.resolve("wasm-plugins/v2-plugins")

fun Exec.prepareRust(sources: FileCollection, products: List<File>, reusePrebuilt: Boolean = true) {
    group = "build"
    workingDir(rust)
    if (offline) environment("CARGO_NET_OFFLINE", "true")
    inputs.files(sources)
    outputs.files(products)
    if (!reusePrebuilt) return
    onlyIf("Rust artifacts are missing or older than their sources") {
        val oldest = products.minOf { if (it.isFile && it.length() > 0) it.lastModified() else 0L }
        oldest == 0L || sources.any { it.lastModified() > oldest }
    }
}

val buildRavenHostCore = tasks.register<Exec>("buildRavenHostCore") {
    prepareRust(nativeInputs, listOf(hostLibrary))
    commandLine("cargo", "build", "--locked", "-p", "raven-ffi", "--target-dir", rust.resolve("target"))
    val source = hostBinary
    val output = hostLibrary
    if (output != source) doLast { source.copyTo(output, overwrite = true) }
}

val generateRavenBindings = tasks.register<Exec>("generateRavenBindings") {
    dependsOn(buildRavenHostCore)
    prepareRust(
        files(nativeInputs, hostLibrary, fileTree(rust.resolve("tools/uniffi-bindgen")) { exclude("target/**") }),
        listOf(bindings.resolve("uniffi/raven_core/raven_core.kt")),
    )
    commandLine(
        "cargo", "run", "--locked", "-p", "uniffi-bindgen", "--", "generate",
        "--library", hostLibrary, "--language", "kotlin", "--no-format", "--out-dir", bindings,
    )
}

fun Exec.configureRavenAndroidCore(abis: List<String>, release: Boolean) {
    val jni = nativeLibs.resolve(if (release) "androidRelease/jniLibs" else "androidCore/jniLibs")
    val supportedAbis = setOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
    require(abis.isNotEmpty() && abis.all { it in supportedAbis })
    val deviceMetrics = !release && providers.gradleProperty("raven.testInstalledBase").orNull == "true"
    val ndk = androidSdk.get().dir("ndk/${libs.versions.rustNdk.get()}").asFile
    val sources = files(
        nativeInputs, ndk.resolve("source.properties"),
        fileTree(rust.resolve("raven-parsers")) {
            include("Cargo.toml", "Cargo.lock", "src/**", "crates/**")
            exclude("**/target/**")
        },
    )
    val libraries = abis.map { jni.resolve("$it/libraven_core.so") }
    // Only Gradle's input/output fingerprints can authorize reuse across changes in JNI features.
    prepareRust(sources, libraries, reusePrebuilt = false)
    inputs.property("abis", abis)
    inputs.property("deviceMetrics", deviceMetrics)
    inputs.property("ndk", ndk.absolutePath)
    inputs.property("release", release)
    environment("ANDROID_NDK_HOME", ndk)
    environment("ANDROID_NDK_ROOT", ndk)
    // cargo-ndk also stages cdylibs from rlib dependencies. Only publish our merged entry point.
    val cargoOutput = jni.parentFile.resolve("cargo")
    commandLine("cargo", "ndk", "--platform", "24", "-o", cargoOutput)
    abis.forEach { args("-t", it) }
    args("build", "--locked", "-p", "raven-ffi")
    if (deviceMetrics) args("--features", "device-metrics")
    if (release) args("--release")
    // Library test APKs point directly here and do not inherit the app's ABI filter.
    outputs.dir(jni)
    doLast {
        supportedAbis.forEach { abi ->
            Files.deleteIfExists(jni.resolve("$abi/libraven_parsers.so").toPath())
            val path = "$abi/libraven_core.so"
            if (abi in abis) {
                cargoOutput.resolve(path).copyTo(jni.resolve(path), overwrite = true)
            } else {
                Files.deleteIfExists(jni.resolve(path).toPath())
            }
        }
    }
}

val buildRavenAndroidCore = tasks.register<Exec>("buildRavenAndroidCore") {
    val abis = providers.gradleProperty("raven.rustAbis").orNull?.split(',')?.map(String::trim)?.distinct()
        ?: listOf("arm64-v8a")
    configureRavenAndroidCore(abis, release = false)
}

val buildRavenAndroidReleaseCore = tasks.register<Exec>("buildRavenAndroidReleaseCore") {
    configureRavenAndroidCore(listOf("arm64-v8a"), release = true)
}

val stageRavenWasm = tasks.register<Exec>("stageRavenWasm") {
    val script = rootProject.file("scripts/stage-wasm-plugins.ps1")
    val sources = files(
        script, siteDefinitions, rootProject.file("app/src/main/assets/site-base-index.json"),
        fileTree(rust) {
            include("Cargo.toml", "plugins/**", "wit/**")
            exclude("**/target/**", "plugins/sample-echo/**")
        },
    )
    group = "build"
    workingDir(rootDir)
    if (offline) environment("CARGO_NET_OFFLINE", "true")
    inputs.files(sources)
    outputs.dir(wasm)
    commandLine("pwsh", "-NoProfile", "-File", script, "-BuildMissing")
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
        androidResources.enable = true
        withDeviceTestBuilder {}.configure {
            applicationId = "com.raven.app.shared.corebridge.test"
            instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
            targetSdk { version = release(36) }
        }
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
            kotlin.srcDir(files(bindings).builtBy(generateRavenBindings))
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

        named("androidDeviceTest") {
            kotlin.srcDir("src/contractTest/kotlin")
            dependencies {
                implementation(project(":core:common"))
                implementation(libs.kotlinx.serialization.json)
                implementation(libs.androidx.test.runner)
                implementation(libs.androidx.test.ext.junit)
            }
        }

        named("desktopMain") {
            dependsOn(jvmSharedMain)
            resources.srcDir(files(nativeLibs.resolve("desktop")).builtBy(buildRavenHostCore))
            dependencies {
                implementation(libs.jna)
            }
        }

        named("desktopTest") {
            kotlin.srcDir("src/contractTest/kotlin")
            resources.srcDir(rootProject.file("core/database/schemas"))
            resources.srcDir(layout.buildDirectory.dir("generated/wasm"))
            resources.srcDir(files(wasm.parentFile).builtBy(stageRavenWasm))
            dependencies {
                implementation(kotlin("test"))
                implementation(libs.kotlinx.coroutines.test)
                implementation(libs.kotlinx.serialization.json)
                implementation(libs.sqlite.jdbc)
            }
        }
    }
}

// Keep the staged components and native core out of the published Android library.
tasks.matching { it.name == "mergeAndroidDeviceTestAssets" }.configureEach {
    dependsOn(stageRavenWasm)
}
tasks.matching { it.name == "mergeAndroidDeviceTestJniLibFolders" || it.name == "mergeAndroidDeviceTestNativeLibs" }.configureEach {
    dependsOn(buildRavenAndroidCore)
}

extensions.configure<KotlinMultiplatformAndroidComponentsExtension> {
    onVariants { variant ->
        variant.deviceTests.values.forEach { test ->
            checkNotNull(test.sources.assets) { "Device tests require Android assets" }.addStaticSourceDirectory("build/generated/wasm-plugins")
            checkNotNull(test.sources.assets).addStaticSourceDirectory(rootProject.file("core/database/schemas").absolutePath)
            checkNotNull(test.sources.jniLibs) { "Device tests require JNI libraries" }.addStaticSourceDirectory("build/native/androidCore/jniLibs")
        }
    }
}
