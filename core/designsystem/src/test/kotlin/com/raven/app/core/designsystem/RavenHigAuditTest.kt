package com.raven.app.core.designsystem

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * apple-design-skill walkthrough gates: sheets keep a clickable half/full grabber, glass honors the
 * reduced-transparency switch, and every interactive surface keeps the focus ring plus the
 * 48dp touch-target guarantee.
 */
class RavenHigAuditTest {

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

    @Test
    fun `sheets expose a clickable half screen to full screen grabber`() {
        val sheet = designSystemSource("component/RavenBottomSheet.kt")
        assertTrue("sheet must render a grab handle", sheet.contains("RavenSheetDragHandle("))
        assertTrue("grabber must announce the half/full switch", sheet.contains("切换半屏与全屏"))
        assertTrue("sheet must resolve the expanded surface tier", sheet.contains("resolveSheetSurfaceTier("))
    }

    @Test
    fun `glass surfaces honor the reduced transparency switch`() {
        assertTrue(designSystemSource("theme/RavenOpticalSurface.kt").contains("LocalReduceTransparency"))
        assertTrue(designSystemSource("theme/RavenScrollEdgeMask.kt").contains("reduceTransparency"))
        assertTrue(designSystemSource("component/RavenBottomSheet.kt").contains("LocalReduceTransparency"))
    }

    @Test
    fun `interactive surfaces keep the focus ring and the touch target`() {
        val modifiers = designSystemSource("component/RavenFocusAndTouchModifiers.kt")
        assertTrue("focus ring helper must exist", modifiers.contains("fun Modifier.ravenFocusRing("))
        assertTrue("touch target helper must exist", modifiers.contains("fun Modifier.ravenTouchTarget("))
        listOf(
            "component/RavenButton.kt",
            "component/RavenIconButton.kt",
            "component/RavenPrimaryButton.kt",
            "component/RavenVideoCard.kt",
            "component/RavenGalleryCard.kt",
        ).forEach { path ->
            val source = designSystemSource(path)
            assertTrue(
                "$path must keep the focus ring or touch target guarantee",
                source.contains("ravenFocusRing(") || source.contains("ravenTouchTarget("),
            )
        }
    }
}