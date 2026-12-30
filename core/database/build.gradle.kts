plugins {
    id("raven.android.library")
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.raven.app.core.database"

    testFixtures { enable = true }

    sourceSets {
        getByName("androidTest").assets.directories.add("$projectDir/schemas")
        getByName("test").resources.directories.add("$projectDir/schemas")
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

// Historical Room files are immutable inputs for Rust. Only test fixtures run the processor.
val roomExport = layout.buildDirectory.dir("roomFixtures")
ksp {
    arg("room.schemaLocation", roomExport.get().asFile.absolutePath)
}

val schemaPath = "com.raven.app.core.database.RavenDatabase/20.json"
val fixtureSchema = roomExport.map { it.file(schemaPath) }
tasks.matching { it.name == "kspDebugTestFixturesKotlin" }.configureEach {
    outputs.file(fixtureSchema)
}

val verifyRoomIsolation = tasks.register("verifyRoomIsolation") {
    group = "verification"
    description = "Check the Room rollback fixture against v20 and keep Room out of production dependency graphs."
    dependsOn("kspDebugTestFixturesKotlin")
    val historical = layout.projectDirectory.file("schemas/$schemaPath")
    inputs.files(historical, fixtureSchema)
    val production = listOf("debug", "release").flatMap { variant ->
        listOf("CompileClasspath", "RuntimeClasspath").map { variant + it }
    }
    val dependenciesByVariant = production.associateWith { name ->
        val graph = configurations.getByName(name).incoming.resolutionResult
        providers.provider {
            graph.allComponents.mapNotNull { it.moduleVersion }
                .filter { it.group == "androidx.room" || it.group == "androidx.sqlite" }
                .map { it.toString() }
        }
    }
    dependenciesByVariant.forEach { (name, modules) -> inputs.property(name, modules) }
    doLast {
        check(fixtureSchema.get().asFile.readLines() == historical.asFile.readLines()) {
            "The Room test fixture no longer matches the historical v20 schema"
        }
        dependenciesByVariant.forEach { (name, modules) ->
            check(modules.get().isEmpty()) { "Unexpected Room/SQLite dependency on $name: ${modules.get()}" }
        }
    }
}

tasks.matching { it.name == "testDebugUnitTest" || it.name == "check" }.configureEach {
    dependsOn(verifyRoomIsolation)
}

dependencies {
    api(project(":core:model"))
    implementation(project(":core:common"))

    testFixturesApi(libs.androidx.room.runtime)
    testFixturesImplementation(project(":core:common"))
    testFixturesImplementation(libs.kotlinx.serialization.json)
    add("kspTestFixtures", libs.androidx.room.compiler)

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
