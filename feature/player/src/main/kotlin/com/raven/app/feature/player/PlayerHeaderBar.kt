package com.raven.app.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.component.ravenSquashPress
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors

@Composable
internal fun RowScope.PlayerHeaderActions(
    uiState: PlayerUiState,
    supportsPip: Boolean,
    onOpenQueue: () -> Unit,
    onOpenSleepTimerSheet: () -> Unit,
    onToggleLock: () -> Unit,
    onRequestPip: () -> Unit,
    onOpenSettingsSheet: () -> Unit,
) {
    val colors = LocalRavenColors.current
    // P1-V6: Surface direct Queue/Episodes entry in top bar whenever a playback queue is active.
    uiState.queue?.let { queue ->
        PlayerMiniControlPill(
            text = "队列 ${queue.currentIndex + 1}/${queue.totalCount}",
            highlighted = true,
            leadingIcon = RavenIcons.AutoMirrored.QueueMusic,
            onClick = onOpenQueue,
            actionLabel = "打开播放队列",
            modifier = Modifier.testTag(PlayerTestTags.PLAYER_QUEUE_PILL),
        )
    }

    if (uiState.sleepTimer.isActive) {
        PlayerMiniControlPill(
            text = uiState.sleepTimer.formattedRemaining,
            highlighted = true,
            leadingIcon = RavenIcons.Filled.Bedtime,
            onClick = onOpenSleepTimerSheet,
            actionLabel = "设置睡眠定时",
            modifier = Modifier.testTag(PlayerTestTags.PLAYER_SLEEP_INDICATOR),
        )
    }

    RavenIconButton(
        onClick = onToggleLock,
        modifier = Modifier
            .ravenSquashPress()
            .testTag(PlayerTestTags.PLAYER_LOCK_BUTTON),
        contentDescription = "锁屏",
    ) {
        RavenMorphIcon(
            glyph = if (uiState.isLocked) RavenMorphIcons.LockClosed else RavenMorphIcons.LockOpen,
            contentDescription = null,
            tint = colors.inkPrimary,
            size = 20.dp,
            springPreset = MorphSpringPreset.SNAPPY,
        )
    }

    if (supportsPip) {
        RavenIconButton(
            onClick = onRequestPip,
            modifier = Modifier
                .ravenSquashPress()
                .testTag(PlayerTestTags.PLAYER_PIP_BUTTON),
            contentDescription = "画中画",
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.PictureInPictureAlt,
                contentDescription = null,
                tint = colors.inkPrimary,
                modifier = Modifier.size(20.dp),
            )
        }
    }

    RavenIconButton(
        onClick = onOpenSettingsSheet,
        modifier = Modifier
            .ravenSquashPress()
            .testTag(PlayerTestTags.PLAYER_MORE_BUTTON),
        contentDescription = "播放设置",
    ) {
        Icon(
            imageVector = RavenIcons.Outlined.Tune,
            contentDescription = null,
            tint = colors.inkPrimary,
            modifier = Modifier.size(21.dp),
        )
    }
}

@Composable
internal fun PlayerTopBar(
    uiState: PlayerUiState,
    supportsPip: Boolean,
    onBackClick: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenSleepTimerSheet: () -> Unit,
    onToggleLock: () -> Unit,
    onRequestPip: () -> Unit,
    onOpenSettingsSheet: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        colors.canvas.copy(alpha = 0.84f),
                        colors.canvas.copy(alpha = 0.36f),
                        Color.Transparent,
                    ),
                ),
            )
            .then(
                if (uiState.isFullscreen) {
                    Modifier
                        .displayCutoutPadding()
                        .statusBarsPadding()
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        RavenIconButton(
            onClick = onBackClick,
            modifier = Modifier.ravenSquashPress(),
            contentDescription = "返回",
        ) {
            Icon(
                imageVector = RavenIcons.AutoMirrored.ArrowBack,
                contentDescription = null,
                tint = colors.inkPrimary,
            )
        }

        // P1-V6: Removed redundant top-bar quality pill (kept in bottom bar) so title gets full room.
        Text(
            text = uiState.title.ifBlank { "视频播放" },
            style = MaterialTheme.typography.titleMedium,
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )

        PlayerHeaderActions(
            uiState, supportsPip, onOpenQueue, onOpenSleepTimerSheet, onToggleLock,
            onRequestPip, onOpenSettingsSheet,
        )
    }
}
