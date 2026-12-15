plugins {
    id("raven.compose.library")
    id("raven.screenshots")
}

android {
    namespace = "com.raven.app.feature.browse"
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:common"))
    implementation(project(":core:site-spi"))
    implementation(project(":core:network"))
    implementation(project(":core:database"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:media"))

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(platform(libs.koin.bom))
    implementation(libs.koin.androidx.compose)

    // Compose Preview tooling: only in the debug variant, previews live in src/debug.
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    add("testDebugImplementation", project(":sites:video"))
    add("testDebugImplementation", project(":sites:gallery"))
    add("testDebugImplementation", project(":sites:comic"))
    // Navigation-level restore test: real NavHost + type-safe routes for the search round trip.
    add("testDebugImplementation", libs.androidx.navigation.compose)
}
