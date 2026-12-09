import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.JavaVersion
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinAndroidProjectExtension

/** Shared defaults only; each module keeps its namespace, dependencies and special configuration. */
class RavenAndroidLibraryPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        target.pluginManager.apply("com.android.library")

        target.extensions.configure<LibraryExtension> {
            compileSdk {
                version = release(37) {
                    minorApiLevel = 1
                }
            }
            buildToolsVersion = "36.0.0"

            defaultConfig {
                minSdk = 24
                testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
            }

            compileOptions {
                sourceCompatibility = JavaVersion.VERSION_17
                targetCompatibility = JavaVersion.VERSION_17
            }

            testOptions {
                unitTests.isReturnDefaultValues = true
            }

            // OPT-E3: 显式 lint 策略（全模块统一）。
            // 当前档位：error 阻断构建，warning 只报告不阻断。
            // 先把 lintRelease 纳入 CI 观察一个周期，确认告警量收敛后再把
            // warningsAsErrors 收紧为 true；红线禁止用基线掩盖真实问题。
            lint {
                abortOnError = true
                warningsAsErrors = false
                checkReleaseBuilds = true
                checkDependencies = false
                ignoreTestSources = true
            }
        }

        target.extensions.configure<KotlinAndroidProjectExtension> {
            compilerOptions {
                jvmTarget.set(JvmTarget.JVM_17)
            }
        }
    }
}
