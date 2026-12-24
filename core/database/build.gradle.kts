plugins {
    id("raven.android.library")
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.androidx.room)
}

android {
    namespace = "com.raven.app.core.database"

    sourceSets {
        getByName("androidTest").assets.directories.add("$projectDir/schemas")
        getByName("test").resources.directories.add("$projectDir/schemas")
        if (providers.gradleProperty("raven.rustPlugins").orNull?.toBooleanStrict() ?: true) {
            getByName("androidTest").jniLibs.directories.add(
                rootProject.layout.projectDirectory.dir("app/build/generated/rust/jniLibs").asFile.absolutePath,
            )
        }
    }
}

if (providers.gradleProperty("raven.rustPlugins").orNull?.toBooleanStrict() ?: true) {
    tasks.matching { it.name == "mergeDebugAndroidTestJniLibFolders" }.configureEach {
        dependsOn(":app:buildRustPlugins")
    }
}

room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    api(project(":core:model"))
    implementation(project(":core:common"))

    api(libs.androidx.room.runtime)
    api(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    api(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(platform(libs.koin.bom))
    implementation(libs.koin.android)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.androidx.room.testing)
    testImplementation(libs.sqlite.jdbc)

    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.room.testing)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
