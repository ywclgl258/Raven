import java.io.File
import org.gradle.api.attributes.Usage
import org.gradle.api.attributes.java.TargetJvmEnvironment
import org.gradle.api.tasks.Exec
import org.gradle.api.tasks.JavaExec
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.bundling.Jar
import org.gradle.api.tasks.compile.JavaCompile
import org.gradle.api.tasks.testing.Test
import org.gradle.internal.os.OperatingSystem

buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        // Use the catalog-pinned Kotlin Gradle Plugin with AGP's built-in Kotlin.
        classpath(libs.kotlin.gradle.plugin)
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.kotlin.multiplatform.library) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.androidx.room) apply false
    id("raven.coverage") apply false
}

tasks.register("verifyGradleJvm") {
    group = "verification"
    description = "Checks the JDK running the Gradle build."
    doLast {
        val version = Runtime.version()
        check(version.feature() == 17) { "Gradle must run on JDK 17, found $version" }
        logger.lifecycle("Gradle build JVM: $version")
    }
}

// Run syntax-based analysis in a standalone process, independent of AGP's Kotlin integration.
val detektCli = configurations.create("detektCli") {
    isCanBeConsumed = false
    isCanBeResolved = true
    attributes.attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage::class.java, Usage.JAVA_RUNTIME))
}

dependencies {
    add(detektCli.name, libs.detekt.cli.get())
}

val robolectricConfigurerCompile = configurations.create("robolectricConfigurerCompile") {
    isCanBeConsumed = false
    isCanBeResolved = true
    attributes.attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage::class.java, Usage.JAVA_API))
    attributes.attribute(
        TargetJvmEnvironment.TARGET_JVM_ENVIRONMENT_ATTRIBUTE,
        objects.named(TargetJvmEnvironment::class.java, TargetJvmEnvironment.STANDARD_JVM),
    )
}

dependencies {
    add(robolectricConfigurerCompile.name, libs.robolectric.get())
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
    inputs.files(detektSourceDirectories)
        .withPropertyName("detektSources")
        .withPathSensitivity(PathSensitivity.RELATIVE)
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

// JVM unit-test coverage is installed only where tests exist, so test-less shells
// (and future modules) never fail a verification task with a 0% report.
val rustHostTestsEnabled =
    findProperty("raven.rustPlugins")?.toString()?.toBooleanStrictOrNull() != false &&
        findProperty("raven.rustHostTests")?.toString()?.toBooleanStrictOrNull() != false
val rustCrateDir = layout.projectDirectory.dir("rust/raven-parsers").asFile
val rustHostLibDir = File(rustCrateDir, "target/debug")
val rustHostOffline = gradle.startParameter.isOffline
val rustHostLibName = when {
    OperatingSystem.current().isWindows -> "raven_parsers.dll"
    OperatingSystem.current().isMacOsX -> "libraven_parsers.dylib"
    else -> "libraven_parsers.so"
}
val buildRustHost = tasks.register<Exec>("buildRustHost") {
    group = "build"
    description = "Builds the host libraven_parsers library (with sqlite) for JVM unit tests."
    workingDir = rustCrateDir
    commandLine(
        buildList {
            addAll(listOf("cargo", "build", "-p", "raven-parsers", "--locked", "--features", "sqlite,device-metrics"))
            if (rustHostOffline) add("--offline")
        },
    )
    inputs.file(File(rustCrateDir, "Cargo.toml"))
    inputs.file(File(rustCrateDir, "Cargo.lock"))
    inputs.dir(File(rustCrateDir, "src"))
    inputs.dir(File(rustCrateDir, "crates"))
    outputs.file(File(rustHostLibDir, rustHostLibName))
}

val robolectricConfigurerSrcDir = layout.projectDirectory.dir("tools/plugin-bench/robolectric")
val robolectricConfigurerClassesDir = layout.buildDirectory.dir("generated/robolectric-rust-configurer/classes")
val robolectricConfigurerOutDir = layout.buildDirectory.dir("generated/robolectric-rust-configurer")
val robolectricConfigurerJarFile = robolectricConfigurerOutDir.map { it.file("robolectric-rust-configurer.jar") }

val compileRobolectricRustConfigurer = tasks.register<JavaCompile>("compileRobolectricRustConfigurer") {
    source(robolectricConfigurerSrcDir)
    include("**/*.java")
    classpath = robolectricConfigurerCompile
    destinationDirectory.set(robolectricConfigurerClassesDir)
    sourceCompatibility = "17"
    targetCompatibility = "17"
    options.release.set(17)
}

val jarRobolectricRustConfigurer = tasks.register<Jar>("jarRobolectricRustConfigurer") {
    dependsOn(compileRobolectricRustConfigurer)
    from(robolectricConfigurerClassesDir)
    from(robolectricConfigurerSrcDir) {
        include("META-INF/**")
    }
    destinationDirectory.set(robolectricConfigurerOutDir)
    archiveFileName.set("robolectric-rust-configurer.jar")
}

val rustHostExemptProjects = setOf(":core:model", ":core:designsystem", ":feature:widget")
val robolectricExemptProjects = setOf(
    ":core:database",
    ":core:media",
    ":core:network",
    ":core:security",
    ":feature:widget",
)

subprojects {
    if (rustHostTestsEnabled) {
        if (path !in rustHostExemptProjects) {
            tasks.withType<Test>().configureEach {
                if (project.path == ":tools:site-canary" && name == "workerTest") return@configureEach
                dependsOn(buildRustHost)
                systemProperty("java.library.path", rustHostLibDir.absolutePath)
                systemProperty("raven.rustAutoLoad", "true")
            }
        }
        if (path !in robolectricExemptProjects) {
            for (androidPlugin in listOf("com.android.library", "com.android.application")) {
                pluginManager.withPlugin(androidPlugin) {
                    dependencies.add(
                        "testRuntimeOnly",
                        rootProject.files(robolectricConfigurerJarFile).builtBy(jarRobolectricRustConfigurer),
                    )
                }
            }
        }
    }
    if (!file("src/test").isDirectory && !file("src/testDebug").isDirectory) return@subprojects
    for (pluginId in listOf("org.jetbrains.kotlin.jvm", "com.android.library", "com.android.application")) {
        pluginManager.withPlugin(pluginId) { pluginManager.apply("raven.coverage") }
    }
}

// One stable entry point for CI and local runs. Android modules expose only
// variant-scoped coverage tasks, Kotlin/JVM modules expose total-report tasks.
gradle.projectsEvaluated {
    val coverageProjects = subprojects.filter { it.pluginManager.hasPlugin("raven.coverage") }
    fun coverageTask(project: Project, base: String): String {
        val android = project.pluginManager.hasPlugin("com.android.library") ||
            project.pluginManager.hasPlugin("com.android.application")
        return if (android) "${project.path}:${base}Debug" else "${project.path}:$base"
    }
    tasks.register("coverageReport") {
        group = "verification"
        description = "Generates per-module Kover XML/HTML line coverage reports."
        dependsOn(coverageProjects.map { coverageTask(it, "koverXmlReport") })
        dependsOn(coverageProjects.map { coverageTask(it, "koverHtmlReport") })
    }
    tasks.register("coverageVerify") {
        group = "verification"
        description = "Fails when a module's line coverage is below its tier floor."
        dependsOn(coverageProjects.map { coverageTask(it, "koverVerify") })
    }
}
