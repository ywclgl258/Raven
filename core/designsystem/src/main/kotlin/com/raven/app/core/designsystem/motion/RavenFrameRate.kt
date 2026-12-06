package com.raven.app.core.designsystem.motion

import android.os.Build
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.preferredFrameRate
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import kotlinx.coroutines.delay
import kotlin.math.floor

/*
 * 高刷 / LTPO 帧率策略（与 app 模块 DisplayRefreshRateController 配合）：
 *
 * - 交互与转场动效（图标形变、导航转场、自动滚动）在运行期间投票 FrameRateCategory.High，
 *   让 Android 15+ 自适应刷新率（ARR）面板在动效期间升到峰值刷新率。
 * - Compose 图层只在属性或内容变化时投票，静止画面不会持续拉高刷新率。
 * - 常驻装饰动效（呼吸点、Bloub 待机、骨架屏流光）不需要 120Hz，按约 60fps 推进，
 *   静止页面的 GPU/CPU 负载减半，LTPO 面板可以降频。
 */

/** Ambient (decorative, non-interactive) loops advance at roughly this rate on high-refresh panels. */
const val RAVEN_AMBIENT_TARGET_FPS: Int = 60

/** Tiny ambient accents (a few dp) where 30fps is visually identical. */
const val RAVEN_AMBIENT_MICRO_TARGET_FPS: Int = 30

/** Window that keeps the High frame-rate vote alive after a navigation/content transition starts. */
const val RAVEN_MOTION_BOOST_WINDOW_MS: Long = 520L

/** Long linear progress bars (e.g. hero auto-advance) redraw in at most this many discrete steps. */
const val RAVEN_STEPPED_PROGRESS_STEPS: Int = 180

private const val MIN_STEPPED_PROGRESS_INTERVAL_MS: Long = 16L

/**
 * Votes [FrameRateCategory.High] for this subtree while [active] is true (Android 15+ only).
 *
 * The vote is carried by a graphics layer and is only cast on frames where that layer actually
 * changes, so leaving it on for content that is idle costs nothing. Set [withLayer] to `false` when
 * the caller already places its own `graphicsLayer` directly after this modifier.
 * No-op below API 35: older panels are pinned by the window display-mode preference instead.
 */
fun Modifier.ravenMotionFrameRate(active: Boolean, withLayer: Boolean = true): Modifier =
    ravenMotionFrameRate(active = active, withLayer = withLayer, sdkInt = Build.VERSION.SDK_INT)

internal fun Modifier.ravenMotionFrameRate(active: Boolean, withLayer: Boolean, sdkInt: Int): Modifier {
    if (!supportsFrameRateVoting(sdkInt)) return this
    val vote = if (active) Modifier.preferredFrameRate(FrameRateCategory.High) else Modifier
    return if (withLayer) this.then(vote).graphicsLayer() else this.then(vote)
}

internal fun supportsFrameRateVoting(sdkInt: Int): Boolean = sdkInt >= Build.VERSION_CODES.VANILLA_ICE_CREAM

/**
 * Returns `true` for [durationMillis] after [trigger] changes (and once on first composition), for
 * transitions that may start without a touch boost: system back via 3-button navigation, keyboard,
 * deep links or programmatic navigation. Always `false` below API 35 or with reduced motion.
 */
@Composable
fun rememberRavenMotionBoost(
    trigger: Any?,
    durationMillis: Long = RAVEN_MOTION_BOOST_WINDOW_MS,
): Boolean {
    if (!supportsFrameRateVoting(Build.VERSION.SDK_INT)) return false
    val motionReduced = LocalMotionReduced.current
    var active by remember { mutableStateOf(false) }
    LaunchedEffect(trigger, motionReduced, durationMillis) {
        if (motionReduced || durationMillis <= 0L) {
            active = false
            return@LaunchedEffect
        }
        active = true
        try {
            delay(durationMillis)
        } finally {
            active = false
        }
    }
    return active
}

/**
 * Frame divider for ambient loops: keeps vsync pacing (no timer jitter) but only emits every
 * `floor(targetInterval / vsyncInterval)` frames. 120Hz -> every 2nd frame (60fps), 144Hz -> 72fps,
 * 90Hz and 60Hz -> every frame. Skipped intervals accumulate, so motion speed is unchanged.
 */
internal class AmbientFrameGate(targetFps: Int) {
    private val targetFrameNanos: Double = 1_000_000_000.0 / targetFps.coerceIn(1, 240)
    private var smoothedFrameNanos = 0.0
    private var framesSinceEmit = 0
    private var pendingNanos = 0L

    /** Feeds one vsync interval. Returns the accumulated nanos to advance by, or `0` to skip drawing. */
    fun onFrame(frameIntervalNanos: Long): Long {
        if (frameIntervalNanos <= 0L) return 0L
        val interval = frameIntervalNanos.coerceAtMost(MAX_FRAME_INTERVAL_NANOS)
        smoothedFrameNanos = if (smoothedFrameNanos == 0.0) {
            interval.toDouble()
        } else {
            smoothedFrameNanos + (interval - smoothedFrameNanos) * SMOOTHING
        }
        val divisor = floor(targetFrameNanos / smoothedFrameNanos + DIVISOR_TOLERANCE)
            .toInt()
            .coerceIn(1, MAX_DIVISOR)
        pendingNanos += interval
        framesSinceEmit += 1
        if (framesSinceEmit < divisor) return 0L
        framesSinceEmit = 0
        val emitted = pendingNanos
        pendingNanos = 0L
        return emitted
    }

