package com.raven.app.feature.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.media.playback.VideoLoopRange
import com.raven.app.core.model.SeriesSkipRule
import com.raven.app.core.model.TimeBookmark
import kotlin.math.abs

/** Snaps [rawPositionMs] to the nearest [TimeBookmark] within 1.5% of [durationMs] (min 1.5s). */
internal fun snapToNearestBookmark(
    rawPositionMs: Long,
    durationMs: Long,
    bookmarks: List<TimeBookmark>,
): TimeBookmark? {
    if (durationMs <= 0L || bookmarks.isEmpty()) return null
    val thresholdMs = maxOf((durationMs * 0.015).toLong(), 1_500L)
    var best: TimeBookmark? = null
    var bestDistance = Long.MAX_VALUE
    for (bm in bookmarks) {
        if (bm.positionMs in 0L..durationMs) {
            val distance = abs(bm.positionMs - rawPositionMs)
            if (distance <= thresholdMs && distance < bestDistance) {
                best = bm
                bestDistance = distance
            }
        }
    }
    return best
}

/**
 * Custom cinema scrubber rendering buffered track, Raven Crimson played progress, active thumb,
 * A-B loop range span + A/B markers, TimeBookmark visual dots with magnetic snapping, and local
 * intro/outro skip segments.
 *
 * Touch target height is `44.dp` (P1-V7), cancels cleanly via [onScrubCancel] without committing
 * a seek, and exposes TalkBack `progressBarRangeInfo` + `setProgress` semantics.
 */
