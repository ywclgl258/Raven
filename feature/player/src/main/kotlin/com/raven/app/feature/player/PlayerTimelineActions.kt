package com.raven.app.feature.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.ui.semantics.Role
import com.raven.app.core.designsystem.theme.ravenSpringPress
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.rememberRavenSkeletonVisible
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenTabularMediumTextStyle

@Composable
private fun PlayerTimelineModeActions(
    uiState: PlayerUiState,
    transport: PlayerControlsOverlayTransportActions,
) {
    val colors = LocalRavenColors.current

    PlayerMiniControlPill(
        text = uiState.activeSpeedLabel,
        highlighted = uiState.local.sessionUserSpeed != null || uiState.effectivePlaybackSpeed != 1.0f || uiState.local.isTemporarySpeedLocked,
        onClick = transport.onOpenSpeedSheet,
        actionLabel = "更改播放速度",
        modifier = Modifier.widthIn(max = 84.dp).testTag(PlayerTestTags.PLAYER_SPEED_PILL),
    )

    PlayerMiniControlPill(
        text = uiState.activeQualityLabel,
        highlighted = uiState.isOffline || uiState.isLocal,
        enabled = uiState.canChooseQuality,
        onClick = transport.onOpenQualitySheet,
        actionLabel = if (uiState.hasNativeSources) "更改线路与画质" else "更改画质",
        modifier = Modifier.widthIn(max = 96.dp).testTag(PlayerTestTags.PLAYER_BOTTOM_QUALITY_PILL),
    )

    RavenIconButton(
        onClick = transport.onToggleFullscreen,
        modifier = Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .testTag(PlayerTestTags.PLAYER_FULLSCREEN_BUTTON),
        contentDescription = if (uiState.local.isFullscreen) "退出全屏" else "全屏",
    ) {
        RavenMorphIcon(
            glyph = if (uiState.local.isFullscreen) {
                RavenMorphIcons.FullscreenExit
            } else {
                RavenMorphIcons.FullscreenEnter
            },
            contentDescription = null,
            tint = colors.inkPrimary,
            size = 24.dp,
            springPreset = MorphSpringPreset.SNAPPY,
        )
    }
}

@Composable
internal fun PlayerTimelineActions(
    uiState: PlayerUiState,
    transport: PlayerControlsOverlayTransportActions,
    showPlayButton: Boolean,
    durationMs: Long,
    displayedPositionMs: Long,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (showPlayButton) {
            PlayerPlayControl(uiState, compact = true, onClick = transport.onTogglePlayPause)
        }

        PlayerTimelineTime(
            displayedPositionMs, durationMs, transport,
            waitingForFrame = uiState.isBuffering && uiState.isVideoFrameReady && !uiState.playWhenReady,
            modifier = Modifier.weight(1f).padding(start = 6.dp),
        )

        if (uiState.loopRange.hasStart) {
            PlayerMiniControlPill(
                text = if (uiState.loopRange.isActive) "A-B" else "A",
                highlighted = true,
                onClick = transport.onOpenAbLoopSheet,
                actionLabel = "设置 A-B 循环",
                enabled = true,
            )
        }

        PlayerTimelineModeActions(uiState, transport)
    }
}

@Composable
private fun PlayerTimelineTime(
    positionMs: Long,
    durationMs: Long,
    transport: PlayerControlsOverlayTransportActions,
    waitingForFrame: Boolean,
    modifier: Modifier,
) {
    val elapsed = RavenFormatters.formatDurationMs(positionMs)
    val duration = if (durationMs > 0L) RavenFormatters.formatDurationMs(durationMs) else "--:--"
    val fullTime = "$elapsed / $duration"
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier, contentAlignment = Alignment.CenterStart) {
        val textWidth = measurer.measure(fullTime, style = RavenTabularMediumTextStyle, maxLines = 1).size.width
        val fits = textWidth <= constraints.maxWidth
        val density = LocalDensity.current
        val bookmark = durationMs > 0 && maxWidth >= 208.dp && textWidth + with(density) { 56.dp.roundToPx() } <= constraints.maxWidth
        val available = if (bookmark) maxWidth - 48.dp else maxWidth
        val showHint = durationMs > 0L && textWidth + with(density) { 24.dp.roundToPx() } <= with(density) { available.roundToPx() }
        val seek = if (durationMs > 0) Modifier.ravenSpringPress()
            .clickable(role = Role.Button, onClickLabel = "跳转到指定时间", onClick = transport.onOpenSeekTime) else Modifier
        Row(
            Modifier.widthIn(max = available).heightIn(min = 48.dp).testTag(PlayerTestTags.PLAYER_TIME_LABEL).then(seek),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = if (fits) fullTime else elapsed,
                style = RavenTabularMediumTextStyle,
                color = LocalRavenColors.current.inkPrimary,
                maxLines = 1,
                modifier = Modifier.clearAndSetSemantics { contentDescription = fullTime },
            )
            if (showHint) PlayerTimeHint(waitingForFrame)
        }
        if (bookmark) {
            RavenIconButton(
                icon = RavenIcons.Outlined.BookmarkAdd,
                contentDescription = "添加时间书签",
                onClick = transport.onAddBookmark,
                modifier = Modifier.align(Alignment.CenterEnd).testTag(PlayerTestTags.PLAYER_TIMELINE_BOOKMARK),
            )
        }
    }
}

@Composable
private fun PlayerTimeHint(waitingForFrame: Boolean) {
    val colors = LocalRavenColors.current
    if (waitingForFrame && rememberRavenSkeletonVisible()) {
        RavenCircularProgress(
            modifier = Modifier.testTag(PlayerTestTags.PLAYER_WAITING_FRAME).semantics { contentDescription = "正在加载当前画面" },
            color = colors.inkPrimary, trackColor = colors.inkSecondary.copy(alpha = 0.24f),
            strokeWidth = 2.dp, size = 16.dp,
        )
    } else {
        Icon(RavenIcons.Outlined.ExpandMore, null, Modifier.size(16.dp), colors.inkSecondary)
    }
}
