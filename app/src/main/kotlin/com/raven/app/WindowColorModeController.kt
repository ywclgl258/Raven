package com.raven.app

import android.app.Activity
import android.content.pm.ActivityInfo
import android.os.Build
import android.view.Display
import androidx.annotation.RequiresApi

/**
 * Window purpose used to decide between standard Display P3 wide-color rendering and
 * on-demand HDR video presentation.
 */
enum class WindowColorRole {
    STANDARD_UI,
    VIDEO_PLAYER,
}

/**
 * Pure Kotlin window color-mode decision mapped to [ActivityInfo] `COLOR_MODE_*` constants on API 26+.
 */
enum class WindowColorModeDecision(val activityInfoMode: Int) {
    DEFAULT(0),
    WIDE_COLOR_GAMUT(1),
    HDR(2),
}

/**
 * Pure Kotlin snapshot of display wide-gamut and HDR capabilities for JVM unit testing.
 */
data class DisplayColorCapabilities(
    val isWideColorGamut: Boolean,
    val isHdr: Boolean,
    val supportedHdrTypesCount: Int,
    val hdrSdrRatio: Float = Float.NaN,
)

/**
 * Pure Kotlin policy inputs for [WindowColorModeController.resolveColorMode].
 */
data class WindowColorPolicyInput(
    val sdkInt: Int,
    val role: WindowColorRole,
    val capabilities: DisplayColorCapabilities,
    val isVideoPlaying: Boolean = false,
    val isInPipMode: Boolean = false,
    val isPrivacyLocked: Boolean = false,
    val safeCoverMode: Boolean = false,
)

/**
 * Wide-color (Display P3) and on-demand HDR window color-mode coordinator.
 *
 * - Never touches `Window.colorMode` below API 26 (`O`).
 * - Enables `COLOR_MODE_WIDE_COLOR_GAMUT` on verified wide-gamut displays (`display.isWideColorGamut`
 *   and `configuration.isScreenWideColorGamut`) to avoid oversaturation on sRGB-only panels.
 * - Enables `COLOR_MODE_HDR` only on the video player window when actively playing in the foreground
 *   (never while locked, in PiP, or in safe-cover mode) and when the display reports real HDR headroom.
 */
object WindowColorModeController {

    internal const val MIN_EFFECTIVE_HDR_SDR_RATIO: Float = 1.05f

    fun resolveColorMode(input: WindowColorPolicyInput): WindowColorModeDecision {
        if (input.sdkInt < Build.VERSION_CODES.O) {
            return WindowColorModeDecision.DEFAULT
        }
        val canUseHdr = input.role == WindowColorRole.VIDEO_PLAYER &&
            input.isVideoPlaying &&
            !input.isInPipMode &&
            !input.isPrivacyLocked &&
            !input.safeCoverMode &&
            hasEffectiveHdrHeadroom(input.capabilities)
        if (canUseHdr) {
            return WindowColorModeDecision.HDR
        }
        if (input.capabilities.isWideColorGamut) {
            return WindowColorModeDecision.WIDE_COLOR_GAMUT
        }
        return WindowColorModeDecision.DEFAULT
    }

    internal fun hasEffectiveHdrHeadroom(capabilities: DisplayColorCapabilities): Boolean {
        if (!capabilities.isHdr || capabilities.supportedHdrTypesCount <= 0) return false
        val ratio = capabilities.hdrSdrRatio
        return !ratio.isFinite() || ratio >= MIN_EFFECTIVE_HDR_SDR_RATIO
    }

    fun applyWindowColorMode(
        activity: Activity,
        role: WindowColorRole,
        isVideoPlaying: Boolean = false,
        isInPipMode: Boolean = false,
        isPrivacyLocked: Boolean = false,
        safeCoverMode: Boolean = false,
    ): WindowColorModeDecision {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return WindowColorModeDecision.DEFAULT
        }
        val window = activity.window ?: return WindowColorModeDecision.DEFAULT
        val capabilities = readDisplayCapabilities(activity)
        val decision = resolveColorMode(
            WindowColorPolicyInput(
                sdkInt = Build.VERSION.SDK_INT,
                role = role,
                capabilities = capabilities,
                isVideoPlaying = isVideoPlaying,
                isInPipMode = isInPipMode,
                isPrivacyLocked = isPrivacyLocked,
                safeCoverMode = safeCoverMode,
            ),
        )
        val platformMode = when (decision) {
            WindowColorModeDecision.DEFAULT -> ActivityInfo.COLOR_MODE_DEFAULT
            WindowColorModeDecision.WIDE_COLOR_GAMUT -> ActivityInfo.COLOR_MODE_WIDE_COLOR_GAMUT
            WindowColorModeDecision.HDR -> ActivityInfo.COLOR_MODE_HDR
        }
        runCatching {
            if (window.colorMode != platformMode) {
                window.colorMode = platformMode
            }
        }
        return decision
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun readDisplayCapabilities(activity: Activity): DisplayColorCapabilities {
        val display = resolveDisplay(activity)
            ?: return DisplayColorCapabilities(
                isWideColorGamut = false,
                isHdr = false,
                supportedHdrTypesCount = 0,
            )
        val configWideGamut = runCatching {
            activity.resources.configuration.isScreenWideColorGamut
        }.getOrDefault(false)
        val displayWideGamut = runCatching { display.isWideColorGamut }.getOrDefault(false)
        val displayHdr = runCatching { display.isHdr }.getOrDefault(false)
        val hdrTypesCount = readSupportedHdrTypesCount(display)
        val hdrSdrRatio = readHdrSdrRatio(display)
        return DisplayColorCapabilities(
            isWideColorGamut = configWideGamut && displayWideGamut,
            isHdr = displayHdr,
            supportedHdrTypesCount = hdrTypesCount,
            hdrSdrRatio = hdrSdrRatio,
        )
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun readSupportedHdrTypesCount(display: Display): Int = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val modeTypes = display.mode?.supportedHdrTypes?.size ?: 0
            if (modeTypes > 0) return@runCatching modeTypes
        }
        @Suppress("DEPRECATION")
        display.hdrCapabilities?.supportedHdrTypes?.size ?: 0
    }.getOrDefault(0)

    @RequiresApi(Build.VERSION_CODES.O)
    private fun readHdrSdrRatio(display: Display): Float {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return Float.NaN
        return runCatching {
            if (display.isHdrSdrRatioAvailable) display.hdrSdrRatio else Float.NaN
        }.getOrDefault(Float.NaN)
    }

    private fun resolveDisplay(activity: Activity): Display? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            activity.display
        } else {
            @Suppress("DEPRECATION")
            activity.windowManager?.defaultDisplay
        }
}
