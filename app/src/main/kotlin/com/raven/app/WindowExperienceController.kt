package com.raven.app

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.app.Activity
import android.os.Build
import android.view.View
import android.view.animation.PathInterpolator
import java.util.concurrent.atomic.AtomicBoolean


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
 * Pure Kotlin specification for Android 14+ predictive-back pop-exit transitions in `RavenNavHost`.
 */
data class PredictiveBackTransitionSpec(
    val usePredictiveScale: Boolean,
    val exitTargetScale: Float,
    val exitSlideDivisor: Int,
    val exitTargetAlpha: Float,
)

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
