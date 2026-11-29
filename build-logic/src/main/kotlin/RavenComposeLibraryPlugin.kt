import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure

/** Compose defaults shared by DesignSystem and Feature UI modules. */
class RavenComposeLibraryPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        target.pluginManager.apply("raven.android.library")
        target.pluginManager.apply("raven.compose.compiler")

        target.extensions.configure<LibraryExtension> {
            buildFeatures {
                compose = true
            }
        }
    }
}
