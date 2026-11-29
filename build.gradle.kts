import java.io.File
import org.gradle.api.attributes.Usage
import org.gradle.api.tasks.JavaExec

buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        // Override AGP 9.0.1's bundled Kotlin Gradle Plugin (2.2.10 -> 2.3.21)
        classpath(libs.kotlin.gradle.plugin)
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.androidx.room) apply false
}

// Run syntax-based analysis in a standalone process, independent of AGP's Kotlin integration.
val detektCli: Configuration by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
    attributes.attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage::class.java, Usage.JAVA_RUNTIME))
}

dependencies {
    add(detektCli.name, libs.detekt.cli.get())
}

val detektSourceDirectories = subprojects
    .map { it.layout.projectDirectory.dir("src/main/kotlin").asFile }
    .filter { it.isDirectory }
val detektConfigFile = layout.projectDirectory.file("config/detekt/detekt.yml")
val detektBaselineFile = layout.projectDirectory.file("config/detekt/baseline.xml")
val detektReportDirectory = layout.buildDirectory.dir("reports/detekt")

val detektInput = detektSourceDirectories.joinToString(File.pathSeparator) {
    it.relativeTo(rootDir).invariantSeparatorsPath
}

val detektArguments = listOf(
    "--input", detektInput,
    "--config", detektConfigFile.asFile.absolutePath,
    "--baseline", detektBaselineFile.asFile.absolutePath,
    "--base-path", rootDir.absolutePath,
    "--jvm-target", "17",
    "--parallel",
)

tasks.register<JavaExec>("detekt") {
    group = "verification"
    description = "Runs Detekt over all handwritten src/main/kotlin sources using the progressive baseline."
    classpath = detektCli
    mainClass.set("dev.detekt.cli.Main")
    workingDir = rootDir
    jvmArgs("-Xmx2g")
    args(detektArguments)
    args("--report", "sarif:${detektReportDirectory.get().file("detekt.sarif").asFile.absolutePath}")
    args("--report", "html:${detektReportDirectory.get().file("detekt.html").asFile.absolutePath}")
    inputs.files(detektSourceDirectories).withPropertyName("detektSources")
    inputs.file(detektConfigFile)
    inputs.file(detektBaselineFile)
    outputs.file(detektReportDirectory.map { it.file("detekt.sarif") })
    outputs.file(detektReportDirectory.map { it.file("detekt.html") })
}

tasks.register<JavaExec>("detektBaseline") {
    group = "verification"
    description = "Regenerates config/detekt/baseline.xml. Use only when intentionally accepting existing findings."
    classpath = detektCli
    mainClass.set("dev.detekt.cli.Main")
    workingDir = rootDir
    jvmArgs("-Xmx2g")
    args(detektArguments + "--create-baseline")
    inputs.files(detektSourceDirectories).withPropertyName("detektSources")
    inputs.file(detektConfigFile)
    outputs.file(detektBaselineFile)
    outputs.upToDateWhen { false }
}
