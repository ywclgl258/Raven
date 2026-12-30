plugins {
    id("raven.android.library")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.raven.app.core.media"

    sourceSets {
        named("main") { kotlin.directories.add("src/v2/kotlin") }
        named("testDebug") { kotlin.directories.add("src/v2Test/kotlin") }
        if (providers.gradleProperty("raven.rustPlugins").orNull?.toBooleanStrict() ?: true) {
            getByName("androidTest").jniLibs.directories.add(
                rootProject.layout.projectDirectory.dir("shared/core-bridge/build/native/androidCore/jniLibs").asFile.absolutePath,
            )
        }
    }
}

if (providers.gradleProperty("raven.rustPlugins").orNull?.toBooleanStrict() ?: true) {
    tasks.matching {
        it.name == "mergeDebugAndroidTestJniLibFolders" || it.name == "mergeDebugAndroidTestNativeLibs"
    }.configureEach {
        dependsOn(":shared:core-bridge:buildRavenAndroidCore")
    }
}

dependencies {
    api(project(":core:model"))
    api(project(":core:common"))
    api(project(":core:site-spi"))
    implementation(project(":core:network"))
    implementation(project(":core:database"))

    api(libs.androidx.media3.exoplayer)
    api(libs.androidx.media3.exoplayer.hls)
    api(libs.androidx.media3.exoplayer.dash)
    api(libs.androidx.media3.ui)
    api(libs.androidx.media3.database)
    api(libs.androidx.media3.session)
    api(libs.androidx.work.runtime.ktx)

    implementation(libs.androidx.core.ktx)
    implementation("io.coil-kt.coil3:coil:${libs.versions.coil3.get()}")
    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(platform(libs.koin.bom))
    implementation(libs.koin.android)
    implementation(libs.koin.androidx.workmanager)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation("com.squareup.okhttp3:okhttp-tls:${libs.versions.okhttp.get()}")

    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.core)
}
