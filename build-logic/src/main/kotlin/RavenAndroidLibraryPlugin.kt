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
            // 已收紧为 warningsAsErrors = true；仅禁用与工程既定策略冲突的 3 项非代码缺陷提示
            // （版本目录锁定依赖版本、批准的 targetSdk=36、正式包仅打包 arm64-v8a），严禁基线掩盖。
            lint {
                abortOnError = true
                warningsAsErrors = true
                disable += setOf("NewerVersionAvailable", "OldTargetApi", "ChromeOsAbiSupport")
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
