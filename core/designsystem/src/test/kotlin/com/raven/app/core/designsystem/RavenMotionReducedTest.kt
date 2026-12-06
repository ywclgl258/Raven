package com.raven.app.core.designsystem

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.ui.geometry.Size
import com.raven.app.core.designsystem.component.RavenAmbientGlowRenderMode
import com.raven.app.core.designsystem.component.RavenAmbientIntensity
import com.raven.app.core.designsystem.component.resolveAmbientGlowRenderMode
import com.raven.app.core.designsystem.theme.RavenColors
import com.raven.app.core.designsystem.theme.RavenHeroPageTransform
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.ambientHeroGlowBrush
import com.raven.app.core.designsystem.theme.ambientHeroGlowCenterXFraction
import com.raven.app.core.designsystem.theme.isAnySystemAnimationScaleDisabled
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RavenMotionReducedTest {

    @Test
    fun `system animation scale helper detects when any of the three global scales is disabled`() {
        assertFalse(isAnySystemAnimationScaleDisabled(1f, 1f, 1f))
        assertFalse(isAnySystemAnimationScaleDisabled(0.5f, 0.5f, 0.5f))

        assertTrue(isAnySystemAnimationScaleDisabled(0f, 1f, 1f))
        assertTrue(isAnySystemAnimationScaleDisabled(1f, 0f, 1f))
        assertTrue(isAnySystemAnimationScaleDisabled(1f, 1f, 0f))
        assertTrue(isAnySystemAnimationScaleDisabled(-0.5f, 1f, 1f))
        assertTrue(isAnySystemAnimationScaleDisabled(0f, 0f, 0f))
    }

    @Test
    fun `navigation push pop and hero parallax all collapse to zero under reduced motion`() {
        assertEquals(-180, RavenMotion.computeNavPushParentExitOffset(1000, motionReduced = false))
        assertEquals(0, RavenMotion.computeNavPushParentExitOffset(1000, motionReduced = true))

        assertEquals(-200, RavenMotion.computeNavPopParentEnterOffset(1000, motionReduced = false))
        assertEquals(0, RavenMotion.computeNavPopParentEnterOffset(1000, motionReduced = true))

        val normalHero = RavenMotion.computeHeroPageTransform(pageOffset = 0.5f, motionReduced = false)
        assertNotEquals(0f, normalHero.parallaxFraction)
        assertTrue(normalHero.artworkScale > 1f)
        assertTrue(normalHero.contentAlpha < 1f)

        val identity = RavenHeroPageTransform(parallaxFraction = 0f, artworkScale = 1f, contentAlpha = 1f)
        assertEquals(identity, RavenMotion.computeHeroPageTransform(pageOffset = 0.5f, motionReduced = true))
        assertEquals(identity, RavenMotion.computeHeroPageTransform(pageOffset = -0.75f, motionReduced = true))
        assertEquals(identity, RavenMotion.computeHeroPageTransform(pageOffset = 1f, motionReduced = true))
    }

    @Test
    fun `ambient hero glow disables under reduced motion and shifts center X by pageIndex`() {
        val size = Size(width = 1080f, height = 640f)
        val tint = RavenColors.Crimson

        assertNull(
            ambientHeroGlowBrush(
                size = size,
                tint = tint,
                alpha = 0.14f,
                reduceTransparency = false,
                motionReduced = true,
                pageIndex = 0,
            ),
        )
        assertNotNull(
            ambientHeroGlowBrush(
                size = size,
                tint = tint,
                alpha = 0.14f,
                reduceTransparency = false,
                motionReduced = false,
                pageIndex = 0,
            ),
        )

        assertEquals(0.60f, ambientHeroGlowCenterXFraction(0), 1e-5f)
        assertEquals(0.68f, ambientHeroGlowCenterXFraction(1), 1e-5f)
        assertEquals(0.76f, ambientHeroGlowCenterXFraction(2), 1e-5f)
        assertEquals(0.60f, ambientHeroGlowCenterXFraction(3), 1e-5f)
        assertEquals(0.76f, ambientHeroGlowCenterXFraction(-1), 1e-5f)

        val brushPage0 = ambientHeroGlowBrush(size, tint, 0.14f, reduceTransparency = false, pageIndex = 0)
        val brushPage1 = ambientHeroGlowBrush(size, tint, 0.14f, reduceTransparency = false, pageIndex = 1)
        val brushPage2 = ambientHeroGlowBrush(size, tint, 0.14f, reduceTransparency = false, pageIndex = 2)
        assertNotEquals(brushPage0, brushPage1)
        assertNotEquals(brushPage1, brushPage2)
    }

    @Test
    fun `ambient backdrop render mode returns NONE under reduced motion and intensity tiers match spec`() {
        assertEquals(
            RavenAmbientGlowRenderMode.NONE,
            resolveAmbientGlowRenderMode(
                breathingGlow = true,
                glowAlpha = 0.14f,
                sdkInt = 36,
                reduceTransparency = false,
                motionReduced = true,
            ),
        )
        assertEquals(
            RavenAmbientGlowRenderMode.NONE,
            resolveAmbientGlowRenderMode(
                breathingGlow = true,
                glowAlpha = 0.14f,
                sdkInt = 31,
                reduceTransparency = false,
                motionReduced = true,
            ),
        )

        assertEquals(0f, RavenAmbientIntensity.Off.glowAlpha, 0f)
        assertEquals(0, RavenAmbientIntensity.Off.stardustCount)
        assertEquals(0f, RavenAmbientIntensity.Off.grainAlpha, 0f)
        assertFalse(RavenAmbientIntensity.Off.shaderEnabled)

        assertEquals(0.14f, RavenAmbientIntensity.Cinema.glowAlpha, 1e-6f)
        assertEquals(24, RavenAmbientIntensity.Cinema.stardustCount)
        assertEquals(0.035f, RavenAmbientIntensity.Cinema.grainAlpha, 1e-6f)
        assertTrue(RavenAmbientIntensity.Cinema.shaderEnabled)

        assertEquals(0.18f, RavenAmbientIntensity.Showcase.glowAlpha, 1e-6f)
        assertEquals(48, RavenAmbientIntensity.Showcase.stardustCount)
        assertEquals(0.05f, RavenAmbientIntensity.Showcase.grainAlpha, 1e-6f)
        assertTrue(RavenAmbientIntensity.Showcase.shaderEnabled)
    }

    @Test
    fun `all RavenMotion transitions and color tweens snap immediately when motionReduced is true`() {
        assertEquals(EnterTransition.None, RavenMotion.mediaChromeEnter(motionReduced = true))
        assertEquals(ExitTransition.None, RavenMotion.mediaChromeExit(motionReduced = true))
        assertEquals(EnterTransition.None, RavenMotion.overlayFadeEnter(motionReduced = true))
        assertEquals(ExitTransition.None, RavenMotion.overlayFadeExit(motionReduced = true))
        assertEquals(EnterTransition.None, RavenMotion.sectionExpandEnter(motionReduced = true))
        assertEquals(ExitTransition.None, RavenMotion.sectionExpandExit(motionReduced = true))
        assertEquals(EnterTransition.None, RavenMotion.routeFadeEnter(motionReduced = true))
        assertEquals(ExitTransition.None, RavenMotion.routeFadeExit(motionReduced = true))

        assertTrue(RavenMotion.chipColorTween(motionReduced = true) is SnapSpec)
        assertTrue(RavenMotion.chipColorTween(motionReduced = false) is TweenSpec)

        assertNotEquals(EnterTransition.None, RavenMotion.mediaChromeEnter(motionReduced = false))
        assertNotEquals(ExitTransition.None, RavenMotion.mediaChromeExit(motionReduced = false))
        assertNotEquals(EnterTransition.None, RavenMotion.overlayFadeEnter(motionReduced = false))
        assertNotEquals(ExitTransition.None, RavenMotion.overlayFadeExit(motionReduced = false))
        assertNotEquals(EnterTransition.None, RavenMotion.sectionExpandEnter(motionReduced = false))
        assertNotEquals(ExitTransition.None, RavenMotion.sectionExpandExit(motionReduced = false))
        assertNotEquals(EnterTransition.None, RavenMotion.routeFadeEnter(motionReduced = false))
        assertNotEquals(ExitTransition.None, RavenMotion.routeFadeExit(motionReduced = false))
    }
}
