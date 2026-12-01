package com.raven.app.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenSlider
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular

@Composable
internal fun AudioInlineErrorBanner(
    message: String,
    onRetry: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RavenShapes.ControlShape)
            .background(colors.crimson.copy(alpha = 0.12f))
            .border(0.5.dp, colors.crimson.copy(alpha = 0.35f), RavenShapes.ControlShape)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.labelSmall,
            color = colors.crimson,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "重试",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = colors.inkPrimary,
            modifier = Modifier
                .clip(RavenShapes.PillShape)
                .background(colors.crimsonFill)
                .clickable(role = Role.Button) { onRetry() }
                .padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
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

    RavenSlider(
        value = when {
            dragging -> dragPosition
            durationMs > 0L && active -> (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        },
        onValueChange = {
            dragging = true
            dragPosition = it
        },
        onValueChangeFinished = {
            if (durationMs > 0L && active) {
                onSeekTo((dragPosition * durationMs).toLong())
            }
            dragging = false
        },
        enabled = active && durationMs > 0L,
        activeTrackColor = colors.crimson,
        inactiveTrackColor = colors.surface2,
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = "播放进度" },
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
