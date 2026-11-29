import com.android.build.api.dsl.LibraryExtension
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import io.github.takahirom.roborazzi.RoborazziExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.tasks.testing.Test
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.withType

@OptIn(ExperimentalRoborazziApi::class)
class RavenScreenshotsPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        target.pluginManager.apply("io.github.takahirom.roborazzi")

        val catalog = target.extensions.getByType<VersionCatalogsExtension>().named("libs")
        val sharedTests = target.rootProject.layout.projectDirectory.dir("feature/screenshot-test/src/test/kotlin")
        target.extensions.configure<LibraryExtension> {
            testOptions.unitTests.isIncludeAndroidResources = true
            sourceSets.maybeCreate("testDebug").kotlin.directories.add(sharedTests.asFile.absolutePath)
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
