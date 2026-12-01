package com.raven.app.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularTextStyle
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.model.TimeBookmark
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun TabletopTimeHeading(uiState: PlayerUiState, durationMs: Long, displayedPosMs: Long) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = uiState.title.ifBlank { "视频播放" },
            style = MaterialTheme.typography.titleMedium,
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "${RavenFormatters.formatDurationMs(displayedPosMs)} / " +
                if (durationMs > 0L) RavenFormatters.formatDurationMs(durationMs) else "--:--",
            style = RavenTabularTextStyle.copy(fontWeight = FontWeight.Medium),
            color = colors.inkSecondary,
        )
    }
}

/**
 * Lower-half interactive deck rendered when a foldable device enters horizontal Tabletop posture
 * (`currentWindowAdaptiveInfo().windowPosture.isTabletop`). Video stays unobstructed in the upper
 * half while scrubber, transport, skip-intro, queue, and bookmarks sit comfortably below the hinge.
 */
@Composable
internal fun PlayerTabletopControlDeck(
    uiState: PlayerUiState,
    progressStateFlow: StateFlow<PlayerProgressSnapshot>,
    onTogglePlayPause: () -> Unit,
    onSeekByStep: (Boolean) -> Unit,
    onScrubStart: () -> Unit,
    onScrubPositionChange: (Long) -> Unit,
    onScrubCommit: (Long) -> Unit,
    onScrubCancel: () -> Unit,
    onOpenSpeedSheet: () -> Unit,
    onOpenQualitySheet: () -> Unit,
    onOpenSettingsSheet: () -> Unit,
    onOpenQueueSheet: () -> Unit,
    onOpenAddBookmark: () -> Unit,
    onJumpBookmark: (TimeBookmark) -> Unit,
    onExecuteSkipPrompt: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val liveProgress by progressStateFlow.collectAsStateWithLifecycle()
    val durationMs = maxOf(uiState.effectiveDurationMs, liveProgress.durationMs)
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPosMs by remember { mutableLongStateOf(0L) }
    val displayedPosMs = if (isScrubbing) scrubPosMs else liveProgress.positionMs

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        TabletopTimeHeading(uiState, durationMs, displayedPosMs)

        PlayerAbScrubber(
            positionMs = displayedPosMs,
            bufferedPositionMs = liveProgress.bufferedPositionMs,
            durationMs = durationMs,
            loopRange = uiState.loopRange,
            isScrubbing = isScrubbing,
            onScrubStart = { targetMs ->
                isScrubbing = true
                scrubPosMs = targetMs
                onScrubStart()
                onScrubPositionChange(targetMs)
            },
            onScrubMove = { targetMs ->
                scrubPosMs = targetMs
                onScrubPositionChange(targetMs)
            },
            onScrubEnd = { targetMs ->
                isScrubbing = false
                onScrubCommit(targetMs)
            },
            onScrubCancel = {
                isScrubbing = false
                onScrubCancel()
            },
            timeBookmarks = uiState.timeBookmarks,
            skipRule = uiState.activeSkipRule,
            modifier = Modifier.fillMaxWidth(),
        )

        // Centered tactile transport controls
        TabletopTransportRow(uiState, onTogglePlayPause, onSeekByStep)

        // Quick action pills
        TabletopActions(
            uiState, onOpenSpeedSheet, onOpenQualitySheet, onOpenSettingsSheet,
            onOpenQueueSheet, onOpenAddBookmark, onExecuteSkipPrompt,
        )

        TabletopBookmarks(uiState, onJumpBookmark)
    }
}

@Composable
internal fun TabletopActionChip(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    highlighted: Boolean = false,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier
            .heightIn(min = 40.dp)
            .clip(RavenShapes.PillShape)
            .background(if (highlighted) colors.crimson.copy(alpha = 0.16f) else colors.surface1)
            .border(
                width = 0.5.dp,
                color = if (highlighted) colors.crimson.copy(alpha = 0.45f) else colors.hairline,
                shape = RavenShapes.PillShape,
            )
            .ravenSpringPress()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (highlighted) colors.crimson else colors.inkPrimary,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (highlighted) colors.crimson else colors.inkPrimary,
            maxLines = 1,
        )
    }
}
