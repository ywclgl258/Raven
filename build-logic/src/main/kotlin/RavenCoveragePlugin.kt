import kotlinx.kover.gradle.plugin.dsl.KoverProjectExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure

/**
 * Applies Kover JVM-unit-test coverage to modules that own tests and enforces a
 * ratchet floor per module. Android modules verify the debug unit-test variant;
 * Kotlin/JVM modules verify the total report.
 *
 * Floors are current measured baselines rounded down (not aspirational targets):
 * raise them as new tests land. Generated Android/KSP classes are excluded so
 * Room `_Impl` code does not dominate the denominator.
 *
 * Latest measurement (2026-12-09, after the app/library test waves): overall LINE is
 * about 51% (51.28% measured). Final goals remain overall >=55%,
 * core database/security/network >=70%, feature >=45%, app >=50%; the remaining gap is
 * Compose/Robolectric coverage and is tracked by qa-coverage. Floors below are measured
 * baselines rounded down.
 */
class RavenCoveragePlugin : Plugin<Project> {
    override fun apply(target: Project) {
        target.pluginManager.apply("org.jetbrains.kotlinx.kover")
        val minimum = coverageFloor(target.path)
        if (minimum <= 0) return
        val android = target.pluginManager.hasPlugin("com.android.library") ||
            target.pluginManager.hasPlugin("com.android.application")
        target.extensions.configure<KoverProjectExtension> {
            reports {
                filters {
                    excludes {
                        androidGeneratedClasses()
                        classes("*_Impl", "*_Impl\$*", "*_Factory")
                    }
                }
                if (android) {
                    variant("debug") {
                        verify {
                            rule("line-coverage") { minBound(minimum) }
                        }
                    }
                } else {
                    total {
                        verify {
                            rule("line-coverage") { minBound(minimum) }
                        }
                    }
                }
            }
        }
    }

    private fun coverageFloor(path: String): Int = when (path) {
        ":core:security" -> 82
        ":core:database" -> 74
        ":core:model" -> 66
        ":core:common" -> 90
        ":core:network" -> 73
        ":core:site-spi" -> 57
        ":core:designsystem" -> 49
        ":core:media" -> 43
        ":sites:audio", ":sites:comic", ":sites:gallery", ":sites:novel", ":sites:video" -> 82
        ":feature:browse" -> 33
        ":feature:library" -> 31
        ":feature:player" -> 45
        ":feature:reader" -> 37
        ":feature:settings" -> 31
        ":feature:widget" -> 11
        ":app" -> 40
        ":tools:site-canary" -> 72
        else -> 40
    }
}
