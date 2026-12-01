package com.raven.app.feature.player

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import com.raven.app.core.model.TimeBookmark

@Composable
internal fun scrubberInput(
    durationMs: Long,
    onScrubStart: (Long) -> Unit,
    onScrubMove: (Long) -> Unit,
    onScrubEnd: (Long) -> Unit,
    modifier: Modifier,
    onScrubCancel: () -> Unit,
    timeBookmarks: List<TimeBookmark>,
    playedFraction: Float,
): Modifier {
    val durationState by rememberUpdatedState(durationMs)
    val bookmarksState by rememberUpdatedState(timeBookmarks)
    val startCb by rememberUpdatedState(onScrubStart)
    val moveCb by rememberUpdatedState(onScrubMove)
    val endCb by rememberUpdatedState(onScrubEnd)
    val cancelCb by rememberUpdatedState(onScrubCancel)
    var trackWidthPx by remember { mutableFloatStateOf(1f) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    fun resolveTargetMs(fraction: Float, dur: Long): Long {
        val raw = (dur * fraction.coerceIn(0f, 1f)).toLong()
        return snapToNearestBookmark(raw, dur, bookmarksState)?.positionMs ?: raw
    }
    return modifier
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
        }
}
