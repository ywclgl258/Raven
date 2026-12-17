package com.raven.app.feature.player

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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

/**
 * Mutable holder for the in-flight audio scrub position. Slider clean-tap, TalkBack `setProgress`
 * and keyboard stepping fire `onValueChange` + `onValueChangeFinished` synchronously in one frame
 * without recomposition, so the finish handler reads the latest fraction from this holder instead
 * of a stale parameter captured on the previous frame.
 */
@Stable
internal class AudioProgressDragState {
    var dragging by mutableStateOf(false)
    var position by mutableFloatStateOf(0f)
    private var seekable = false

    val clampedPosition: Float get() = position.coerceIn(0f, 1f)

    fun onValueChange(fraction: Float) {
        dragging = true
        position = fraction.coerceIn(0f, 1f)
    }

    /** Returns the seek target in ms when playback is still seekable, null otherwise. */
    fun consumeSeekTarget(active: Boolean, durationMs: Long): Long? {
        val fraction = clampedPosition
        dragging = false
        return if (active && durationMs > 0L) (fraction * durationMs).toLong() else null
    }

    /** Drops a pending drag when playback stops being seekable so a stale fraction can't stick. */
    fun syncSeekable(seekableNow: Boolean) {
        if (seekableNow) {
            seekable = true
        } else if (seekable) {
            seekable = false
            dragging = false
        }
    }
}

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
    val drag = remember { AudioProgressDragState() }
    AudioProgressSlider(
        active = active,
        positionMs = progress.positionMs,
        durationMs = progress.durationMs,
        drag = drag,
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
    val drag = remember { AudioProgressDragState() }
    AudioProgressSlider(
        active = active,
        positionMs = positionMs,
        durationMs = durationMs,
        drag = drag,
        onSeekTo = onSeekTo,
        inactiveTrackColor = colors.surface2,
        modifier = Modifier.fillMaxWidth(),
    )
    val displayedPositionMs = if (drag.dragging && durationMs > 0L) {
        (drag.clampedPosition * durationMs).toLong().coerceIn(0L, durationMs)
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
    drag: AudioProgressDragState,
    onSeekTo: (Long) -> Unit,
    inactiveTrackColor: Color,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val enabled = active && durationMs > 0L
    // Latest callbacks for the slider handlers so a synchronous finish in the same frame never
    // re-reads values captured by the previous composition.
    val latestActive = rememberUpdatedState(active)
    val latestDuration = rememberUpdatedState(durationMs)
    val latestOnSeekTo = rememberUpdatedState(onSeekTo)
    LaunchedEffect(enabled) { drag.syncSeekable(enabled) }
    RavenSlider(
        value = when {
            drag.dragging -> drag.clampedPosition
            enabled -> (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        },
        onValueChange = drag::onValueChange,
        onValueChangeFinished = {
            drag.consumeSeekTarget(latestActive.value, latestDuration.value)?.let { latestOnSeekTo.value(it) }
        },
        enabled = enabled,
        activeTrackColor = colors.crimson,
        inactiveTrackColor = inactiveTrackColor,
        modifier = modifier.semantics { contentDescription = "播放进度" },
    )
}
