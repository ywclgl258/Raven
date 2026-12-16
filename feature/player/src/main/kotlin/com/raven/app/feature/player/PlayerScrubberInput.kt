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
                durationProvider = { durationState },
                trackWidthProvider = { trackWidthPx },
                fractionProvider = { dragFraction },
                onFractionUpdate = { dragFraction = it },
                resolveTargetAndSnap = ::resolveTargetAndSnap,
                onStart = {
                    feedback.perform(RavenFeedbackEffect.TAP)
                    startCb(it)
                },
                onMove = { moveCb(it) },
                onEnd = { endCb(it) },
                onCancel = { cancelCb() },
                onSpeedChange = { speedCb(it) },
                feedback = feedback,
            )
        }
}

private suspend fun PointerInputScope.detectScrubberSeekGesture(
    durationProvider: () -> Long,
    trackWidthProvider: () -> Float,
    fractionProvider: () -> Float,
    onFractionUpdate: (Float) -> Unit,
    resolveTargetAndSnap: (Float, Long) -> Pair<Long, TimeBookmark?>,
    onStart: (Long) -> Unit,
    onMove: (Long) -> Unit,
    onEnd: (Long) -> Unit,
    onCancel: () -> Unit,
    onSpeedChange: (Float) -> Unit,
    feedback: RavenFeedbackController,
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val dur = durationProvider()
        if (dur <= 0L) return@awaitEachGesture
        val downPos = down.position
        var seeking = false
        var lastMultiplier = 1f
        var lastBoundaryEdge = 0
        var lastSnappedBookmarkMs: Long? = null
        try {
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id }
                if (change == null) {
                    if (seeking) onCancel()
                    break
                }
                if (!change.pressed || change.changedToUpIgnoreConsumed()) {
                    if (seeking) onEnd(resolveTargetAndSnap(fractionProvider(), dur).first)
                    break
                }
                if (!seeking) {
                    val dxDp = (change.position.x - downPos.x).toDp().value
                    val dyDp = (change.position.y - downPos.y).toDp().value
                    if (shouldTreatScrubberGestureAsSeek(dxDp, dyDp)) {
                        seeking = true
                        val startFrac = (change.position.x / trackWidthProvider()).coerceIn(0f, 1f)
                        val (targetMs, snapped) = resolveTargetAndSnap(startFrac, dur)
                        lastBoundaryEdge = resolveFractionBoundaryEdge(startFrac)
                        lastSnappedBookmarkMs = snapped?.positionMs
                        onFractionUpdate(startFrac)
                        onSpeedChange(1f)
                        onStart(targetMs)
                        change.consume()
                    } else if (abs(dyDp) >= RAVEN_SCRUBBER_HORIZONTAL_THRESHOLD_DP && abs(dyDp) > abs(dxDp)) {
                        break
                    }
                } else {
                    val deltaX = change.position.x - change.previousPosition.x
                    val liftDp = (downPos.y - change.position.y).toDp().value
                    val multiplier = resolveFineScrubMultiplier(liftDp)
                    if (multiplier != lastMultiplier) {
                        lastMultiplier = multiplier
                        onSpeedChange(multiplier)
                        feedback.perform(RavenFeedbackEffect.TAB_SWITCH)
                    }
                    change.consume()
                    val nextFrac = (fractionProvider() + (deltaX * multiplier) / trackWidthProvider()).coerceIn(0f, 1f)
                    val edge = resolveFractionBoundaryEdge(nextFrac)
                    if (edge != 0 && edge != lastBoundaryEdge) {
                        feedback.perform(RavenFeedbackEffect.TAP)
                    }
                    lastBoundaryEdge = edge
                    val (targetMs, snapped) = resolveTargetAndSnap(nextFrac, dur)
                    if (snapped != null && snapped.positionMs != lastSnappedBookmarkMs) {
                        feedback.perform(RavenFeedbackEffect.TAP)
                    }
                    lastSnappedBookmarkMs = snapped?.positionMs
                    onFractionUpdate(nextFrac)
                    onMove(targetMs)
                }
            }
        } finally {
            if (seeking) onSpeedChange(1f)
        }
    }
}

private fun resolveFractionBoundaryEdge(fraction: Float): Int = when {
    fraction <= 0f -> -1
    fraction >= 1f -> 1
    else -> 0
}
