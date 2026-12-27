import java.io.File
import java.nio.file.Files
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Locale
import java.util.Properties
import org.gradle.api.GradleException
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    id("raven.compose.compiler")
    alias(libs.plugins.kotlin.serialization)
    // Compose screenshot verification (Roborazzi) for the app shell and top-level surfaces.
    id("raven.screenshots")
}

val releaseMetadataFile: File = rootProject.file("release.properties")
val releaseMetadata: Properties = Properties().apply {
    if (!releaseMetadataFile.isFile) {
        throw GradleException("Missing root release.properties at ${releaseMetadataFile.absolutePath}")
    }
    releaseMetadataFile.inputStream().use { load(it) }
}

val releaseVersionName: String = releaseMetadata.getProperty("versionName")?.trim()
    ?.takeIf { it.isNotEmpty() }
    ?: throw GradleException("release.properties must define non-blank versionName")

val releaseVersionCode: Int = releaseMetadata.getProperty("versionCode")?.trim()?.toIntOrNull()
    ?: throw GradleException("release.properties must define integer versionCode")

val expectedReleaseCertSha256: String = releaseMetadata.getProperty("releaseCertificate")?.trim()
    ?.replace(":", "")
    ?.uppercase(Locale.ROOT)
    ?.takeIf { it.matches(Regex("^[0-9A-F]{64}$")) }
    ?: throw GradleException("release.properties must define valid 64-hex releaseCertificate")

val signingHomeDir: File = providers.environmentVariable("RAVEN_SIGNING_HOME").orNull
    ?.trim()
    ?.takeIf { it.isNotEmpty() }
    ?.let(::File)
    ?: File(providers.systemProperty("user.home").get(), ".raven/signing")

val signingPropsFile: File = File(signingHomeDir, "signing.properties")

data class ExternalReleaseSigning(
    val storeFile: File,
    val storePassword: String,
    val keyAlias: String,
    val keyPassword: String,
)

fun loadExternalReleaseSigning(): ExternalReleaseSigning? {
    if (!signingPropsFile.isFile) return null
    val props = Properties().apply {
        signingPropsFile.inputStream().use { load(it) }
    }
    val rawStorePath = props.getProperty("KEYSTORE_PATH")?.trim().orEmpty()
    val storePassword = props.getProperty("KEYSTORE_PASSWORD")?.trim().orEmpty()
    val keyAlias = props.getProperty("KEY_ALIAS")?.trim().orEmpty()
    val keyPassword = props.getProperty("KEY_PASSWORD")?.trim().orEmpty()
    if (rawStorePath.isEmpty() || storePassword.isEmpty() || keyAlias.isEmpty() || keyPassword.isEmpty()) {
        return null
    }
    val resolvedStoreFile = File(rawStorePath).let { candidate ->
        if (candidate.isAbsolute) candidate else File(signingPropsFile.parentFile, rawStorePath)
    }
    return ExternalReleaseSigning(
        storeFile = resolvedStoreFile,
        storePassword = storePassword,
        keyAlias = keyAlias,
        keyPassword = keyPassword,
    )
}

val externalReleaseSigning: ExternalReleaseSigning? = loadExternalReleaseSigning()

val rustPlugins = providers.gradleProperty("raven.rustPlugins").orNull?.toBooleanStrict() ?: true
val installedBaseTest = providers.gradleProperty("raven.testInstalledBase").orNull == "true"
val rustSqlite = rustPlugins && (providers.gradleProperty("raven.rustSqlite").orNull?.toBooleanStrict() ?: true)
val supportedRustAbis = setOf("arm64-v8a", "x86_64", "armeabi-v7a", "x86")
val rustAbis = providers.gradleProperty("raven.rustAbis").orNull
    ?.split(',')?.map { it.trim() }?.distinct() ?: listOf("arm64-v8a")
rustAbis.forEach { abi ->
    require(abi in supportedRustAbis) { "Invalid raven.rustAbis entry '$abi'. Supported ABIs: $supportedRustAbis" }
}
val rustJni = layout.buildDirectory.dir("generated/rust/jniLibs")
val rustReleaseJni = layout.buildDirectory.dir("generated/rust/releaseJniLibs")
val rustDebugAssets = layout.buildDirectory.dir("generated/rust/debugAssets")

