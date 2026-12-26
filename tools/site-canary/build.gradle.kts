import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.jvm")
    alias(libs.plugins.kotlin.serialization)
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    providers.gradleProperty("siteSources").orNull?.let { folder ->
        sourceSets.named("main") { kotlin.srcDir(folder) }
    }
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

application {
    mainClass.set("com.raven.app.tools.sitecanary.MainKt")
}

val siteCompiler = configurations.create("siteCompiler") { isTransitive = false }

dependencies {
    siteCompiler(libs.android.dex.compiler)
    implementation(project(":core:site-spi"))
    implementation(project(":sites:video"))
    implementation(project(":sites:comic"))
    implementation(project(":sites:gallery"))
    implementation(project(":sites:audio"))
    implementation(project(":sites:novel"))

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(platform(libs.koin.bom))
    implementation(libs.koin.core)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

// The plugin contract test checks the guide against the registry installed by SiteBase.
tasks.test {
    filter.excludeTestsMatching("*PortableWorkerTest")
    inputs.file(rootProject.file("docs/SITE_PLUGIN_GUIDE.md")).withPathSensitivity(PathSensitivity.RELATIVE)
}

val rustHostLibDir = rootProject.layout.projectDirectory.dir("rust/raven-parsers/target/debug").asFile

val workerCrate = rootProject.file("rust/raven-parsers/crates/site-worker")
val workerTarget = rootProject.file("rust/raven-parsers/target/site-worker")
val workerModule = workerTarget.resolve("wasm32-unknown-unknown/release/raven_site_worker.wasm")
val buildSiteModule = tasks.register<Exec>("buildSiteModule") {
    workingDir(workerCrate)
    environment("CARGO_TARGET_DIR", workerTarget)
    commandLine("cargo", "build", "--locked", "--release", "--target", "wasm32-unknown-unknown")
    if (gradle.startParameter.isOffline) args("--offline")
    inputs.dir(workerCrate)
    inputs.dir(rootProject.file("rust/raven-parsers/crates/raven-core/src"))
    outputs.file(workerModule)
}

val workerTest = tasks.register<Test>("workerTest") {
    dependsOn(buildSiteModule, ":buildRustHost")
    inputs.file(workerModule)
    systemProperty("raven.workerModule", workerModule.absolutePath)
    group = "verification"
    description = "Exercise the isolated site protocol without the APK or its native library"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    filter.includeTestsMatching("*PortableWorkerTest")
    systemProperty("raven.rustAutoLoad", "false")
    systemProperty("java.library.path", rustHostLibDir.absolutePath)
}

tasks.check { dependsOn(workerTest) }

// The distributable worker and site DEX files are never packaged into the host APK.
tasks.register<JavaExec>("bundleSites") {
    group = "distribution"
    description = "Build a shared isolated worker and independent site DEX packages"
    dependsOn(workerTest)
    inputs.file(workerModule)
    systemProperty("raven.workerModule", workerModule.absolutePath)
    classpath(tasks.jar, configurations.runtimeClasspath)
    mainClass.set("com.raven.app.tools.sitecanary.BundleSitesKt")
    val folder = layout.buildDirectory.dir(if (providers.gradleProperty("siteSources").isPresent) "external-sites" else "site-plugins")
    val site = providers.gradleProperty("site").orElse("")
    val entries = providers.gradleProperty("siteEntry").orElse("")
    val origins = providers.gradleProperty("signedSiteOrigins").orElse("")
    inputs.property("site", site)
    inputs.property("siteEntry", entries)
    inputs.property("signedSiteOrigins", origins)
    inputs.files(siteCompiler)
    inputs.file(providers.environmentVariable("ANDROID_HOME").map { File(it, "platforms/android-37.1/android.jar") })
    // Signed indexes and signatures beside the draft belong to the publisher.
    outputs.file(folder.map { it.file("draft.json") })
    outputs.files(folder.map { it.asFileTree.matching { include("*.dex") } })
    args(folder.get().asFile, site.get(), siteCompiler.singleFile, entries.get(), origins.get())
}

tasks.register<JavaExec>("fuzzyCompare") {
    group = "verification"
    description = "Compare exact search against the layer-1 rewritten search across all live sites"
    dependsOn(":buildRustHost")
    classpath(tasks.jar, configurations.runtimeClasspath)
    mainClass.set("com.raven.app.tools.sitecanary.FuzzyCompareKt")
    systemProperty("java.library.path", rustHostLibDir.absolutePath)
    systemProperty("raven.rustAutoLoad", "true")
    // Slow sites otherwise count as timeouts instead of real zero-result samples.
    systemProperty("raven.canary.requestTimeoutMs", providers.gradleProperty("canaryRequestTimeoutMs").orNull ?: "25000")
}

val baseFolder = layout.buildDirectory.dir("site-base")
tasks.register<JavaExec>("bundleSiteBase") {
    group = "distribution"
    description = "Build the immutable API 24+ baseline DEX and trace its host ABI for R8"
    dependsOn(":buildRustHost")
    classpath(tasks.jar, configurations.runtimeClasspath)
    mainClass.set("com.raven.app.tools.sitecanary.BundleSiteBaseKt")
    systemProperty("java.library.path", rustHostLibDir.absolutePath)
    systemProperty("raven.rustAutoLoad", "true")
    inputs.files(siteCompiler)
    outputs.dir(baseFolder)
    args(baseFolder.get().asFile, siteCompiler.singleFile)
}
