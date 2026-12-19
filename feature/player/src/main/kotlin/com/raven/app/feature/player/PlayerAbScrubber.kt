package com.raven.app.feature.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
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
 * Custom cinema scrubber rendering buffered track, HarmonyOS Brand played progress, active thumb,
 * A-B loop range span + A/B markers, TimeBookmark visual dots with magnetic snapping, and local
 * intro/outro skip segments.
 *
 * Touch target height is `48.dp`, cancels cleanly via [onScrubCancel] without committing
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
    onScrubSpeedChange: (Float) -> Unit = {},
) {
    val colors = LocalRavenColors.current
    val playedFraction = fractionOf(positionMs, durationMs)
    val bufferedFraction = fractionOf(bufferedPositionMs, durationMs)



    Box(
        modifier = modifier.scrubberInput(
            durationMs, onScrubStart, onScrubMove, onScrubEnd, onScrubCancel,
            timeBookmarks, playedFraction, onScrubSpeedChange,
        ),
        contentAlignment = Alignment.Center,
    ) {
        PlayerScrubberTrack(
            durationMs, loopRange, timeBookmarks, skipRule, isScrubbing, colors,
            playedFraction, bufferedFraction,
        )
    }
}

internal fun fractionOf(valueMs: Long, durationMs: Long): Float =
    if (durationMs > 0L) (valueMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