@Composable
internal fun PlayerAbScrubber(
    positionMs: Long,
    bufferedPositionMs: Long,
    durationMs: Long,
    loopRange: VideoLoopRange,
    onScrubStart: (Long) -> Unit,
    onScrubMove: (Long) -> Unit,
    onScrubEnd: (Long) -> Unit,
    modifier: Modifier = Modifier,
    onScrubCancel: () -> Unit = {},
    timeBookmarks: List<TimeBookmark> = emptyList(),
    skipRule: SeriesSkipRule? = null,
    isScrubbing: Boolean = false,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val durationState by rememberUpdatedState(durationMs)
    val bookmarksState by rememberUpdatedState(timeBookmarks)
    val startCb by rememberUpdatedState(onScrubStart)
    val moveCb by rememberUpdatedState(onScrubMove)
    val endCb by rememberUpdatedState(onScrubEnd)
    val cancelCb by rememberUpdatedState(onScrubCancel)
    val scrubScaleState = animateFloatAsState(
        targetValue = if (isScrubbing) 1f else 0f,
        animationSpec = if (motionReduced) snap() else RavenMotion.interactiveSpringSpec(),
        label = "playerScrubberExpand",
    )

    var trackWidthPx by remember { mutableFloatStateOf(1f) }
    var dragFraction by remember { mutableFloatStateOf(0f) }

    val playedFraction = fractionOf(positionMs, durationMs)
    val bufferedFraction = fractionOf(bufferedPositionMs, durationMs)

    fun resolveTargetMs(fraction: Float, dur: Long): Long {
        val raw = (dur * fraction.coerceIn(0f, 1f)).toLong()
        return snapToNearestBookmark(raw, dur, bookmarksState)?.positionMs ?: raw
    }

    Box(
        modifier = modifier
            .height(44.dp)
            .onSizeChanged { trackWidthPx = it.width.toFloat().coerceAtLeast(1f) }
            .semantics {
                contentDescription = "播放进度条"
                if (durationMs > 0L) {
                    progressBarRangeInfo = ProgressBarRangeInfo(
                        current = playedFraction,
                        range = 0f..1f,
                    )
                    setProgress { targetFraction ->
                        val clamped = targetFraction.coerceIn(0f, 1f)
                        val targetMs = (durationMs * clamped).toLong()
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
                    val frac = (offset.x / trackWidthPx).coerceIn(0f, 1f)
                    val target = resolveTargetMs(frac, dur)
                    startCb(target)
                    endCb(target)
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        val dur = durationState
                        if (dur <= 0L) return@detectHorizontalDragGestures
                        dragFraction = (offset.x / trackWidthPx).coerceIn(0f, 1f)
                        startCb(resolveTargetMs(dragFraction, dur))
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        val dur = durationState
                        if (dur <= 0L) return@detectHorizontalDragGestures
                        change.consume()
                        dragFraction = (dragFraction + dragAmount / trackWidthPx).coerceIn(0f, 1f)
                        moveCb(resolveTargetMs(dragFraction, dur))
                    },
                    onDragEnd = {
                        val dur = durationState
                        if (dur > 0L) endCb(resolveTargetMs(dragFraction, dur))
                    },
                    onDragCancel = {
                        cancelCb()
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(22.dp),
        ) {
            val expandT = scrubScaleState.value.coerceIn(0f, 1.3f)
            val trackHeight = (3.5.dp + 2.dp * expandT).toPx()
            val thumbRadius = (6.dp + 2.5.dp * expandT).toPx()
            val centerY = size.height / 2f
            val topY = centerY - trackHeight / 2f
            val corner = CornerRadius(trackHeight / 2f, trackHeight / 2f)

            // Base track
            drawRoundRect(
                color = colors.surface3.copy(alpha = 0.85f),
                topLeft = Offset(0f, topY),
                size = Size(size.width, trackHeight),
                cornerRadius = corner,
            )

            // Buffered track
            if (bufferedFraction > 0f) {
                drawRoundRect(
                    color = colors.inkSecondary.copy(alpha = 0.40f),
                    topLeft = Offset(0f, topY),
                    size = Size(size.width * bufferedFraction, trackHeight),
                    cornerRadius = corner,
                )
            }

            // Local intro/outro skip segments (subtle translucent guide)
            if (durationMs > 0L && skipRule != null) {
                if (skipRule.introEndMs > skipRule.introStartMs && skipRule.introEndMs < durationMs) {
                    val sX = size.width * fractionOf(skipRule.introStartMs, durationMs)
                    val eX = size.width * fractionOf(skipRule.introEndMs, durationMs)
                    drawRoundRect(
                        color = colors.inkPrimary.copy(alpha = 0.30f),
                        topLeft = Offset(sX, topY),
                        size = Size((eX - sX).coerceAtLeast(2.dp.toPx()), trackHeight),
                        cornerRadius = corner,
                    )
                }
                if (skipRule.outroStartMs > 0L && durationMs > skipRule.outroStartMs) {
                    val oStart = (durationMs - skipRule.outroStartMs).coerceAtLeast(0L)
                    val sX = size.width * fractionOf(oStart, durationMs)
                    drawRoundRect(
                        color = colors.inkPrimary.copy(alpha = 0.25f),
                        topLeft = Offset(sX, topY),
                        size = Size((size.width - sX).coerceAtLeast(2.dp.toPx()), trackHeight),
                        cornerRadius = corner,
                    )
                }
            }

            // Played progress track (Raven Crimson)
            if (playedFraction > 0f) {
                drawRoundRect(
                    color = colors.crimson,
                    topLeft = Offset(0f, topY),
                    size = Size(size.width * playedFraction, trackHeight),
                    cornerRadius = corner,
                )
            }

            // A-B loop range & markers
            if (durationMs > 0L && loopRange.hasStart) {
                val startFrac = (loopRange.startMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                val startX = size.width * startFrac
                if (loopRange.isActive) {
                    val endFrac = (loopRange.endMs.toFloat() / durationMs.toFloat()).coerceIn(startFrac, 1f)
                    val endX = size.width * endFrac
                    drawRoundRect(
                        color = colors.warning.copy(alpha = 0.85f),
                        topLeft = Offset(startX, topY - 1.dp.toPx()),
                        size = Size((endX - startX).coerceAtLeast(2.dp.toPx()), trackHeight + 2.dp.toPx()),
                        cornerRadius = corner,
                    )
                    drawLine(
                        color = colors.warning,
                        start = Offset(endX, centerY - 7.dp.toPx()),
                        end = Offset(endX, centerY + 7.dp.toPx()),
                        strokeWidth = 2.dp.toPx(),
                    )
                }
                drawLine(
                    color = colors.warning,
                    start = Offset(startX, centerY - 7.dp.toPx()),
                    end = Offset(startX, centerY + 7.dp.toPx()),
                    strokeWidth = 2.dp.toPx(),
                )
            }

            // TimeBookmark visual markers (4dp soft white / Raven Crimson dots)
            if (durationMs > 0L && timeBookmarks.isNotEmpty()) {
                val dotRadius = 2.4.dp.toPx()
                val ringRadius = 3.6.dp.toPx()
                for (bm in timeBookmarks) {
                    if (bm.positionMs in 0L..durationMs) {
                        val bmX = size.width * (bm.positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                        val isSegment = bm.endPositionMs != null
                        drawCircle(
                            color = colors.canvas.copy(alpha = 0.72f),
                            radius = ringRadius,
                            center = Offset(bmX, centerY),
                        )
                        drawCircle(
                            color = if (isSegment) colors.crimson else colors.inkPrimary.copy(alpha = 0.92f),
                            radius = dotRadius,
                            center = Offset(bmX, centerY),
                        )
                    }
                }
            }

            // Scrubber thumb
            val thumbX = (size.width * playedFraction).coerceIn(thumbRadius, (size.width - thumbRadius).coerceAtLeast(thumbRadius))
            drawCircle(
                color = colors.inkPrimary,
                radius = thumbRadius,
                center = Offset(thumbX, centerY),
            )
            drawCircle(
                color = colors.crimson,
                radius = (thumbRadius * 0.42f).coerceAtLeast(2.5.dp.toPx()),
                center = Offset(thumbX, centerY),
            )
        }
    }
}

private fun fractionOf(valueMs: Long, durationMs: Long): Float =
    if (durationMs > 0L) (valueMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
