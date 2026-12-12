package com.raven.app.feature.library

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Locks the DESIGN_SYSTEM v3.2 §8.4 non-blocking onboarding rule for `:feature:library`:
 * first-run guidance must render as an inline banner inside the page content flow, never as a
 * blocking modal tutorial dialog.
 */
class RavenLibraryTutorialGateTest {
    @Test
    fun libraryMainSourcesNeverCallBlockingTutorialDialog() {
        val offenders = libraryMainSources()
            .filter { it.readText().contains(BLOCKING_TUTORIAL_CALL) }
            .map { it.relativeTo(resolveRepoRoot()).path.replace(File.separatorChar, '/' ) }
        assertTrue(
            "Blocking RavenFeatureTutorialDialog( calls must not remain under feature/library/src/main: $offenders",
            offenders.isEmpty(),
        )
    }

    @Test
    fun libraryTutorialsRenderInlineBanners() {
        INLINE_TUTORIAL_FILES.forEach { fileName ->
            val source = librarySource(fileName)
            assertTrue(
                "$fileName must render the first-run guide with RavenInlineBanner( (§8.4)",
                source.contains("RavenInlineBanner("),
            )
        }
    }

    @Test
    fun libraryInlineGuidesKeepBothDismissEntries() {
        val shelfHub = librarySource("ShelfHubTutorial.kt")
        assertTrue("ShelfHubTutorial.kt must keep the 知道了 entry", shelfHub.contains("知道了"))
        assertTrue("ShelfHubTutorial.kt must keep the 跳过全部引导 entry", shelfHub.contains("跳过全部引导"))
        assertTrue(
            "ShelfHubTutorial.kt must wire 知道了 to the original onComplete callback",
            shelfHub.contains("onClick = onCompleteTutorial"),
        )
        assertTrue(
            "ShelfHubTutorial.kt must wire 跳过全部引导 to the original onSkipAll callback",
            shelfHub.contains("onClick = onSkipAllTutorials"),
        )

        val subscriptions = librarySource("SubscriptionDialogs.kt")
        assertTrue("SubscriptionDialogs.kt must keep the 知道了 entry", subscriptions.contains("知道了"))
        assertTrue("SubscriptionDialogs.kt must keep the 跳过全部引导 entry", subscriptions.contains("跳过全部引导"))
        assertTrue(
            "SubscriptionDialogs.kt must wire 知道了 to completeSubscriptionsTutorial",
            subscriptions.contains("actions.ui.completeSubscriptionsTutorial"),
        )
        assertTrue(
            "SubscriptionDialogs.kt must wire 跳过全部引导 to skipAllTutorials",
            subscriptions.contains("actions.ui.skipAllTutorials"),
        )
    }

    private fun librarySource(fileName: String): String =
        File(resolveRepoRoot(), "$LIBRARY_SOURCE_DIR/$fileName").readText()

    private fun libraryMainSources(): List<File> =
        File(resolveRepoRoot(), LIBRARY_MAIN_DIR)
            .walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .toList()

    private fun resolveRepoRoot(): File {
        var current: File? = File(System.getProperty("user.dir") ?: ".").canonicalFile
        while (current != null) {
            if (File(current, "settings.gradle.kts").isFile && File(current, "feature/library").isDirectory) {
                return current
            }
            current = current.parentFile
        }
        error("Unable to resolve Raven repository root from ${System.getProperty("user.dir")}")
    }

    private companion object {
        const val LIBRARY_MAIN_DIR = "feature/library/src/main"
        const val LIBRARY_SOURCE_DIR = "feature/library/src/main/kotlin/com/raven/app/feature/library"
        const val BLOCKING_TUTORIAL_CALL = "RavenFeatureTutorialDialog("
        val INLINE_TUTORIAL_FILES = listOf("ShelfHubTutorial.kt", "SubscriptionDialogs.kt")
    }
}
