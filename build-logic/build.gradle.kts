plugins {
    `kotlin-dsl`
}

dependencies {
    implementation(libs.android.gradle.plugin)
    implementation(libs.kotlin.gradle.plugin)
    implementation(libs.kotlin.compose.compiler.gradle.plugin)
    implementation(libs.kover.gradle.plugin)
    implementation(libs.roborazzi.gradle.plugin)
}

gradlePlugin {
    plugins {
        register("ravenAndroidLibrary") {
            id = "raven.android.library"
            implementationClass = "RavenAndroidLibraryPlugin"
        }
        register("ravenComposeLibrary") {
            id = "raven.compose.library"
            implementationClass = "RavenComposeLibraryPlugin"
        }
        register("ravenComposeCompiler") {
            id = "raven.compose.compiler"
            implementationClass = "RavenComposeCompilerPlugin"
        }
        register("ravenScreenshots") {
            id = "raven.screenshots"
            implementationClass = "RavenScreenshotsPlugin"
        }
        register("ravenCoverage") {
            id = "raven.coverage"
            implementationClass = "RavenCoveragePlugin"
        }
    }
}