android {
    namespace = "com.raven.app"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "com.raven.app"
        minSdk = 24
        targetSdk = 36
        versionCode = releaseVersionCode
        versionName = releaseVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        val baseDigest = file("site-base.sha256").readText().trim()
        require(baseDigest.matches(Regex("[0-9a-f]{64}")))
        buildConfigField("String", "SITE_BASE_SHA256", "\"$baseDigest\"")
        buildConfigField("boolean", "RUST_PLUGINS", rustPlugins.toString())
        buildConfigField("boolean", "RUST_SQLITE", rustSqlite.toString())
        buildConfigField("String", "RELEASE_CERT_SHA256", "\"$expectedReleaseCertSha256\"")
    }

    // 体积：只保留中英文资源，裁掉依赖库自带的 60+ 语种。
    androidResources {
        localeFilters += listOf("zh", "en")
    }

    signingConfigs {
        if (externalReleaseSigning != null) {
            create("release") {
                storeFile = externalReleaseSigning.storeFile
                storePassword = externalReleaseSigning.storePassword
                keyAlias = externalReleaseSigning.keyAlias
                keyPassword = externalReleaseSigning.keyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // OPT-E3: 显式 lint 策略，与 build-logic 的库约定插件保持同一档位。
    // 已收紧为 warningsAsErrors = true；仅禁用与工程既定策略冲突的 5 项非代码缺陷提示
    // （版本目录锁定依赖版本、Gradle/AGP 发行版按 Wrapper 锁定、批准的 targetSdk=36、正式包仅打包 arm64-v8a），严禁基线掩盖。
    // AndroidGradlePluginVersion / GradleDependency 会联网探测上游最新版本，上游一发布新版本就会在
    // 固定版本策略下把构建判红（2026-12-25 CI 因此失败），故与 NewerVersionAvailable 同族禁用。
    lint {
        abortOnError = true
        warningsAsErrors = true
        disable += setOf("NewerVersionAvailable", "AndroidGradlePluginVersion", "GradleDependency", "OldTargetApi", "ChromeOsAbiSupport")
        checkReleaseBuilds = true
        checkDependencies = false
        ignoreTestSources = true
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        // 体积：压缩 .so，缩小下载体积（安装后由系统解压，磁盘占用略增）。
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += setOf(
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/*.txt",
                "META-INF/**/LICENSE*",
                "META-INF/**/NOTICE*",
                "META-INF/**/*.txt",
            )
        }
    }

    sourceSets.named("main") {
        assets.directories.add(rootProject.file("tools/site-canary/build/site-base/assets").path)
    }
    if (rustPlugins) {
        sourceSets.named("debug") {
            jniLibs.directories.add(rustJni.get().asFile.absolutePath)
            assets.directories.add(rustDebugAssets.get().asFile.absolutePath)
        }
        sourceSets.named("release") {
            jniLibs.directories.add(rustReleaseJni.get().asFile.absolutePath)
        }
    }

    providers.gradleProperty("raven.siteTestAssets").orNull?.let { folder ->
        sourceSets.named("androidTest") { assets.directories.add(folder) }
    }

    if (findProject(":shared:core-bridge") != null) {
        sourceSets.named("debug") {
            kotlin.directories.add("src/v2/kotlin")
            jniLibs.directories.add(rootProject.file("shared/core-bridge/build/native/android/jniLibs").path)
            assets.directories.add(rootProject.file("shared/core-bridge/build/generated/wasm-plugins").path)
        }
        sourceSets.named("testDebug") { kotlin.directories.add("src/v2Test/kotlin") }
        sourceSets.named("androidTest") { kotlin.directories.add("src/v2AndroidTest/kotlin") }
    }

    val r8Smoke = providers.gradleProperty("raven.r8Smoke").orNull == "true"
    if (r8Smoke) {
        sourceSets.named("debug") {
            manifest.srcFile("src/r8Smoke/AndroidManifest.xml")
            kotlin.directories.add("src/r8Smoke/kotlin")
        }
    }

    buildTypes {
        configureEach {
            if (name == "release" || (name == "debug" && r8Smoke)) {
                isMinifyEnabled = true
                isShrinkResources = true
                proguardFiles(
                    getDefaultProguardFile("proguard-android-optimize.txt"),
                    "proguard-rules.pro",
                    rootProject.file("tools/site-canary/build/site-base/host.pro"),
                )
            }
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            // Give R8 the same optimization conditions as Release in the smoke build.
            if (r8Smoke) isDebuggable = false
        }
        release {
            // 体积：正式包只保留 arm64-v8a；32 位与模拟器 ABI 仅供 debug/模拟器使用。
            ndk {
                abiFilters += listOf("arm64-v8a")
            }
            signingConfigs.findByName("release")?.let { releaseSigning ->
                signingConfig = releaseSigning
            }
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        // App-level platform logic (diagnostics, launch requests) is covered by Robolectric tests.
        unitTests.isIncludeAndroidResources = true
    }
}

if (rustPlugins) {
    val crate = rootProject.file("rust/raven-parsers")
    val ndk = androidComponents.sdkComponents.sdkDirectory.get().dir("ndk/${libs.versions.rustNdk.get()}")
    val offline = gradle.startParameter.isOffline
    fun Exec.configureRustBuild(abis: List<String>, jniDir: File) {
        group = "build"
        description = "Build Rust JNI libraries for API 24+ (${abis.joinToString()})"
        workingDir(crate)
        inputs.files(crate.resolve("Cargo.toml"), crate.resolve("Cargo.lock"))
        inputs.dir(crate.resolve("src"))
        inputs.dir(crate.resolve("crates"))
        inputs.property("ndk", ndk.asFile.absolutePath)
        inputs.property("installedBaseTest", installedBaseTest)
        inputs.property("sqliteFeature", rustSqlite)
        inputs.property("abis", abis)
        environment("ANDROID_NDK_HOME", ndk.asFile.absolutePath)
        environment("ANDROID_NDK_ROOT", ndk.asFile.absolutePath)
        commandLine("cargo", "ndk")
        abis.forEach { abi -> args("-t", abi) }
        args("--platform", "24", "-o", jniDir.absolutePath, "build", "--release", "--locked", "-p", "raven-parsers")
        if (installedBaseTest) args("--features", "device-metrics")
        if (rustSqlite) args("--features", "sqlite")
        if (offline) args("--offline")
    }
    val buildRustPlugins = tasks.register<Exec>("buildRustPlugins") {
        val jniDir = rustJni.get().asFile
        configureRustBuild(rustAbis, jniDir)
        outputs.files(rustAbis.map { jniDir.resolve("$it/libraven_parsers.so") })
        // cargo-ndk leaves previous targets in the source directory when the ABI list shrinks.
        val staleLibraries = (supportedRustAbis - rustAbis).map { jniDir.resolve("$it/libraven_parsers.so") }
        doFirst {
            staleLibraries.forEach { Files.deleteIfExists(it.toPath()) }
        }
    }
    val buildRustRelease = tasks.register<Exec>("buildRustRelease") {
        val jniDir = rustReleaseJni.get().asFile
        configureRustBuild(listOf("arm64-v8a"), jniDir)
        outputs.file(jniDir.resolve("arm64-v8a/libraven_parsers.so"))
    }
    tasks.matching {
        it.name == "mergeDebugJniLibFolders" || it.name == "mergeDebugNativeLibs" ||
            (it.name.contains("lint", ignoreCase = true) && it.name.contains("Debug"))
    }.configureEach { dependsOn(buildRustPlugins) }
    tasks.matching {
        it.name == "mergeReleaseJniLibFolders" || it.name == "mergeReleaseNativeLibs" ||
            (it.name.contains("lint", ignoreCase = true) && it.name.contains("Release"))
    }.configureEach { dependsOn(buildRustRelease) }

    // Test current site sources with the matching host, without replacing the release pin.
    val stageRustDebugSites = tasks.register<Sync>("stageRustDebugSites") {
        dependsOn(":tools:site-canary:bundleSiteBase")
        from(rootProject.file("tools/site-canary/build/site-base")) {
            include("classes.dex", "sha256.txt")
            into("rust-sites")
        }
        into(rustDebugAssets)
    }
    tasks.matching {
        it.name == "mergeDebugAssets" || (it.name.contains("lint", ignoreCase = true) && it.name.contains("Debug"))
    }.configureEach { dependsOn(stageRustDebugSites) }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// Release and minified smoke builds need the host rules. Offline device tests need the separate DEX.
tasks.matching {
    it.name in setOf("preReleaseBuild", "preDebugBuild", "preDebugAndroidTestBuild", "mergeDebugAssets", "mergeReleaseAssets")
}.configureEach {
    dependsOn(":tools:site-canary:bundleSiteBase")
}

val validateReleaseSigningTask = tasks.register("validateReleaseSigning") {
    group = "verification"
    description = "Validates external Raven release signing properties, keystore presence, and SHA-256 certificate match."
    doLast {
        if (!signingPropsFile.isFile) {
            throw GradleException(
                "Release signing properties not found at ${signingPropsFile.absolutePath}. " +
                    "Set RAVEN_SIGNING_HOME or place signing.properties under ~/.raven/signing/.",
            )
        }
        val signing = loadExternalReleaseSigning()
            ?: throw GradleException(
                "Incomplete signing.properties at ${signingPropsFile.absolutePath}. " +
                    "Required keys: KEYSTORE_PATH, KEYSTORE_PASSWORD, KEY_ALIAS, KEY_PASSWORD.",
            )
        if (!signing.storeFile.isFile) {
            throw GradleException("Release keystore not found at ${signing.storeFile.absolutePath}.")
        }
        val keyStore = KeyStore.getInstance("PKCS12")
        signing.storeFile.inputStream().use { input ->
            keyStore.load(input, signing.storePassword.toCharArray())
        }
        val cert = keyStore.getCertificate(signing.keyAlias)
            ?: throw GradleException("Key alias '${signing.keyAlias}' not found in release keystore.")
        keyStore.getKey(signing.keyAlias, signing.keyPassword.toCharArray())
            ?: throw GradleException("Private key for alias '${signing.keyAlias}' could not be loaded from release keystore.")
        val actualSha256 = MessageDigest.getInstance("SHA-256")
            .digest(cert.encoded)
            .joinToString("") { b -> String.format(Locale.ROOT, "%02X", b) }
        if (!actualSha256.equals(expectedReleaseCertSha256, ignoreCase = true)) {
            throw GradleException(
                "Release keystore SHA-256 ($actualSha256) does not match release.properties " +
                    "releaseCertificate ($expectedReleaseCertSha256).",
            )
        }
        logger.lifecycle("validateReleaseSigning PASSED (alias=${signing.keyAlias}, SHA-256=$actualSha256)")
    }
}

tasks.matching {
    it.name in setOf("assembleRelease", "bundleRelease", "packageRelease")
}.configureEach {
    dependsOn(validateReleaseSigningTask)
}

// Guards the checked-in Baseline Profile so a refactor cannot silently drop it from release builds.
tasks.register("verifyBaselineProfile") {
    group = "verification"
    description = "Asserts the Baseline Profile exists, is non-trivial, and covers startup/player/reader."
    val profileFile = layout.projectDirectory.file("src/main/baseline-prof.txt")
    inputs.file(profileFile)
    doLast {
        val file = profileFile.asFile
        check(file.isFile) { "Missing Baseline Profile at ${file.path}" }
        val rules = file.readLines().map(String::trim)
            .filter { it.isNotEmpty() && !it.startsWith("#") }
        check(rules.size >= 20) { "Baseline Profile has only ${rules.size} rules; expected >= 20." }
        listOf(
            "com/raven/app/RavenApplication;",
            "com/raven/app/MainActivity;",
            "com/raven/app/PlayerActivity;",
            "com/raven/app/feature/reader/ReaderViewModel;",
        ).forEach { symbol ->
            check(rules.any { it.contains(symbol) }) { "Baseline Profile missing $symbol" }
        }
        logger.lifecycle("verifyBaselineProfile PASSED (${rules.size} rules)")
    }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:common"))
    implementation(project(":core:site-spi"))
    implementation(project(":core:security"))
    implementation(project(":core:network"))
    implementation(project(":core:database"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:media"))
    // Instrumentation shares the host class loader. Bundling site classes there would shadow the pinned DEX.
    listOf("video", "comic", "gallery", "audio", "novel").forEach { group ->
        testImplementation(project(":sites:$group"))
        if (installedBaseTest) androidTestCompileOnly(project(":sites:$group"))
        else androidTestImplementation(project(":sites:$group"))
    }
    implementation(project(":feature:browse"))
    implementation(project(":feature:library"))
    implementation(project(":feature:player"))
    implementation(project(":feature:reader"))
    implementation(project(":feature:settings"))
    implementation(project(":feature:widget"))
    if (findProject(":shared:core-bridge") != null) {
        debugImplementation(project(":shared:core-bridge"))
        debugImplementation(project(":shared:designsystem"))
        debugImplementation(project(":shared:ui-shell"))
        debugImplementation(libs.androidx.datastore.preferences)
    }

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.coil.compose)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(platform(libs.koin.bom))
    implementation(libs.koin.android)
    implementation(libs.koin.androidx.compose)
    implementation(libs.koin.androidx.workmanager)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.koin.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(platform(libs.androidx.compose.bom))

    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.test.ext.junit)
    // The device update test serves a locally signed channel from the device itself.
    androidTestImplementation(libs.okhttp.mockwebserver)
    androidTestImplementation("com.squareup.okhttp3:okhttp-tls:${libs.versions.okhttp.get()}")
    androidTestImplementation(libs.androidx.test.espresso.core)
    // Compose Preview tooling: only in the debug variant, previews live in src/debug.
    debugImplementation(libs.androidx.compose.ui.tooling)
}
