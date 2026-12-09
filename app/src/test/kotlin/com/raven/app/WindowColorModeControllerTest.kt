package com.raven.app

import android.app.Activity
import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Covers the wide-color/HDR decision matrix and the Activity-level window application path. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class WindowColorModeControllerTest {

    private fun capabilities(
        wideGamut: Boolean = false,
        hdr: Boolean = false,
        hdrTypes: Int = 0,
        ratio: Float = Float.NaN,
    ) = DisplayColorCapabilities(
        isWideColorGamut = wideGamut,
        isHdr = hdr,
        supportedHdrTypesCount = hdrTypes,
        hdrSdrRatio = ratio,
    )

    private fun input(
        sdkInt: Int = 34,
        role: WindowColorRole = WindowColorRole.STANDARD_UI,
        caps: DisplayColorCapabilities = capabilities(),
        playing: Boolean = false,
        pip: Boolean = false,
        locked: Boolean = false,
        safeCover: Boolean = false,
    ) = WindowColorPolicyInput(
        sdkInt = sdkInt,
        role = role,
        capabilities = caps,
        isVideoPlaying = playing,
        isInPipMode = pip,
        isPrivacyLocked = locked,
        safeCoverMode = safeCover,
    )

    @Test
    fun legacySdkNeverRequestsWideColorOrHdr() {
        assertEquals(
            WindowColorModeDecision.DEFAULT,
            WindowColorModeController.resolveColorMode(
                input(sdkInt = 25, caps = capabilities(wideGamut = true, hdr = true, hdrTypes = 2)),
            ),
        )
    }

    @Test
    fun wideGamutStandardUiUsesWideColorWithoutHdr() {
        assertEquals(
            WindowColorModeDecision.WIDE_COLOR_GAMUT,
            WindowColorModeController.resolveColorMode(input(caps = capabilities(wideGamut = true))),
        )
        assertEquals(
            WindowColorModeDecision.DEFAULT,
            WindowColorModeController.resolveColorMode(input()),
        )
    }

    @Test
    fun playingVideoPlayerWithHdrHeadroomUpgradesToHdr() {
        val hdr = capabilities(wideGamut = true, hdr = true, hdrTypes = 3)
        assertEquals(
            WindowColorModeDecision.HDR,
            WindowColorModeController.resolveColorMode(
                input(role = WindowColorRole.VIDEO_PLAYER, caps = hdr, playing = true),
            ),
        )
        assertEquals(
            WindowColorModeDecision.HDR,
            WindowColorModeController.resolveColorMode(
                input(role = WindowColorRole.VIDEO_PLAYER, caps = hdr.copy(hdrSdrRatio = 1.4f), playing = true),
            ),
        )
    }

    @Test
    fun hdrIsSuppressedWhilePausedInPipLockedOrSafeCover() {
        val hdr = capabilities(wideGamut = true, hdr = true, hdrTypes = 3)
        listOf(
            input(role = WindowColorRole.VIDEO_PLAYER, caps = hdr, playing = false),
            input(role = WindowColorRole.VIDEO_PLAYER, caps = hdr, playing = true, pip = true),
            input(role = WindowColorRole.VIDEO_PLAYER, caps = hdr, playing = true, locked = true),
            input(role = WindowColorRole.VIDEO_PLAYER, caps = hdr, playing = true, safeCover = true),
            input(role = WindowColorRole.STANDARD_UI, caps = hdr, playing = true),
        ).forEach { suppressed ->
            assertEquals(
                WindowColorModeDecision.WIDE_COLOR_GAMUT,
                WindowColorModeController.resolveColorMode(suppressed),
            )
        }
    }

    @Test
    fun weakHdrHeadroomAndMissingHdrTypesStayWideColor() {
        val lowRatio = capabilities(wideGamut = true, hdr = true, hdrTypes = 2, ratio = 1.0f)
        val noHdrTypes = capabilities(wideGamut = true, hdr = true, hdrTypes = 0)
        val notHdr = capabilities(wideGamut = true, hdr = false)
        assertFalse(WindowColorModeController.hasEffectiveHdrHeadroom(lowRatio))
        assertFalse(WindowColorModeController.hasEffectiveHdrHeadroom(noHdrTypes))
        assertFalse(WindowColorModeController.hasEffectiveHdrHeadroom(notHdr))
        assertTrue(WindowColorModeController.hasEffectiveHdrHeadroom(capabilities(hdr = true, hdrTypes = 1)))
        assertEquals(
            WindowColorModeDecision.WIDE_COLOR_GAMUT,
            WindowColorModeController.resolveColorMode(
                input(role = WindowColorRole.VIDEO_PLAYER, caps = lowRatio, playing = true),
            ),
        )
    }

    @Test
    @Config(sdk = [25], application = Application::class)
    fun applyingOnLegacySdkSkipsWindowMutationEntirely() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        assertEquals(
            WindowColorModeDecision.DEFAULT,
            WindowColorModeController.applyWindowColorMode(
                activity = activity,
                role = WindowColorRole.VIDEO_PLAYER,
                isVideoPlaying = true,
            ),
        )
    }
}
