package com.raven.app.feature.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.media.playback.VideoLoopRange
import com.raven.app.core.model.SeriesSkipRule
import com.raven.app.core.model.TimeBookmark

@Composable
internal fun PlayerScrubberTrack(
    durationMs: Long,
    loopRange: VideoLoopRange,
    timeBookmarks: List<TimeBookmark>,
    skipRule: SeriesSkipRule?,
    isScrubbing: Boolean,
    colors: RavenExtendedColors,
    playedFraction: Float,
    bufferedFraction: Float,
) {
    val motionReduced = LocalMotionReduced.current
    val reduceTransparency = LocalReduceTransparency.current
    val scrubScaleState = animateFloatAsState(
        targetValue = if (isScrubbing) 1f else 0f,
        animationSpec = if (motionReduced) snap() else RavenMotion.interactiveSpringSpec(),
        label = "playerScrubberExpand",
    )
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(22.dp),
    ) {
        val expandT = scrubScaleState.value.coerceIn(0f, 1.3f)
        val trackHeight = (3.dp + 2.dp * expandT).toPx()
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
                color = colors.inkSecondary.copy(alpha = 0.52f),
                topLeft = Offset(0f, topY),
                size = Size(size.width * bufferedFraction, trackHeight),
                cornerRadius = corner,
            )
        }

        // Local intro/outro skip segments (subtle translucent guide)
        drawSkipRegions(durationMs, skipRule, colors, trackHeight, topY, corner)

        // Played progress track (HarmonyOS Brand)
        if (playedFraction > 0f) {
            drawRoundRect(
                color = colors.crimson,
                topLeft = Offset(0f, topY),
                size = Size(size.width * playedFraction, trackHeight),
                cornerRadius = corner,
            )
        }

        // A-B loop range & markers
        drawLoopRange(durationMs, loopRange, colors, trackHeight, centerY, topY, corner)

        // TimeBookmark visual markers (4dp soft white / HarmonyOS Brand dots)
        drawBookmarks(durationMs, timeBookmarks, colors, centerY)

        val thumbX = (size.width * playedFraction).coerceIn(thumbRadius, (size.width - thumbRadius).coerceAtLeast(thumbRadius))
        drawScrubberThumb(
            center = Offset(thumbX, centerY),
            radius = thumbRadius,
            glowStrength = if (reduceTransparency) 0f else expandT.coerceAtMost(1f),
            colors = colors,
        )
    }
}

private fun DrawScope.drawScrubberThumb(
    center: Offset,
    radius: Float,
    glowStrength: Float,
    colors: RavenExtendedColors,
) {
    if (glowStrength > 0f) {
        drawCircle(
            color = colors.accentGlow.copy(alpha = colors.accentGlow.alpha * glowStrength),
            radius = radius + 1.5.dp.toPx(),
            center = center,
        )
    }
    drawCircle(color = colors.inkPrimary, radius = radius, center = center)
    drawCircle(
        color = colors.crimson,
        radius = (radius * 0.42f).coerceAtLeast(2.5.dp.toPx()),
        center = center,
    )
}
