package com.raven.app.feature.player

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.RavenVelocityTracker
import com.raven.app.core.designsystem.motion.applyRavenRubberBandRange
import com.raven.app.core.designsystem.motion.projectRavenReleaseValue
import com.raven.app.core.designsystem.motion.resolveRavenGrabOffsetPx
import com.raven.app.core.designsystem.state.RAVEN_SCRUBBER_HORIZONTAL_THRESHOLD_DP
import com.raven.app.core.designsystem.state.shouldTreatScrubberGestureAsSeek
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackController
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.model.TimeBookmark
import kotlin.math.abs

internal fun resolveFineScrubMultiplier(liftDp: Float): Float = when {
    liftDp >= 96f -> 0.25f
    liftDp >= 48f -> 0.5f
    else -> 1f
}

private const val SCRUBBER_THUMB_GRAB_RADIUS_DP: Float = 24f

/** State accessors shared by the scrubber gesture loop. */
private class ScrubberSeekSession(
    val durationProvider: () -> Long,
    val trackWidthProvider: () -> Float,
    val fractionProvider: () -> Float,
    val onFractionUpdate: (Float) -> Unit,
    val resolveTargetAndSnap: (Float, Long) -> Pair<Long, TimeBookmark?>,
    val density: Float,
    val grabRadiusPx: Float,
)

/** Outcome callbacks of a scrubber gesture. */
private class ScrubberSeekCallbacks(
    val onStart: (Long) -> Unit,
    val onMove: (Long) -> Unit,
    val onEnd: (Long) -> Unit,
    val onCancel: () -> Unit,
    val onSpeedChange: (Float) -> Unit,
)

/** Mutable bookkeeping of an in-flight scrub gesture. */
private class ScrubberDragState(
    var seeking: Boolean = false,
    var multiplier: Float = 1f,
    var boundaryEdge: Int = 0,
    var snappedMs: Long? = null,
    var grabOffsetPx: Float = 0f,
    var rawFraction: Float = 0f,
    val velocityTracker: RavenVelocityTracker = RavenVelocityTracker(),
)

@Composable
internal fun Modifier.scrubberInput(
    durationMs: Long,
    onScrubStart: (Long) -> Unit,
    onScrubMove: (Long) -> Unit,
    onScrubEnd: (Long) -> Unit,
    onScrubCancel: () -> Unit,
    timeBookmarks: List<TimeBookmark>,
    playedFraction: Float,
    onScrubSpeedChange: (Float) -> Unit = {},
): Modifier {
    val feedback = LocalRavenFeedback.current
    val durationState by rememberUpdatedState(durationMs)
    val playedFractionState by rememberUpdatedState(playedFraction)
    val bookmarksState by rememberUpdatedState(timeBookmarks)
    val startCb by rememberUpdatedState(onScrubStart)
    val moveCb by rememberUpdatedState(onScrubMove)
    val endCb by rememberUpdatedState(onScrubEnd)
    val cancelCb by rememberUpdatedState(onScrubCancel)
    val speedCb by rememberUpdatedState(onScrubSpeedChange)
    var trackWidthPx by remember { mutableFloatStateOf(1f) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    fun resolveTargetAndSnap(fraction: Float, dur: Long): Pair<Long, TimeBookmark?> {
        val raw = (dur * fraction.coerceIn(0f, 1f)).toLong()
        val snapped = snapToNearestBookmark(raw, dur, bookmarksState)
        return (snapped?.positionMs ?: raw) to snapped
    }
    fun resolveTargetMs(fraction: Float, dur: Long): Long = resolveTargetAndSnap(fraction, dur).first
    return this
        .height(48.dp)
        .onSizeChanged { trackWidthPx = it.width.toFloat().coerceAtLeast(1f) }
        .semantics {
            contentDescription = "播放进度条"
            if (durationMs > 0L) {
                progressBarRangeInfo = ProgressBarRangeInfo(current = playedFraction, range = 0f..1f)
                setProgress { targetFraction ->
                    val targetMs = resolveTargetMs(targetFraction, durationMs)
                    startCb(targetMs)
                    endCb(targetMs)
                    true
                }
            }
        }
        .testTag(PlayerTestTags.PLAYER_SCRUBBER)
        .pointerInput(Unit) {
            detectTapGestures { offset ->
                val dur = durationState
                if (dur <= 0L) return@detectTapGestures
                val target = resolveTargetMs((offset.x / trackWidthPx).coerceIn(0f, 1f), dur)
                startCb(target)
                endCb(target)
            }
        }
        .pointerInput(feedback) {
            detectScrubberSeekGesture(
                session = ScrubberSeekSession(
                    durationProvider = { durationState },
                    trackWidthProvider = { trackWidthPx },
                    fractionProvider = { playedFractionState.coerceIn(0f, 1f) },
                    onFractionUpdate = { dragFraction = it },
                    resolveTargetAndSnap = ::resolveTargetAndSnap,
                    density = density,
                    grabRadiusPx = SCRUBBER_THUMB_GRAB_RADIUS_DP.dp.toPx(),
                ),
                callbacks = ScrubberSeekCallbacks(
                    onStart = {
                        feedback.perform(RavenFeedbackEffect.TAP)
                        startCb(it)
                    },
                    onMove = { moveCb(it) },
                    onEnd = { endCb(it) },
                    onCancel = { cancelCb() },
                    onSpeedChange = { speedCb(it) },
                ),
                feedback = feedback,
            )
        }
}

private suspend fun PointerInputScope.detectScrubberSeekGesture(
    session: ScrubberSeekSession,
    callbacks: ScrubberSeekCallbacks,
    feedback: RavenFeedbackController,
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val dur = session.durationProvider()
        if (dur <= 0L) return@awaitEachGesture
        val downPos = down.position
        val state = ScrubberDragState()
        state.velocityTracker.addSample(down.position.x, down.uptimeMillis)
        try {
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id }
                if (change == null) {
                    if (state.seeking) callbacks.onCancel()
                    break
                }
                if (!change.pressed || change.changedToUpIgnoreConsumed()) {
                    if (state.seeking) callbacks.onEnd(resolveScrubberReleaseTarget(session, state, dur))
                    break
                }
                val keepGoing = if (state.seeking) {
                    updateScrubDrag(session, callbacks, feedback, downPos, change, dur, state)
                } else {
                    startScrubIfPastSlop(session, callbacks, downPos, change, dur, state)
                }
                if (!keepGoing) break
            }
        } finally {
            if (state.seeking) callbacks.onSpeedChange(1f)
        }
    }
}

