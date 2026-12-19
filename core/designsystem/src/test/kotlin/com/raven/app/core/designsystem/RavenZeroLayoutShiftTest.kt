package com.raven.app.core.designsystem

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DESIGN_SYSTEM v4.0 zero-CLS gates: images keep a locked aspect ratio, avatars keep a required
 * size, list rows never animate their layout size, and scroll-linked visuals paint in the draw phase.
 */
class RavenZeroLayoutShiftTest {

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

    private fun designSystemSource(relativePath: String): String =
        File(repoRoot(), "core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/$relativePath").readText()

    private fun componentSources(): List<File> =
        File(repoRoot(), "core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component")
            .walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .toList()

    @Test
    fun `image hosts lock their aspect ratio so covers never reflow`() {
        listOf(
            "component/RavenCoverFrame.kt",
            "component/RavenGalleryCard.kt",
            "component/RavenWorkOverview.kt",
            "component/RavenSkeletons.kt",
            "component/RavenStateSkeletons.kt",
        ).forEach { path ->
            assertTrue(
                "$path must lock an aspect ratio to avoid layout jumps",
                designSystemSource(path).contains("aspectRatio("),
            )
        }
    }

    @Test
    fun `avatars keep a required size so long text cannot squeeze them`() {
        assertTrue(designSystemSource("component/RavenAvatar.kt").contains("requiredSize("))
    }

    @Test
    fun `list components never animate their layout size`() {
        val offenders = componentSources()
            .filter { it.name != "RavenTutorialContent.kt" }
            .filter { it.readText().contains("animateDpAsState(") }
            .map { it.name }
        assertTrue("only the onboarding tutorial may animate Dp, found $offenders", offenders.isEmpty())
    }

    @Test
    fun `scroll linked visuals paint in the draw phase`() {
        assertTrue(designSystemSource("theme/RavenScrollEdgeMask.kt").contains("drawBehind"))
        assertTrue(designSystemSource("component/RavenWorkDetailScaffold.kt").contains("graphicsLayer"))
    }

    @Test
    fun `floating scroll to top button keeps a fixed size`() {
        assertTrue(designSystemSource("component/RavenScrollToTopButton.kt").contains(".size("))
    }
}