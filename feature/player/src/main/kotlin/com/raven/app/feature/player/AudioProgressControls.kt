package com.raven.app.feature.player

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenCompactBanner
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenSlider
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenTextButtonTone
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.tabular
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun AudioLiveProgressBar(
    active: Boolean,
    playbackProgress: StateFlow<AudioProgressSnapshot>,
    onSeekTo: (Long) -> Unit,
) {
    val progress by playbackProgress.collectAsStateWithLifecycle()
    AudioProgressBar(
        active = active,
        positionMs = progress.positionMs,
        durationMs = progress.durationMs,
        onSeekTo = onSeekTo,
    )
}

@Composable
internal fun AudioLiveCompactProgress(
    active: Boolean,
    playbackProgress: StateFlow<AudioProgressSnapshot>,
    onSeekTo: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val progress by playbackProgress.collectAsStateWithLifecycle()
    var dragging by remember { mutableStateOf(false) }
    var dragPosition by remember { mutableFloatStateOf(0f) }
    AudioProgressSlider(
        active = active,
        positionMs = progress.positionMs,
        durationMs = progress.durationMs,
        dragging = dragging,
        dragPosition = dragPosition,
        onDragUpdate = { nextDragging, nextFraction ->
            dragging = nextDragging
            dragPosition = nextFraction
        },
        onSeekTo = onSeekTo,
        inactiveTrackColor = colors.surface3,
        modifier = modifier,
    )
}

@Composable
internal fun AudioInlineErrorBanner(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    RavenCompactBanner(
        message = message,
        tone = RavenStatusTone.ERROR,
        messageMaxLines = 2,
        modifier = modifier,
        trailing = {
            RavenTextButton(
                text = "重试",
                onClick = onRetry,
                size = RavenButtonSize.Small,
                tone = RavenTextButtonTone.Neutral,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            )
        },
    )
}

@Composable
internal fun AudioProgressBar(
    active: Boolean,
    positionMs: Long,
    durationMs: Long,
    onSeekTo: (Long) -> Unit,
) {
    val colors = LocalRavenColors.current
    var dragging by remember { mutableStateOf(false) }
    var dragPosition by remember { mutableFloatStateOf(0f) }

    AudioProgressSlider(
        active = active,
        positionMs = positionMs,
        durationMs = durationMs,
        dragging = dragging,
        dragPosition = dragPosition,
        onDragUpdate = { nextDragging, nextFraction ->
            dragging = nextDragging
            dragPosition = nextFraction
        },
        onSeekTo = onSeekTo,
        inactiveTrackColor = colors.surface2,
        modifier = Modifier.fillMaxWidth(),
    )
    val displayedPositionMs = if (dragging && durationMs > 0L) {
        (dragPosition * durationMs).toLong().coerceIn(0L, durationMs)
    } else {
        positionMs
    }
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = RavenFormatters.formatDurationMs(displayedPositionMs),
            style = MaterialTheme.typography.labelSmall.tabular(),
            color = colors.inkTertiary,
        )
        Spacer(modifier = Modifier.weight(1f))
        Text(
            text = if (durationMs > 0L) RavenFormatters.formatDurationMs(durationMs) else "--:--",
            style = MaterialTheme.typography.labelSmall.tabular(),
            color = colors.inkTertiary,
        )
    }
}

@Composable
private fun AudioProgressSlider(
    active: Boolean,
    positionMs: Long,
    durationMs: Long,
    dragging: Boolean,
    dragPosition: Float,
    onDragUpdate: (Boolean, Float) -> Unit,
    onSeekTo: (Long) -> Unit,
    inactiveTrackColor: Color,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    RavenSlider(
        value = when {
            dragging -> dragPosition
            durationMs > 0L && active -> (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        },
        onValueChange = { onDragUpdate(true, it) },
        onValueChangeFinished = {
            if (durationMs > 0L && active) {
                onSeekTo((dragPosition * durationMs).toLong())
            }
            onDragUpdate(false, dragPosition)
        },
        enabled = active && durationMs > 0L,
        activeTrackColor = colors.crimson,
        inactiveTrackColor = inactiveTrackColor,
        modifier = modifier.semantics { contentDescription = "播放进度" },
    )
}
