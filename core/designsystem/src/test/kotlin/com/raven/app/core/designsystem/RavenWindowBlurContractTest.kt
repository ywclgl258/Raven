package com.raven.app.core.designsystem

import com.raven.app.core.designsystem.component.RAVEN_SHEET_SCRIM_ALPHA_BLURRED
import com.raven.app.core.designsystem.component.RAVEN_SHEET_SCRIM_ALPHA_FALLBACK
import com.raven.app.core.designsystem.component.RAVEN_WINDOW_BLUR_MAX_RADIUS_PX
import com.raven.app.core.designsystem.component.RAVEN_WINDOW_BLUR_MIN_SDK
import com.raven.app.core.designsystem.component.RavenWindowBlurConfig
import com.raven.app.core.designsystem.component.clampWindowBlurRadiusPx
import com.raven.app.core.designsystem.component.resolveSheetScrimAlpha
import com.raven.app.core.designsystem.component.resolveWindowBlur
import com.raven.app.core.designsystem.component.supportsCrossWindowBlur
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RavenWindowBlurContractTest {
    @Test
    fun `cross-window blur gating, radius clamping, and degradation follow Android 12+ policy`() {
        assertEquals(31, RAVEN_WINDOW_BLUR_MIN_SDK)

        // Platform SDK gating
        assertFalse(
            supportsCrossWindowBlur(sdkInt = 24, reduceTransparency = false, systemCrossWindowBlurEnabled = true),
        )
        assertFalse(
            supportsCrossWindowBlur(sdkInt = 30, reduceTransparency = false, systemCrossWindowBlurEnabled = true),
        )
        assertTrue(
            supportsCrossWindowBlur(sdkInt = 31, reduceTransparency = false, systemCrossWindowBlurEnabled = true),
        )
        assertTrue(
            supportsCrossWindowBlur(sdkInt = 36, reduceTransparency = false, systemCrossWindowBlurEnabled = true),
        )

        // User & system policy overrides
        assertFalse(
            supportsCrossWindowBlur(sdkInt = 36, reduceTransparency = true, systemCrossWindowBlurEnabled = true),
        )
        assertFalse(
            supportsCrossWindowBlur(sdkInt = 36, reduceTransparency = false, systemCrossWindowBlurEnabled = false),
        )

        // Pixel radius clamping
        assertEquals(0, clampWindowBlurRadiusPx(-16))
        assertEquals(0, clampWindowBlurRadiusPx(0))
        assertEquals(48, clampWindowBlurRadiusPx(48))
        assertEquals(RAVEN_WINDOW_BLUR_MAX_RADIUS_PX, clampWindowBlurRadiusPx(999))

        // Full degradation below API 31
        val legacy = resolveWindowBlur(
            blurBehindRadiusPx = 40,
            backgroundBlurRadiusPx = 50,
            dimAmountWhenBlurred = 0.50f,
            sdkInt = 30,
            reduceTransparency = false,
            systemCrossWindowBlurEnabled = true,
        )
        assertFalse(legacy.enabled)
        assertEquals(0, legacy.blurBehindRadiusPx)
        assertEquals(0, legacy.backgroundBlurRadiusPx)
        assertNull(legacy.dimAmount)

        // Full degradation when reduceTransparency is true or system disables blur
        val reduced = resolveWindowBlur(
            blurBehindRadiusPx = 40,
            backgroundBlurRadiusPx = 50,
            dimAmountWhenBlurred = 0.50f,
            sdkInt = 35,
            reduceTransparency = true,
            systemCrossWindowBlurEnabled = true,
        )
        assertFalse(reduced.enabled)
        assertEquals(0, reduced.blurBehindRadiusPx)
        assertEquals(0, reduced.backgroundBlurRadiusPx)
        assertNull(reduced.dimAmount)

        val systemOff = resolveWindowBlur(
            blurBehindRadiusPx = 40,
            backgroundBlurRadiusPx = 50,
            dimAmountWhenBlurred = 0.50f,
            sdkInt = 35,
            reduceTransparency = false,
            systemCrossWindowBlurEnabled = false,
        )
        assertFalse(systemOff.enabled)
        assertEquals(0, systemOff.blurBehindRadiusPx)
        assertEquals(0, systemOff.backgroundBlurRadiusPx)
        assertNull(systemOff.dimAmount)

        // Zero radii produce disabled result even on API 35
        val none = resolveWindowBlur(
            blurBehindRadiusPx = 0,
            backgroundBlurRadiusPx = -5,
            dimAmountWhenBlurred = 0.50f,
            sdkInt = 35,
            reduceTransparency = false,
            systemCrossWindowBlurEnabled = true,
        )
        assertFalse(none.enabled)
        assertNull(none.dimAmount)

        // Active API 31+ resolution clamps oversized radii and dimAmount
        val active = resolveWindowBlur(
            blurBehindRadiusPx = 240,
            backgroundBlurRadiusPx = 64,
            dimAmountWhenBlurred = 1.5f,
            sdkInt = 31,
            reduceTransparency = false,
            systemCrossWindowBlurEnabled = true,
        )
        assertTrue(active.enabled)
        assertEquals(RAVEN_WINDOW_BLUR_MAX_RADIUS_PX, active.blurBehindRadiusPx)
        assertEquals(64, active.backgroundBlurRadiusPx)
        assertEquals(1f, active.dimAmount ?: -1f, 1e-6f)

        // Non-finite dimAmount is ignored safely
        val nanDim = resolveWindowBlur(
            blurBehindRadiusPx = 32,
            backgroundBlurRadiusPx = 32,
            dimAmountWhenBlurred = Float.NaN,
            sdkInt = 34,
            reduceTransparency = false,
            systemCrossWindowBlurEnabled = true,
        )
        assertTrue(nanDim.enabled)
        assertNull(nanDim.dimAmount)

        // Presets and bottom-sheet scrim alpha contrast
        assertTrue(RavenWindowBlurConfig.Dialog.blurBehindRadius.value > 0f)
        assertTrue(RavenWindowBlurConfig.BottomSheet.blurBehindRadius.value > 0f)
        assertEquals(0f, RavenWindowBlurConfig.None.blurBehindRadius.value, 0f)
        assertEquals(RAVEN_SHEET_SCRIM_ALPHA_BLURRED, resolveSheetScrimAlpha(blurActive = true), 1e-6f)
        assertEquals(RAVEN_SHEET_SCRIM_ALPHA_FALLBACK, resolveSheetScrimAlpha(blurActive = false), 1e-6f)
        assertTrue(RAVEN_SHEET_SCRIM_ALPHA_BLURRED < RAVEN_SHEET_SCRIM_ALPHA_FALLBACK)
    }
}
