pluginManagement {
    includeBuild("build-logic")

    repositories {
        google()
        if (System.getenv("CI") == "true") {
            maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        if (System.getenv("CI") == "true") {
            maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
        }
        mavenCentral()
    }
}

rootProject.name = "Raven"

include(
    ":app",
    ":core:model",
    ":core:common",
    ":core:site-spi",
    ":core:security",
    ":core:network",
    ":core:database",
    ":core:designsystem",
    ":core:media",
    ":sites:video",
    ":sites:comic",
    ":sites:gallery",
    ":sites:audio",
    ":sites:novel",
    ":feature:browse",
    ":feature:library",
    ":feature:player",
    ":feature:reader",
    ":feature:settings",
    ":feature:widget",
    ":tools:site-canary",
    ":shared:core-bridge",
    ":shared:designsystem",
    ":shared:feature-browse",
    ":shared:feature-reader",
    ":shared:feature-library",
    ":shared:feature-player",
    ":shared:feature-settings",
    ":shared:ui-shell",
    ":apps:windowsApp",
)
