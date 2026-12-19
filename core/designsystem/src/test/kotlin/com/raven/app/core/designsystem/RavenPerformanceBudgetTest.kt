package com.raven.app.core.designsystem

import com.raven.app.core.designsystem.component.RAVEN_DEFAULT_COLLAPSED_TAG_COUNT
import com.raven.app.core.designsystem.component.RAVEN_DETAIL_ACTION_MAX_SLOTS
import com.raven.app.core.designsystem.theme.RAVEN_GLASS_MAX_CONCURRENT
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DESIGN_SYSTEM v4.0 performance budget gates: production sources never block the main thread or
 * leak coroutine scopes, interactive surfaces opt into the frame-rate helper, and the information
 * budgets that bound per-screen work stay pinned.
 */
class RavenPerformanceBudgetTest {

    private fun repoRoot(): File {
        var current: File? = File(System.getProperty("user.dir") ?: ".").canonicalFile
        while (current != null) {
            if (File(current, "settings.gradle.kts").isFile && File(current, "core/designsystem").isDirectory) {
                return current
            }
            current = current.parentFile
        }
        error("Unable to resolve Raven repo root")
    }

    private fun productionSources(): List<File> = listOf("core", "feature", "app")
        .flatMap { group ->
            val groupDir = File(repoRoot(), group)
            groupDir.walkTopDown()
                .filter { it.isFile && it.extension == "kt" && it.path.contains(File.separator + "src" + File.separator + "main") }
                .toList()
        }

    private fun designSystemSource(relativePath: String): String =
        File(repoRoot(), "core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/$relativePath").readText()

    @Test
    fun `production sources never block the main thread`() {
        val offenders = productionSources()
            .filter { it.readText().contains("Thread.sleep(") }
            .map { it.path }
        assertTrue("Thread.sleep is forbidden in production sources: $offenders", offenders.isEmpty())
    }

    @Test
    fun `production sources never leak coroutine scopes`() {
        val offenders = productionSources()
            .filter { it.readText().contains("GlobalScope.") }
            .map { it.path }
        assertTrue("GlobalScope is forbidden in production sources: $offenders", offenders.isEmpty())
    }

    @Test
    fun `interactive surfaces opt into the frame rate helper`() {
        assertTrue(designSystemSource("motion/RavenFrameRate.kt").contains("ravenMotionFrameRate"))
        assertTrue(designSystemSource("theme/RavenMotion.kt").contains("interactiveSpringSpec"))
        assertTrue(designSystemSource("component/RavenScrollToTopButton.kt").contains("ravenMotionFrameRate"))
        assertTrue(designSystemSource("component/RavenVisualHud.kt").contains("ravenMotionFrameRate"))
    }

    @Test
    fun `information budgets stay pinned`() {
        assertEquals(5, RAVEN_DETAIL_ACTION_MAX_SLOTS)
        assertEquals(8, RAVEN_DEFAULT_COLLAPSED_TAG_COUNT)
        assertEquals(2, RAVEN_GLASS_MAX_CONCURRENT)
    }
}