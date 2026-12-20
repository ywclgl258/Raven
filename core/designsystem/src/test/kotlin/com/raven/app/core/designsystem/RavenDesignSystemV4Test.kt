package com.raven.app.core.designsystem

import androidx.compose.ui.graphics.Color
import com.raven.app.core.designsystem.theme.RAVEN_EASED_GRADIENT_STOPS
import com.raven.app.core.designsystem.theme.RAVEN_SUBTITLE_MIDDLE_ELLIPSIS_CHARS
import com.raven.app.core.designsystem.theme.RavenEasedGradient
import com.raven.app.core.designsystem.theme.RavenElevationLevel
import com.raven.app.core.designsystem.theme.RavenGlassBudget
import com.raven.app.core.designsystem.theme.RavenGlassVariant
import com.raven.app.core.designsystem.theme.acquireLiveGlass
import com.raven.app.core.designsystem.theme.releaseLiveGlass
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.RavenTypography
import com.raven.app.core.designsystem.theme.allowedTiers
import com.raven.app.core.designsystem.theme.defaultMaterialTier
import com.raven.app.core.designsystem.theme.formatRelativeOrAbsoluteDays
import com.raven.app.core.designsystem.theme.middleEllipsis
import com.raven.app.core.designsystem.theme.resolveClearVariantDimAlpha
import com.raven.app.core.designsystem.theme.resolveRavenShadowSpec
import com.raven.app.core.designsystem.theme.ravenEmphasized
import com.raven.app.core.designsystem.theme.RAVEN_MENU_REVEAL_START_SCALE
import com.raven.app.core.designsystem.theme.RavenDuration
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.component.RAVEN_HIGH_EMPHASIS_ACTION_BUDGET
import com.raven.app.core.designsystem.component.resolveSheetSurfaceTier
import com.raven.app.core.designsystem.component.RAVEN_SKELETON_DELAY_MS
import com.raven.app.core.designsystem.component.shouldRevealSkeleton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RavenDesignSystemV4Test {
    @Test
    fun `glass variants map to allowed v4 tiers and clear dims bright backdrops by 35 percent`() {
        assertEquals(RavenMaterialTier.REGULAR, RavenGlassVariant.Regular.defaultMaterialTier())
        assertEquals(RavenMaterialTier.THIN, RavenGlassVariant.Clear.defaultMaterialTier())
        assertTrue(RavenMaterialTier.ULTRA_THIN in RavenGlassVariant.Clear.allowedTiers())
        assertTrue(RavenMaterialTier.THICK !in RavenGlassVariant.Clear.allowedTiers())
        assertEquals(0.35f, resolveClearVariantDimAlpha(RavenGlassVariant.Clear, brightBackdrop = true), 1e-6f)
        assertEquals(0f, resolveClearVariantDimAlpha(RavenGlassVariant.Clear, brightBackdrop = false), 1e-6f)
        assertEquals(0f, resolveClearVariantDimAlpha(RavenGlassVariant.Regular, brightBackdrop = true), 1e-6f)
    }

    @Test
    fun `glass group budget caps concurrent live regions at two`() {
        val budget = RavenGlassBudget()
        assertTrue(budget.acquire())
        assertTrue(budget.acquire())
        assertEquals(false, budget.acquire())
        budget.release()
        assertTrue(budget.acquire())
        assertEquals(2, budget.active)
    }

    @Test
    fun `elevation content draws zero shadow while higher levels layer contact and ambient shadows`() {
        val content = resolveRavenShadowSpec(RavenElevationLevel.Content, darkTheme = true)
        assertEquals(0f, content.contactAlpha, 0f)
        assertEquals(0f, content.ambientAlpha, 0f)
        val chrome = resolveRavenShadowSpec(RavenElevationLevel.Chrome, darkTheme = true)
        assertTrue(chrome.contactAlpha > 0f && chrome.ambientAlpha > 0f && chrome.rimHighlightAlpha > 0f)
        val modal = resolveRavenShadowSpec(RavenElevationLevel.Modal, darkTheme = true)
        assertTrue(modal.contactBlurDp.value > chrome.contactBlurDp.value)
    }

    @Test
    fun `eased gradient resamples any palette to five non-linear stops`() {
        assertEquals(5, RAVEN_EASED_GRADIENT_STOPS.size)
        val sampled = RavenEasedGradient.sample(listOf(Color.Black, Color.White))
        assertEquals(5, sampled.size)
        val sampled4 = RavenEasedGradient.sample(listOf(Color.Black, Color.Red, Color.Green, Color.White))
        assertEquals(5, sampled4.size)
        val richer = RavenEasedGradient.sample(listOf(Color.Black, Color.Red, Color.Green, Color.Blue, Color.White, Color.Yellow))
        assertEquals(5, richer.size)
    }

    @Test
    fun `middle ellipsis keeps head and tail and relative days switch to absolute after seven`() {
        assertEquals("backup_202…final.zip", middleEllipsis("backup_2026-12-18_very_long_final.zip", 20))
        assertEquals("short", middleEllipsis("short", 20))
        assertEquals("今天", formatRelativeOrAbsoluteDays(0, "2026-12-18"))
        assertEquals("7天前", formatRelativeOrAbsoluteDays(7, "2026-12-18"))
        assertEquals("2026-12-18", formatRelativeOrAbsoluteDays(8, "2026-12-18"))
    }

    @Test
    fun `harmonyos typography uses neutral tracking and emphasized weights`() {
        assertEquals(0f, RavenTypography.displayMedium.letterSpacing.value, 0.01f)
        assertEquals(0f, RavenTypography.displaySmall.letterSpacing.value, 0.01f)
        assertEquals(0f, RavenTypography.headlineLarge.letterSpacing.value, 0.01f)
        assertEquals(0f, RavenTypography.headlineMedium.letterSpacing.value, 0.01f)
        assertEquals(0f, RavenTypography.headlineSmall.letterSpacing.value, 0.01f)
        assertEquals(0f, RavenTypography.titleLarge.letterSpacing.value, 0.01f)
        assertEquals(600, RavenTypography.titleLarge.ravenEmphasized().fontWeight?.weight)
        assertEquals(600, RavenTypography.bodyLarge.ravenEmphasized().fontWeight?.weight)
    }

    @Test
    fun `v4 motion and chrome constants enforce fluid curves and physical reveal`() {
        assertEquals(0f, RavenMotion.FluidEaseOut.transform(0f), 1e-4f)
        assertEquals(1f, RavenMotion.FluidEaseOut.transform(1f), 1e-4f)
        val mid = RavenMotion.FluidEaseOut.transform(0.5f)
        assertTrue("FluidEaseOut must stay above linear (strong ease-out), got $mid", mid > 0.5f)
        assertTrue(RavenMotion.SheetFluidCurve.transform(0.5f) > 0.5f)
        assertTrue(RavenMotion.FluidEaseInExit.transform(0.5f) < 0.5f)
        assertEquals(0.94f, RAVEN_MENU_REVEAL_START_SCALE, 1e-4f)
        assertTrue(RAVEN_MENU_REVEAL_START_SCALE >= 0.90f)
        assertTrue(RavenDuration.Micro < RavenDuration.Enter)
        assertEquals(200L, RAVEN_SKELETON_DELAY_MS)
        assertEquals(com.raven.app.core.designsystem.theme.RavenMaterialTier.ULTRA_THICK, resolveSheetSurfaceTier(com.raven.app.core.designsystem.theme.RavenMaterialTier.REGULAR, expanded = true))
        assertEquals(com.raven.app.core.designsystem.theme.RavenMaterialTier.REGULAR, resolveSheetSurfaceTier(com.raven.app.core.designsystem.theme.RavenMaterialTier.REGULAR, expanded = false))
    }

    @Test
    fun `skeleton anti flash gate stays hidden until the delay elapses`() {
        assertEquals(false, shouldRevealSkeleton(0L))
        assertEquals(false, shouldRevealSkeleton(RAVEN_SKELETON_DELAY_MS - 1L))
        assertEquals(true, shouldRevealSkeleton(RAVEN_SKELETON_DELAY_MS))
        assertEquals(true, shouldRevealSkeleton(1_000L))
        assertEquals(true, shouldRevealSkeleton(0L, delayMs = 0L))
    }

    @Test
    fun `compact media row renders time readout in an untruncated dedicated slot`() {
        val source = java.io.File(repoRoot(), "core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenCompactMediaRow.kt")
            .readText()
        assertTrue("readoutText parameter must exist", source.contains("readoutText"))
        val readoutBlock = source.substringAfter("if (!readoutText.isNullOrBlank())").substringBefore("if (statusContent != null)")
        assertTrue("readout block must render a Text", readoutBlock.contains("Text("))
        assertTrue("readout block must never ellipsize", !readoutBlock.contains("TextOverflow.Ellipsis"))
    }

    @Test
    fun `glass group budget releases live glass slots back to the pool`() {
        val budget = RavenGlassBudget()
        assertTrue(budget.acquireLiveGlass())
        assertTrue(budget.acquireLiveGlass())
        assertFalse(budget.acquireLiveGlass())
        budget.releaseLiveGlass()
        assertTrue(budget.acquireLiveGlass())
        assertEquals(2, budget.active)
    }

    @Test
    fun `work detail scaffold keeps a glass group, clean top edge and bottom clearance`() {
        val source = java.io.File(
            repoRoot(),
            "core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenWorkDetailScaffold.kt",
        ).readText()
        assertTrue("detail scaffold must group its glass chrome", source.contains("RavenGlassGroup {"))
        assertFalse(
            "detail content sits below (not under) the top bar; an overlay mask would render as a dark band",
            source.contains("ravenScrollEdgeMask("),
        )
        assertTrue(
            "scroll-to-top must clear the floating navigation bar",
            source.contains("padding(end = 18.dp, bottom = 96.dp)"),
        )
    }

    @Test
    fun `high emphasis action budget stays at two per surface`() {
        assertEquals(2, RAVEN_HIGH_EMPHASIS_ACTION_BUDGET)
    }

    @Test
    fun `grouped row middle ellipsis budget keeps both path ends`() {
        assertEquals(44, RAVEN_SUBTITLE_MIDDLE_ELLIPSIS_CHARS)
        val longPath = "/storage/emulated/0/Raven/offline/very/long/nested/directory/structure/file_name.mkv"
        val truncated = middleEllipsis(longPath, RAVEN_SUBTITLE_MIDDLE_ELLIPSIS_CHARS)
        assertTrue(truncated.length <= RAVEN_SUBTITLE_MIDDLE_ELLIPSIS_CHARS)
        assertTrue(truncated.startsWith("/storage/"))
        assertTrue(truncated.endsWith(".mkv"))
    }

    @Test
    fun `eased gradient spans full component height instead of collapsing to 1px`() {
        val source = java.io.File(
            repoRoot(),
            "core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenEasedGradient.kt",
        ).readText()
        assertFalse("RavenEasedGradient must not clamp endY to 1f", source.contains("endY = 1f"))
        assertFalse("RavenEasedGradient must not clamp endX to 1f", source.contains("endX = 1f"))
        assertEquals(5, RavenEasedGradient.stops(listOf(Color.Black, Color.White)).size)
    }

    @Test
    fun `adaptive scaffold lets content flow full-bleed under floating glass bar`() {
        val source = java.io.File(
            repoRoot(),
            "core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenAdaptiveScaffold.kt",
        ).readText()
        assertFalse("Scaffold must not hard-crop content with 96.dp bottom padding", source.contains("floatingNavClearance"))
        assertTrue("Scaffold must capture live glass backdrop", source.contains("ravenGlassBackdropSource("))
        assertTrue("Scaffold must bound concurrent live glass surfaces", source.contains("RavenGlassGroup {"))
        assertTrue("Scaffold must yield backdrop recording to child hosts", source.contains("skipWhenDelegated = true"))
    }

    @Test
    fun `tooltip group relays sibling tooltips instantly within window`() {
        var now = 1_000L
        val group = com.raven.app.core.designsystem.component.RavenTooltipGroupState { now }
        assertFalse(group.shouldRelayInstantly())
        group.markClosed()
        now += 200L
        assertTrue(group.shouldRelayInstantly())
        now += 500L
        assertFalse(group.shouldRelayInstantly())
    }

    private fun repoRoot(): java.io.File {
        var current: java.io.File? = java.io.File(System.getProperty("user.dir") ?: ".").canonicalFile
        while (current != null) {
            if (java.io.File(current, "settings.gradle.kts").isFile &&
                java.io.File(current, "core/designsystem").isDirectory
            ) return current
            current = current.parentFile
        }
        error("Unable to resolve Raven repo root")
    }
}