    private companion object {
        /** Matches the previous per-frame clamp so a stalled frame never jumps an animation. */
        const val MAX_FRAME_INTERVAL_NANOS = 50_000_000L
        const val SMOOTHING = 0.2
        const val DIVISOR_TOLERANCE = 0.05
        const val MAX_DIVISOR = 4
    }
}

/**
 * Infinite vsync-paced loop for decorative motion, honoring `InfiniteAnimationPolicy` like
 * `rememberInfiniteTransition`. [onAdvance] receives elapsed seconds since its previous call and is
 * invoked only on emitted frames; write snapshot state there and read it in draw scope.
 */
internal suspend fun runAmbientFrameLoop(
    targetFps: Int = RAVEN_AMBIENT_TARGET_FPS,
    onAdvance: (elapsedSeconds: Float) -> Unit,
): Nothing {
    val gate = AmbientFrameGate(targetFps)
    var lastNanos = 0L
    while (true) {
        withInfiniteAnimationFrameNanos { now ->
            if (lastNanos != 0L) {
                val emitted = gate.onFrame(now - lastNanos)
                if (emitted > 0L) onAdvance(emitted / 1_000_000_000f)
            }
            lastNanos = now
        }
    }
}

/**
 * Bounded variant of [runAmbientFrameLoop]: runs for [durationSeconds] of frame time and reports the
 * total elapsed seconds (ending exactly at [durationSeconds]). Use with `delay` between bursts so an
 * intermittent effect (e.g. a text sweep every few seconds) requests no frames while resting.
 */
internal suspend fun runAmbientFrameLoopFor(
    durationSeconds: Float,
    targetFps: Int = RAVEN_AMBIENT_TARGET_FPS,
    onElapsed: (elapsedSeconds: Float) -> Unit,
) {
    if (!durationSeconds.isFinite() || durationSeconds <= 0f) {
        onElapsed(0f)
        return
    }
    val gate = AmbientFrameGate(targetFps)
    var lastNanos = 0L
    var elapsed = 0f
    onElapsed(0f)
    while (elapsed < durationSeconds) {
        withInfiniteAnimationFrameNanos { now ->
            if (lastNanos != 0L) {
                val emitted = gate.onFrame(now - lastNanos)
                if (emitted > 0L) {
                    elapsed = (elapsed + emitted / 1_000_000_000f).coerceAtMost(durationSeconds)
                    onElapsed(elapsed)
                }
            }
            lastNanos = now
        }
    }
}

/**
 * Seconds of ambient time for decorative effects (stardust, breathing glow, text shimmer).
 *
 * Advances only while the host is at least STARTED, paced by [runAmbientFrameLoop]; stays at
 * [staticTime] under reduced motion or when [enabled] is false. Read the value in draw scope only.
 */
@Composable
fun rememberRavenAmbientTime(
    enabled: Boolean = true,
    targetFps: Int = RAVEN_AMBIENT_TARGET_FPS,
    staticTime: Float = 0f,
): State<Float> {
    val motionReduced = LocalMotionReduced.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val time = remember { mutableFloatStateOf(staticTime) }
    LaunchedEffect(enabled, motionReduced, targetFps, lifecycleOwner) {
        if (!enabled || motionReduced) {
            time.floatValue = staticTime
            return@LaunchedEffect
        }
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            runAmbientFrameLoop(targetFps) { dt -> time.floatValue += dt }
        }
    }
    return time
}

/** Ping-pong phase in `0..1` equivalent to `infiniteRepeatable(tween(half), RepeatMode.Reverse)`. */
internal fun ambientPingPong(
    elapsedSeconds: Float,
    halfPeriodSeconds: Float,
    easing: (Float) -> Float,
): Float {
    if (!elapsedSeconds.isFinite() || !halfPeriodSeconds.isFinite() || halfPeriodSeconds <= 0f) return 0f
    val cycle = (elapsedSeconds % (halfPeriodSeconds * 2f) + halfPeriodSeconds * 2f) % (halfPeriodSeconds * 2f)
    val t = cycle / halfPeriodSeconds
    val fraction = if (t <= 1f) t else 2f - t
    return easing(fraction.coerceIn(0f, 1f)).coerceIn(0f, 1f)
}

/** Discrete progress after [stepIndex] of [steps] steps. */
internal fun steppedProgress(stepIndex: Int, steps: Int): Float {
    if (steps <= 0) return 1f
    return (stepIndex.toFloat() / steps).coerceIn(0f, 1f)
}

/**
 * Drives a long linear progress (seconds) in [steps] discrete updates using timers instead of
 * vsync callbacks. A 6s bar that is ~80px wide moves < 1px per 120Hz frame; requesting every frame
 * would keep LTPO panels from ever idling down on the page that shows it.
 */
internal suspend fun runSteppedProgress(
    totalMillis: Long,
    steps: Int = RAVEN_STEPPED_PROGRESS_STEPS,
    onProgress: (Float) -> Unit,
) {
    if (totalMillis <= 0L || steps <= 0) {
        onProgress(1f)
        return
    }
    val stepMillis = (totalMillis / steps).coerceAtLeast(MIN_STEPPED_PROGRESS_INTERVAL_MS)
    val effectiveSteps = (totalMillis / stepMillis).toInt().coerceAtLeast(1)
    onProgress(0f)
    for (step in 1..effectiveSteps) {
        delay(stepMillis)
        onProgress(steppedProgress(step, effectiveSteps))
    }
}
