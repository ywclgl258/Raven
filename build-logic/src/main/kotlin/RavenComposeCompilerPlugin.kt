import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import org.jetbrains.kotlin.compose.compiler.gradle.ComposeCompilerGradlePluginExtension

class RavenComposeCompilerPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        target.pluginManager.apply("org.jetbrains.kotlin.plugin.compose")
        target.extensions.configure<ComposeCompilerGradlePluginExtension> {
            stabilityConfigurationFiles.add(
                target.rootProject.layout.projectDirectory.file("compose_stability.conf"),
            )
            if (target.providers.gradleProperty("raven.composeMetrics").orNull == "true") {
                val destination = target.layout.buildDirectory.dir("reports/compose-compiler")
                reportsDestination.set(destination.map { it.dir("stability") })
                metricsDestination.set(destination.map { it.dir("metrics") })
            }
        }
    }
}
