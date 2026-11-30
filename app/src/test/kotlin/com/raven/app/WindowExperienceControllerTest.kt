package com.raven.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowExperienceControllerTest {

    @Test
    fun `color mode stays default below API 26 even on wide gamut HDR panels`() {
        val hdrPanel = DisplayColorCapabilities(
            isWideColorGamut = true,
            isHdr = true,
            supportedHdrTypesCount = 3,
            hdrSdrRatio = 2.5f,
        )
        assertEquals(
            WindowColorModeDecision.DEFAULT,
            WindowColorModeController.resolveColorMode(
                WindowColorPolicyInput(
                    sdkInt = 25,
                    role = WindowColorRole.VIDEO_PLAYER,
                    capabilities = hdrPanel,
                    isVideoPlaying = true,
                ),
            ),
        )
    }

    @Test
    fun `standard UI window enables wide color gamut on P3 panels and never forces HDR`() {
        val hdrWidePanel = DisplayColorCapabilities(
            isWideColorGamut = true,
            isHdr = true,
            supportedHdrTypesCount = 2,
            hdrSdrRatio = 2.0f,
        )
        assertEquals(
            WindowColorModeDecision.WIDE_COLOR_GAMUT,
            WindowColorModeController.resolveColorMode(
                WindowColorPolicyInput(
                    sdkInt = 35,
                    role = WindowColorRole.STANDARD_UI,
                    capabilities = hdrWidePanel,
                    isVideoPlaying = true,
                ),
            ),
        )

        val srgbPanel = DisplayColorCapabilities(
            isWideColorGamut = false,
            isHdr = false,
            supportedHdrTypesCount = 0,
        )
        assertEquals(
            WindowColorModeDecision.DEFAULT,
            WindowColorModeController.resolveColorMode(
                WindowColorPolicyInput(
                    sdkInt = 35,
                    role = WindowColorRole.STANDARD_UI,
                    capabilities = srgbPanel,
                ),
            ),
        )
    }

    @Test
    fun `player window enables HDR only when playing in foreground on HDR-capable panel with headroom`() {
        val hdrPanel = DisplayColorCapabilities(
            isWideColorGamut = true,
            isHdr = true,
            supportedHdrTypesCount = 2,
            hdrSdrRatio = 1.8f,
        )
        assertEquals(
            WindowColorModeDecision.HDR,
            WindowColorModeController.resolveColorMode(
                WindowColorPolicyInput(
                    sdkInt = 34,
                    role = WindowColorRole.VIDEO_PLAYER,
                    capabilities = hdrPanel,
                    isVideoPlaying = true,
                ),
            ),
        )

        // Pre-API 34 displays do not report hdrSdrRatio (NaN) but still support HDR types.
        val legacyHdrPanel = DisplayColorCapabilities(
            isWideColorGamut = true,
            isHdr = true,
            supportedHdrTypesCount = 1,
            hdrSdrRatio = Float.NaN,
        )
        assertEquals(
            WindowColorModeDecision.HDR,
            WindowColorModeController.resolveColorMode(
                WindowColorPolicyInput(
                    sdkInt = 33,
                    role = WindowColorRole.VIDEO_PLAYER,
                    capabilities = legacyHdrPanel,
                    isVideoPlaying = true,
                ),
            ),
        )

        // Zero HDR headroom (hdrSdrRatio <= 1.0f) degrades safely to Display P3 wide gamut.
        val noHeadroomPanel = hdrPanel.copy(hdrSdrRatio = 1.0f)
        assertEquals(
            WindowColorModeDecision.WIDE_COLOR_GAMUT,
            WindowColorModeController.resolveColorMode(
                WindowColorPolicyInput(
                    sdkInt = 35,
                    role = WindowColorRole.VIDEO_PLAYER,
                    capabilities = noHeadroomPanel,
                    isVideoPlaying = true,
                ),
            ),
        )

        // Missing supported HDR types degrades to wide color gamut.
        val emptyHdrTypes = hdrPanel.copy(supportedHdrTypesCount = 0)
        assertEquals(
            WindowColorModeDecision.WIDE_COLOR_GAMUT,
            WindowColorModeController.resolveColorMode(
                WindowColorPolicyInput(
                    sdkInt = 35,
                    role = WindowColorRole.VIDEO_PLAYER,
                    capabilities = emptyHdrTypes,
                    isVideoPlaying = true,
                ),
            ),
        )
    }

    @Test
    fun `player window steps down from HDR when paused, in PiP, locked, or in safe-cover mode`() {
        val hdrPanel = DisplayColorCapabilities(
            isWideColorGamut = true,
            isHdr = true,
            supportedHdrTypesCount = 2,
            hdrSdrRatio = 2.2f,
        )
        val cases = listOf(
            WindowColorPolicyInput(35, WindowColorRole.VIDEO_PLAYER, hdrPanel, isVideoPlaying = false),
            WindowColorPolicyInput(35, WindowColorRole.VIDEO_PLAYER, hdrPanel, isVideoPlaying = true, isInPipMode = true),
            WindowColorPolicyInput(35, WindowColorRole.VIDEO_PLAYER, hdrPanel, isVideoPlaying = true, isPrivacyLocked = true),
            WindowColorPolicyInput(35, WindowColorRole.VIDEO_PLAYER, hdrPanel, isVideoPlaying = true, safeCoverMode = true),
        )
        for (input in cases) {
            assertEquals(
                WindowColorModeDecision.WIDE_COLOR_GAMUT,
                WindowColorModeController.resolveColorMode(input),
            )
        }
    }

    @Test
    fun `native splash exit animation is gated by API 31 and strictly honors reduced motion`() {
        val preApi31 = WindowExperienceController.resolveSplashExitMotionSpec(
            sdkInt = 30,
            motionReduced = false,
        )
        assertFalse(preApi31.supported)
        assertFalse(preApi31.animate)
        assertEquals(0L, preApi31.durationMs)

        val reduced = WindowExperienceController.resolveSplashExitMotionSpec(
            sdkInt = 35,
            motionReduced = true,
        )
        assertTrue(reduced.supported)
        assertFalse(reduced.animate)
        assertEquals(0L, reduced.durationMs)
        assertEquals(1f, reduced.iconEndScale, 0.0001f)
        assertEquals(1f, reduced.rootEndScale, 0.0001f)

        val animated = WindowExperienceController.resolveSplashExitMotionSpec(
            sdkInt = 31,
            motionReduced = false,
        )
        assertTrue(animated.supported)
        assertTrue(animated.animate)
        assertEquals(WindowExperienceController.SPLASH_EXIT_DURATION_MS, animated.durationMs)
        assertTrue(animated.iconEndScale > 1f)
        assertTrue(animated.rootEndScale > 1f)
    }

    @Test
    fun `PiP policy enables auto-enter and seamless resize on API 31+ only while playing and unlocked`() {
        val base = PipPolicyInput(
            sdkInt = 34,
            isPlaying = true,
            isLocked = false,
            canExposePlayback = true,
            documentPickerOpen = false,
            suppressAutoPipOnce = false,
            backgroundAudioPlayback = false,
            isInPipMode = false,
            rawSourceRect = PipRectBounds(left = 0, top = 120, right = 1080, bottom = 728),
            viewportWidth = 1080,
            viewportHeight = 2400,
        )
        val active = WindowExperienceController.resolvePipParamsPolicy(base)
        assertTrue(active.supported)
        assertTrue(active.autoEnterEnabled)
        assertTrue(active.seamlessResizeEnabled)
        assertEquals(PipRectBounds(0, 120, 1080, 728), active.sourceRectHint)

        val blockedCases = listOf(
            base.copy(isPlaying = false),
            base.copy(isLocked = true),
            base.copy(canExposePlayback = false),
            base.copy(documentPickerOpen = true),
            base.copy(suppressAutoPipOnce = true),
            base.copy(backgroundAudioPlayback = true),
            base.copy(isInPipMode = true),
        )
        for (blocked in blockedCases) {
            val policy = WindowExperienceController.resolvePipParamsPolicy(blocked)
            assertTrue(policy.supported)
            assertFalse(policy.autoEnterEnabled)
            assertTrue(policy.seamlessResizeEnabled)
        }

        val api29 = WindowExperienceController.resolvePipParamsPolicy(base.copy(sdkInt = 29))
        assertTrue(api29.supported)
        assertFalse(api29.autoEnterEnabled)
        assertFalse(api29.seamlessResizeEnabled)

        val api25 = WindowExperienceController.resolvePipParamsPolicy(base.copy(sdkInt = 25))
        assertFalse(api25.supported)
        assertFalse(api25.autoEnterEnabled)
        assertFalse(api25.seamlessResizeEnabled)
        assertNull(api25.sourceRectHint)
    }

    @Test
    fun `sourceRectHint clamping trims offscreen pan bounds and drops degenerate rectangles`() {
        val panned = WindowExperienceController.normalizeSourceRectHint(
            raw = PipRectBounds(left = -140, top = -40, right = 1200, bottom = 700),
            viewportWidth = 1080,
            viewportHeight = 2400,
        )
        assertEquals(PipRectBounds(0, 0, 1080, 700), panned)

        assertNull(
            WindowExperienceController.normalizeSourceRectHint(
                raw = PipRectBounds(left = -500, top = 0, right = -10, bottom = 300),
                viewportWidth = 1080,
                viewportHeight = 2400,
            ),
        )
        assertNull(
            WindowExperienceController.normalizeSourceRectHint(
                raw = PipRectBounds(left = 100, top = 100, right = 100, bottom = 400),
                viewportWidth = 1080,
                viewportHeight = 2400,
            ),
        )
        // Before first layout pass (viewport 0x0), preserve valid rect rather than dropping it.
        val unmeasured = WindowExperienceController.normalizeSourceRectHint(
            raw = PipRectBounds(left = 10, top = 20, right = 400, bottom = 240),
            viewportWidth = 0,
            viewportHeight = 0,
        )
        assertEquals(PipRectBounds(10, 20, 400, 240), unmeasured)
    }

    @Test
    fun `predictive back pop-exit spec activates on API 34+ only when motion is not reduced`() {
        val api34 = WindowExperienceController.resolvePredictiveBackTransitionSpec(
            sdkInt = 34,
            motionReduced = false,
        )
        assertTrue(api34.usePredictiveScale)
        assertTrue(api34.exitTargetScale in 0.85f..0.98f)
        assertTrue(api34.exitSlideDivisor >= 2)

        val api33 = WindowExperienceController.resolvePredictiveBackTransitionSpec(
            sdkInt = 33,
            motionReduced = false,
        )
        assertFalse(api33.usePredictiveScale)

        val reduced = WindowExperienceController.resolvePredictiveBackTransitionSpec(
            sdkInt = 36,
            motionReduced = true,
        )
        assertFalse(reduced.usePredictiveScale)
        assertEquals(1f, reduced.exitTargetScale, 0.0001f)
    }
}
