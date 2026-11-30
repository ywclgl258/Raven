package com.raven.app

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.app.Activity
import android.content.pm.ActivityInfo
import android.graphics.Rect
import android.os.Build
import android.view.Display
import android.view.View
import android.view.animation.PathInterpolator
import androidx.annotation.RequiresApi
import java.util.concurrent.atomic.AtomicBoolean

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
 * Pure Kotlin specification for Android 12+ native SplashScreen exit animation.
 */
data class SplashExitMotionSpec(
    val supported: Boolean,
    val animate: Boolean,
    val durationMs: Long,
    val iconEndScale: Float,
    val rootEndScale: Float,
)

/**
 * Pure Kotlin rectangle representation for PiP `sourceRectHint` normalization.
 */
data class PipRectBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val isValid: Boolean
        get() = right > left && bottom > top
}

/**
 * Pure Kotlin inputs for resolving API 26+ / API 31+ seamless Picture-in-Picture parameters.
 */
data class PipPolicyInput(
    val sdkInt: Int,
    val isPlaying: Boolean,
    val isLocked: Boolean,
    val canExposePlayback: Boolean,
    val documentPickerOpen: Boolean,
    val suppressAutoPipOnce: Boolean,
    val backgroundAudioPlayback: Boolean,
    val isInPipMode: Boolean,
    val rawSourceRect: PipRectBounds?,
    val viewportWidth: Int,
    val viewportHeight: Int,
)

/**
 * Pure Kotlin output governing `PictureInPictureParams.Builder` configuration.
 */
data class PipParamsPolicy(
    val supported: Boolean,
    val autoEnterEnabled: Boolean,
    val seamlessResizeEnabled: Boolean,
    val sourceRectHint: PipRectBounds?,
)

/**
 * Pure Kotlin specification for Android 14+ predictive-back pop-exit transitions in `RavenNavHost`.
 */
