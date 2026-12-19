import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
}

// Zero-duplication asset sync: copies unmodified HarmonyOS Sans SC variable font and license
// from core/designsystem/ (sole tracked binary copy) into CMP generated resources.
val harmonyOsResDir = layout.buildDirectory.dir("generated/harmonyosResources")
val syncHarmonyOsResources by tasks.registering(Sync::class) {
    from(rootProject.file("core/designsystem/src/main/res/font/harmonyos_sans_sc.ttf")) {
        into("font")
    }
    from(rootProject.file("core/designsystem/licenses/HarmonyOS-Sans-LICENSE.txt")) {
        into("files")
    }
    into(harmonyOsResDir)
}

kotlin {
    android {
        namespace = "com.raven.app.shared.designsystem"
        compileSdk {
            version = release(37) {
                minorApiLevel = 1
            }
        }
        minSdk = 24
        androidResources {
            enable = true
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

    sourceSets {
        named("commonMain") {
            dependencies {
                api(compose.runtime)
                api(compose.foundation)
                api(compose.material3)
                api(compose.ui)
                api(compose.animation)
                api(compose.components.resources)
            }
        }

        named("desktopTest") {
            dependencies {
                implementation(kotlin("test"))
            }
        }
    }
}

compose.resources {
    publicResClass = true
    packageOfResClass = "com.raven.app.shared.designsystem.resources"
    customDirectory(
        sourceSetName = "commonMain",
        directoryProvider = syncHarmonyOsResources.map {
            layout.projectDirectory.dir(it.destinationDir.relativeTo(projectDir).path)
        },
    )
}

tasks.named("desktopTest") {
    dependsOn(syncHarmonyOsResources)
}
