package com.raven.app.feature.player

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenElevationLevel
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.ravenElevation
import com.raven.app.core.designsystem.theme.ravenMediaHudSurface
import com.raven.app.core.model.TimeBookmark

@Composable
internal fun PlayerSeekPreview(
    previewFrame: Bitmap?,
    scrubPositionMs: Long,
    isScrubbing: Boolean,
    snappedBookmark: TimeBookmark?,
    scrubSpeedMultiplier: Float = 1f,
) {
    val motionReduced = LocalMotionReduced.current
    AnimatedVisibility(
        visible = isScrubbing,
        enter = RavenMotion.overlayFadeEnter(motionReduced),
        exit = RavenMotion.overlayFadeExit(motionReduced),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            val baseTimestamp = RavenFormatters.formatDurationMs(scrubPositionMs)
            val bookmarkNote = snappedBookmark?.label?.trim()?.takeIf { it.isNotEmpty() }
            val fineHint = when {
                scrubSpeedMultiplier <= 0.3f -> "0.25× 精调"
                scrubSpeedMultiplier <= 0.6f -> "0.5× 精调"
                else -> null
            }
            val caption = listOfNotNull(baseTimestamp, bookmarkNote, fineHint).joinToString(" · ")
            val frame = previewFrame
            if (frame == null) {
                SeekPreviewTimestampCapsule(caption)
            } else {
                SeekPreviewThumbnailCard(bitmap = frame, timestampLabel = caption)
            }
        }
    }
}

@Composable
internal fun PlayerBottomBar(
    uiState: PlayerUiState,
    previewFrame: Bitmap?,
    onTogglePlayPause: () -> Unit,
    onScrubStart: () -> Unit,
    onScrubPositionChange: (Long) -> Unit,
    onScrubCommit: (Long) -> Unit,
    onScrubCancel: () -> Unit,
    onOpenAbLoopSheet: () -> Unit,
    onOpenSpeedSheet: () -> Unit,
    onOpenQualitySheet: () -> Unit,
    onToggleFullscreen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val durationMs = uiState.effectiveDurationMs
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPositionMs by remember { mutableLongStateOf(0L) }
    var scrubSpeedMultiplier by remember { mutableFloatStateOf(1f) }

    val displayedPositionMs = if (isScrubbing) scrubPositionMs else uiState.positionMs
    val snappedBookmark = if (isScrubbing) {
        snapToNearestBookmark(scrubPositionMs, durationMs, uiState.timeBookmarks)
    } else {
        null
    }

    Column(
        modifier = modifier.seekBarBackground(uiState.local.isFullscreen),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PlayerSeekPreview(previewFrame, scrubPositionMs, isScrubbing, snappedBookmark, scrubSpeedMultiplier)

        PlayerAbScrubber(
            positionMs = displayedPositionMs,
            bufferedPositionMs = uiState.bufferedPositionMs,
            durationMs = durationMs,
            loopRange = uiState.loopRange,
            isScrubbing = isScrubbing,
            onScrubStart = { targetMs ->
                isScrubbing = true
                scrubPositionMs = targetMs
                onScrubStart()
                onScrubPositionChange(targetMs)
            },
            onScrubMove = { targetMs ->
                scrubPositionMs = targetMs
                onScrubPositionChange(targetMs)
            },
            onScrubEnd = { targetMs ->
                isScrubbing = false
                scrubSpeedMultiplier = 1f
                onScrubCommit(targetMs)
            },
            onScrubCancel = {
                isScrubbing = false
                scrubSpeedMultiplier = 1f
                onScrubCancel()
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp),
            timeBookmarks = uiState.timeBookmarks,
            skipRule = uiState.local.activeSkipRule,
            onScrubSpeedChange = { scrubSpeedMultiplier = it },
        )

        PlayerTimelineActions(
            uiState, onTogglePlayPause, onOpenAbLoopSheet, onOpenSpeedSheet,
            onOpenQualitySheet, onToggleFullscreen, durationMs, displayedPositionMs,
        )
    }
}

private val PlayerDockShape = RoundedCornerShape(22.dp)

@Composable
private fun Modifier.seekBarBackground(fullscreen: Boolean): Modifier {
    val colors = LocalRavenColors.current
    if (fullscreen) {
        return this
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color.Transparent, colors.canvas.copy(alpha = 0.56f)),
                ),
            )
            .displayCutoutPadding()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .ravenElevation(RavenElevationLevel.Chrome, cornerRadius = 22.dp)
            .ravenMediaHudSurface(shape = PlayerDockShape, borderWidth = 0.85.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    }
    return this
        .fillMaxWidth()
        .background(
            Brush.verticalGradient(
                colors = listOf(
                    Color.Transparent,
                    colors.canvas.copy(alpha = 0.45f),
                    colors.canvas.copy(alpha = 0.88f),
                ),
            ),
        )
        .padding(horizontal = 10.dp, vertical = 6.dp)
}