data class PredictiveBackTransitionSpec(
    val usePredictiveScale: Boolean,
    val exitTargetScale: Float,
    val exitSlideDivisor: Int,
    val exitTargetAlpha: Float,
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

/**
 * System-level window experience utilities:
 * - Android 12+ native SplashScreen seamless icon-scale + fade exit transition (respecting reduced motion)
 * - API 26+ / 31+ seamless Picture-in-Picture policy and `sourceRectHint` clamping
 * - Android 14+ predictive-back pop-exit motion policy
 */
object WindowExperienceController {

    internal const val SPLASH_EXIT_DURATION_MS: Long = 260L
    internal const val SPLASH_ICON_END_SCALE: Float = 1.12f
    internal const val SPLASH_ROOT_END_SCALE: Float = 1.03f
    internal const val PREDICTIVE_BACK_EXIT_SCALE: Float = 0.92f
    internal const val PREDICTIVE_BACK_SLIDE_DIVISOR: Int = 3

    fun resolveSplashExitMotionSpec(
        sdkInt: Int,
        motionReduced: Boolean,
    ): SplashExitMotionSpec {
        if (sdkInt < Build.VERSION_CODES.S) {
            return SplashExitMotionSpec(
                supported = false,
                animate = false,
                durationMs = 0L,
                iconEndScale = 1f,
                rootEndScale = 1f,
            )
        }
        if (motionReduced) {
            return SplashExitMotionSpec(
                supported = true,
                animate = false,
                durationMs = 0L,
                iconEndScale = 1f,
                rootEndScale = 1f,
            )
        }
        return SplashExitMotionSpec(
            supported = true,
            animate = true,
            durationMs = SPLASH_EXIT_DURATION_MS,
            iconEndScale = SPLASH_ICON_END_SCALE,
            rootEndScale = SPLASH_ROOT_END_SCALE,
        )
    }

    /**
     * Installs an Android 12+ native SplashScreen exit transition without any third-party splash
     * dependency. Strictly honors [DisplayRefreshRateController.isSystemMotionReduced] and
     * guarantees idempotent `splashScreenView.remove()` on completion, cancel, or error.
     */
    fun installNativeSplashExitTransition(activity: Activity) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        runCatching {
            activity.splashScreen.setOnExitAnimationListener { splashScreenView ->
                val motionReduced = DisplayRefreshRateController.isSystemMotionReduced(activity)
                val spec = resolveSplashExitMotionSpec(
                    sdkInt = Build.VERSION.SDK_INT,
                    motionReduced = motionReduced,
                )
                val removed = AtomicBoolean(false)
                val removeOnce = {
                    if (removed.compareAndSet(false, true)) {
                        runCatching { splashScreenView.remove() }
                    }
                }
                if (!spec.animate || !splashScreenView.isAttachedToWindow) {
                    removeOnce()
                    return@setOnExitAnimationListener
                }
                runCatching {
                    val animators = buildList<Animator> {
                        add(ObjectAnimator.ofFloat(splashScreenView, View.ALPHA, 1f, 0f))
                        add(ObjectAnimator.ofFloat(splashScreenView, View.SCALE_X, 1f, spec.rootEndScale))
                        add(ObjectAnimator.ofFloat(splashScreenView, View.SCALE_Y, 1f, spec.rootEndScale))
                        splashScreenView.iconView?.let { icon ->
                            add(ObjectAnimator.ofFloat(icon, View.SCALE_X, 1f, spec.iconEndScale))
                            add(ObjectAnimator.ofFloat(icon, View.SCALE_Y, 1f, spec.iconEndScale))
                            add(ObjectAnimator.ofFloat(icon, View.ALPHA, 1f, 0f))
                        }
                    }
                    AnimatorSet().apply {
                        duration = spec.durationMs
                        interpolator = PathInterpolator(0.2f, 0f, 0.1f, 1f)
                        playTogether(animators)
                        addListener(
                            object : AnimatorListenerAdapter() {
                                override fun onAnimationEnd(animation: Animator) = removeOnce()
                                override fun onAnimationCancel(animation: Animator) = removeOnce()
                            },
                        )
                        start()
                    }
                }.onFailure {
                    removeOnce()
                }
            }
        }
    }

    /**
     * Configures API 34+ close transition for [PlayerActivity], honoring reduced motion.
     */
    fun installPlayerCloseTransition(activity: Activity) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        if (DisplayRefreshRateController.isSystemMotionReduced(activity)) {
            activity.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            activity.overrideActivityTransition(
                Activity.OVERRIDE_TRANSITION_CLOSE,
                R.anim.raven_host_resume,
                R.anim.raven_player_exit,
            )
        }
    }

    /**
     * Clamps a raw Compose window-coordinate video rect into the visible window viewport so PiP
     * fly-in transitions never anchor off-screen when the user zoomed or panned the surface.
     */
    fun normalizeSourceRectHint(
        raw: PipRectBounds?,
        viewportWidth: Int,
        viewportHeight: Int,
    ): PipRectBounds? {
        if (raw == null || !raw.isValid) return null
        if (viewportWidth <= 0 || viewportHeight <= 0) return raw
        val clamped = PipRectBounds(
            left = raw.left.coerceIn(0, viewportWidth),
            top = raw.top.coerceIn(0, viewportHeight),
            right = raw.right.coerceIn(0, viewportWidth),
            bottom = raw.bottom.coerceIn(0, viewportHeight),
        )
        return clamped.takeIf { it.isValid }
    }

    fun resolvePipParamsPolicy(input: PipPolicyInput): PipParamsPolicy {
        if (input.sdkInt < Build.VERSION_CODES.O) {
            return PipParamsPolicy(
                supported = false,
                autoEnterEnabled = false,
                seamlessResizeEnabled = false,
                sourceRectHint = null,
            )
        }
        val supportsSeamlessApi = input.sdkInt >= Build.VERSION_CODES.S
        val autoEnter = supportsSeamlessApi &&
            input.isPlaying &&
            !input.isLocked &&
            input.canExposePlayback &&
            !input.documentPickerOpen &&
            !input.suppressAutoPipOnce &&
            !input.backgroundAudioPlayback &&
            !input.isInPipMode
        val sourceRect = normalizeSourceRectHint(
            raw = input.rawSourceRect,
            viewportWidth = input.viewportWidth,
            viewportHeight = input.viewportHeight,
        )
        return PipParamsPolicy(
            supported = true,
            autoEnterEnabled = autoEnter,
            seamlessResizeEnabled = supportsSeamlessApi,
            sourceRectHint = sourceRect,
        )
    }

    fun resolvePredictiveBackTransitionSpec(
        sdkInt: Int,
        motionReduced: Boolean,
    ): PredictiveBackTransitionSpec {
        if (motionReduced) {
            return PredictiveBackTransitionSpec(
                usePredictiveScale = false,
                exitTargetScale = 1f,
                exitSlideDivisor = 1,
                exitTargetAlpha = 1f,
            )
        }
        if (sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return PredictiveBackTransitionSpec(
                usePredictiveScale = true,
                exitTargetScale = PREDICTIVE_BACK_EXIT_SCALE,
                exitSlideDivisor = PREDICTIVE_BACK_SLIDE_DIVISOR,
                exitTargetAlpha = 0f,
            )
        }
        return PredictiveBackTransitionSpec(
            usePredictiveScale = false,
            exitTargetScale = 1f,
            exitSlideDivisor = 1,
            exitTargetAlpha = 0.85f,
        )
    }
}

internal fun Rect.toPipRectBounds(): PipRectBounds =
    PipRectBounds(left = left, top = top, right = right, bottom = bottom)

internal fun PipRectBounds.toAndroidRect(): Rect =
    Rect(left, top, right, bottom)
