package com.raven.app.feature.browse

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** v4.0: list chrome must leave room for the floating bottom navigation capsule. */
class ScrollEdgeClearanceTest {
    @Test
    fun `scroll to top buttons clear the floating bottom bar`() {
        val roots = listOf("feature/browse/src/main/kotlin/com/raven/app/feature/browse", "feature/library/src/main/kotlin/com/raven/app/feature/library")
        val violations = roots.flatMap { root -> collectKotlin(File(repoRoot(), root)) }
            .filter { file -> file.readText().lines().any { it.contains("RavenScrollToTopButton") } }
            .flatMap { file ->
                file.readText().lines().filter { line ->
                    line.contains("bottom = ") && !line.contains("bottom = 96.dp") && line.contains(".align(Alignment.BottomEnd)")
                }.map { "$file: $it" }
            }
        assertTrue("Scroll-to-top buttons must clear the floating nav bar: " + violations.joinToString(" | "), violations.isEmpty())
    }

    @Test
    fun `list bottom padding reserves space above the floating bar`() {
        val files = listOf(
            "feature/browse/src/main/kotlin/com/raven/app/feature/browse/CinemaFeedList.kt",
            "feature/browse/src/main/kotlin/com/raven/app/feature/browse/ExploreGrids.kt",
            "feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadListContent.kt",
            "feature/library/src/main/kotlin/com/raven/app/feature/library/HistoryRows.kt",
            "feature/library/src/main/kotlin/com/raven/app/feature/library/InboxCollection.kt",
            "feature/library/src/main/kotlin/com/raven/app/feature/library/FavoritesListContent.kt",
        )
        files.forEach { path ->
            val source = File(repoRoot(), path).readText()
            val hasClearance = source.lines().any { line ->
                line.contains("bottom") && (line.contains("104.dp") || line.contains("100.dp") || line.contains("96.dp") && !line.contains("RavenScrollToTopButton"))
            } || source.contains("PageBottom + 72.dp")
            assertTrue("$path must reserve scroll clearance above the floating nav bar (snippet: " + source.lines().firstOrNull { it.contains("PaddingValues") } + ")", hasClearance)
        }
    }

    private fun collectKotlin(root: File): List<File> =
        if (!root.isDirectory) emptyList() else root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    private fun repoRoot(): File {
        var current: File? = File(System.getProperty("user.dir") ?: ".").canonicalFile
        while (current != null) {
            if (File(current, "settings.gradle.kts").isFile) return current
            current = current.parentFile
        }
        error("Unable to resolve repo root")
    }
}
