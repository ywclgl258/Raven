import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.jvm")
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

sourceSets {
    main {
        resources.srcDir(rootProject.layout.projectDirectory.dir("shared/core-bridge/build/generated/wasm"))
    }
}

dependencies {
    implementation(project(":shared:core-bridge"))
    implementation(project(":shared:ui-shell"))
    implementation(compose.desktop.currentOs)
    implementation(libs.jna)
    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
}

val stagedDesktopResources = layout.buildDirectory.dir("desktopAppResources")
val rustDesktopDll = rootProject.file("shared/core-bridge/build/native/desktop/win32-x86-64/raven_core.dll")
val sampleEchoWasm = rootProject.file("shared/core-bridge/build/generated/wasm/sample_echo.wasm")
val stagedWasmPluginsDir = rootProject.file("shared/core-bridge/build/generated/wasm-plugins/v2-plugins")
val explicitMpvDll = providers.gradleProperty("raven.mpvDll").orNull?.let { file(it) }
val defaultMpvDll = project.file("native/mpv-2.dll")

val stageDesktopNativeResources by tasks.registering(Sync::class) {
    group = "distribution"
    description = "Stage raven_core.dll, optional mpv-2.dll, and bundled WASM plugins for Windows packaging"
    into(stagedDesktopResources.map { it.dir("windows") })
    if (rustDesktopDll.isFile) {
        from(rustDesktopDll)
    }
    val mpvCandidate = explicitMpvDll?.takeIf { it.isFile } ?: defaultMpvDll.takeIf { it.isFile }
    if (mpvCandidate != null) {
        from(mpvCandidate)
    }
    if (stagedWasmPluginsDir.isDirectory && stagedWasmPluginsDir.listFiles { f -> f.extension == "wasm" }.orEmpty().isNotEmpty()) {
        from(stagedWasmPluginsDir) {
            include("*.wasm", "manifest.sha256")
            into("plugins")
        }
    } else if (sampleEchoWasm.isFile) {
        from(sampleEchoWasm) { into("plugins") }
    }
}

compose.desktop {
    application {
        mainClass = "com.raven.app.desktop.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            packageName = "Raven"
            packageVersion = "2.0.0"
            modules("java.base", "java.desktop", "java.logging", "java.net.http", "java.naming", "jdk.crypto.ec")
            appResourcesRootDir.set(stagedDesktopResources)
            windows {
                menuGroup = "Raven"
                perUserInstall = true
                shortcut = true
            }
        }
    }
}

tasks.register<Zip>("packagePortableZip") {
    group = "distribution"
    description = "Package Raven Windows x64 distributable image as a portable ZIP"
    dependsOn(stageDesktopNativeResources, "createDistributable")
    from(layout.buildDirectory.dir("compose/binaries/main/app/Raven"))
    archiveFileName.set("Raven-windows-x64-portable.zip")
    destinationDirectory.set(layout.buildDirectory.dir("compose/binaries/main/zip"))
}