/** Handles the initial slop check; returns `false` when a vertical motion cancels the gesture. */
private fun startScrubIfPastSlop(
    session: ScrubberSeekSession,
    callbacks: ScrubberSeekCallbacks,
    downPos: Offset,
    change: PointerInputChange,
    dur: Long,
    state: ScrubberDragState,
): Boolean {
    val density = session.density
    val dxDp = (change.position.x - downPos.x) / density
    val dyDp = (change.position.y - downPos.y) / density
    if (!shouldTreatScrubberGestureAsSeek(dxDp, dyDp)) {
        return !(abs(dyDp) >= RAVEN_SCRUBBER_HORIZONTAL_THRESHOLD_DP && abs(dyDp) > abs(dxDp))
    }
    state.seeking = true
    val trackWidth = session.trackWidthProvider()
    state.grabOffsetPx = resolveRavenGrabOffsetPx(
        pointerPx = downPos.x,
        thumbPx = session.fractionProvider() * trackWidth,
        grabRadiusPx = session.grabRadiusPx,
    )
    val startRaw = ((change.position.x - state.grabOffsetPx) / trackWidth)
        .takeIf { it.isFinite() } ?: 0f
    state.rawFraction = startRaw
    val startFrac = startRaw.coerceIn(0f, 1f)
    val (targetMs, snapped) = session.resolveTargetAndSnap(startFrac, dur)
    state.boundaryEdge = resolveFractionBoundaryEdge(startFrac)
    state.snappedMs = snapped?.positionMs
    session.onFractionUpdate(applyRavenRubberBandRange(startRaw, 0f, 1f, trackWidth))
    callbacks.onSpeedChange(1f)
    callbacks.onStart(targetMs)
    change.consume()
    return true
}

private fun updateScrubDrag(
    session: ScrubberSeekSession,
    callbacks: ScrubberSeekCallbacks,
    feedback: RavenFeedbackController,
    downPos: Offset,
    change: PointerInputChange,
    dur: Long,
    state: ScrubberDragState,
): Boolean {
    val density = session.density
    val deltaX = change.position.x - change.previousPosition.x
    val liftDp = (downPos.y - change.position.y) / density
    val multiplier = resolveFineScrubMultiplier(liftDp)
    if (multiplier != state.multiplier) {
        state.multiplier = multiplier
        callbacks.onSpeedChange(multiplier)
        feedback.perform(RavenFeedbackEffect.TAB_SWITCH)
    }
    change.consume()
    state.velocityTracker.addSample(change.position.x, change.uptimeMillis)
    val trackWidth = session.trackWidthProvider()
    state.rawFraction += (deltaX * multiplier) / trackWidth
    val nextFrac = state.rawFraction.coerceIn(0f, 1f)
    val edge = resolveFractionBoundaryEdge(nextFrac)
    if (edge != 0 && edge != state.boundaryEdge) {
        feedback.perform(RavenFeedbackEffect.TAP)
    }
    state.boundaryEdge = edge
    val (targetMs, snapped) = session.resolveTargetAndSnap(nextFrac, dur)
    if (snapped != null && snapped.positionMs != state.snappedMs) {
        feedback.perform(RavenFeedbackEffect.TAP)
    }
    state.snappedMs = snapped?.positionMs
    session.onFractionUpdate(applyRavenRubberBandRange(state.rawFraction, 0f, 1f, trackWidth))
    callbacks.onMove(targetMs)
    return true
}

/** Carries a flick forward by pointer velocity before committing the released position. */
private fun resolveScrubberReleaseTarget(
    session: ScrubberSeekSession,
    state: ScrubberDragState,
    dur: Long,
): Long {
    val releasedFraction = state.rawFraction.coerceIn(0f, 1f)
    val projected = projectRavenReleaseValue(
        currentValue = releasedFraction,
        velocityPxPerSecond = state.velocityTracker.velocityPxPerSecond() * state.multiplier,
        dimensionPx = session.trackWidthProvider(),
        valueSpan = 1f,
        minValue = 0f,
        maxValue = 1f,
    )
    if (projected != releasedFraction) session.onFractionUpdate(projected)
    return session.resolveTargetAndSnap(projected, dur).first
}

private fun resolveFractionBoundaryEdge(fraction: Float): Int = when {
    fraction <= 0f -> -1
    fraction >= 1f -> 1
    else -> 0
}
