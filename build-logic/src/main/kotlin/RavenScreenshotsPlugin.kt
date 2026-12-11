import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.dsl.LibraryExtension
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import io.github.takahirom.roborazzi.RoborazziExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.tasks.testing.Test
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.findByType
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.withType

@OptIn(ExperimentalRoborazziApi::class)
class RavenScreenshotsPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        target.pluginManager.apply("io.github.takahirom.roborazzi")

        val catalog = target.extensions.getByType<VersionCatalogsExtension>().named("libs")
        val sharedTests = target.rootProject.layout.projectDirectory.dir("feature/screenshot-test/src/test/kotlin")

        // Library and application modules expose the same source-set and unit-test knobs; configure
        // whichever variant of the Android plugin this module applied.
        val library = target.extensions.findByType<LibraryExtension>()
        val application = target.extensions.findByType<ApplicationExtension>()
        if (library != null) {
            library.testOptions.unitTests.isIncludeAndroidResources = true
            library.sourceSets.maybeCreate("testDebug").kotlin.directories.add(sharedTests.asFile.absolutePath)
        } else if (application != null) {
            application.testOptions.unitTests.isIncludeAndroidResources = true
            application.sourceSets.maybeCreate("testDebug").kotlin.directories.add(sharedTests.asFile.absolutePath)
        } else {
            error("raven.screenshots requires the Android Gradle plugin (library or application).")
        }

        target.dependencies.apply {
            add("testImplementation", catalog.findLibrary("androidx-activity-compose").get())
            add("testImplementation", catalog.findLibrary("androidx-test-core").get())
            add("testImplementation", catalog.findLibrary("androidx-compose-ui-test-junit4").get())
            add("testImplementation", catalog.findLibrary("robolectric").get())
            add("testImplementation", catalog.findLibrary("roborazzi-android").get())
            add("testImplementation", catalog.findLibrary("roborazzi-compose").get())
            add("debugImplementation", catalog.findLibrary("androidx-compose-ui-test-manifest").get())
        }
        target.extensions.configure<RoborazziExtension> {
            outputDir.set(target.layout.projectDirectory.dir("src/test/snapshots"))
            compare.outputDir.set(target.layout.buildDirectory.dir("outputs/roborazzi"))
            separateOutputDirs.set(true)
        }
        target.tasks.withType<Test>().configureEach {
            systemProperty("roborazzi.record.filePathStrategy", "relativePathFromRoborazziContextOutputDirectory")
        }
    }
}
