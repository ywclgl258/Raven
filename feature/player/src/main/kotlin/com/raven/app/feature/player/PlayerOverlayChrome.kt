package com.raven.app.feature.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.component.ravenSquashPress
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMediaHudGlass
import com.raven.app.core.designsystem.theme.RavenMotion

@Composable
internal fun BoxScope.PlayerHeaderOverlay(
    uiState: PlayerUiState,
    onBackClick: () -> Unit,
    onToggleLock: () -> Unit,
    onRequestPip: () -> Unit,
    onOpenSettingsSheet: () -> Unit,
    onCycleOrientationLock: () -> Unit,
    showChrome: Boolean,
    supportsPip: Boolean,
) {
    val motionReduced = LocalMotionReduced.current
    AnimatedVisibility(
        visible = showChrome,
        enter = RavenMotion.mediaChromeEnter(motionReduced),
        exit = RavenMotion.mediaChromeExit(motionReduced),
        modifier = Modifier.align(Alignment.TopCenter),
    ) {
        PlayerTopBar(
            uiState = uiState,
            supportsPip = supportsPip,
            onBackClick = onBackClick,
            onToggleLock = onToggleLock,
            onRequestPip = onRequestPip,
            onOpenSettingsSheet = onOpenSettingsSheet,
            onCycleOrientationLock = onCycleOrientationLock,
        )
    }
}

@Composable
internal fun BoxScope.PlayerTransportOverlay(
    uiState: PlayerUiState,
    transport: PlayerControlsOverlayTransportActions,
    compact: Boolean,
    visible: Boolean,
) {
    val reduced = LocalMotionReduced.current
    val appear = if (reduced) EnterTransition.None else scaleIn(
        initialScale = 0.92f,
        animationSpec = tween(RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.FluidEaseOut),
    )
    AnimatedVisibility(
        visible = visible,
        enter = RavenMotion.mediaChromeEnter(reduced) + appear,
        exit = RavenMotion.mediaChromeExit(reduced),
        modifier = Modifier.align(Alignment.Center).padding(bottom = if (compact) 40.dp else 16.dp),
    ) {
        val step = uiState.playbackPreferences.seekStepSeconds.coerceIn(1, 120)
        val seekable = uiState.effectiveDurationMs > 0 && !uiState.isEnded
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compact) 20.dp else 32.dp),
        ) {
            if (seekable) StepControl(false, step, transport.onSeekByStep)
            PlayerPlayControl(uiState, compact, transport.onTogglePlayPause)
            if (seekable) StepControl(true, step, transport.onSeekByStep)
        }
    }
}

@Composable
private fun TransportButton(
    tag: String,
    label: String,
    size: Dp,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    RavenMediaHudGlass(
        shape = CircleShape,
        brightBackdrop = true,
        refractionCornerRadius = size / 2,
        modifier = Modifier.size(size).testTag(tag).ravenSquashPress()
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick),
    ) {
        content()
    }
}

internal fun PlayerUiState.playbackAction() = when {
    isEnded -> RavenMorphIcons.Replay to "重新播放"
    showPauseAction -> RavenMorphIcons.Pause to "暂停"
    else -> RavenMorphIcons.Play to "播放"
}

@Composable
internal fun PlayerPlayControl(uiState: PlayerUiState, compact: Boolean, onClick: () -> Unit) {
    val (glyph, label) = uiState.playbackAction()
    val size = if (compact) 48.dp else 64.dp
    TransportButton(PlayerTestTags.PLAYER_PLAY_PAUSE, label, size, onClick) {
        Box(Modifier.size(size), contentAlignment = Alignment.Center) {
            if (uiState.bufferingPlayback) RavenCircularProgress(size = size - 4.dp, strokeWidth = 2.dp)
            RavenMorphIcon(
                glyph = glyph,
                contentDescription = label,
                tint = LocalRavenColors.current.inkPrimary,
                size = if (compact) 24.dp else 32.dp,
                strokeWidth = 2.2.dp,
                springPreset = MorphSpringPreset.SNAPPY,
            )
        }
    }
}

@Composable
private fun StepControl(forward: Boolean, seconds: Int, seek: (Boolean) -> Unit) {
    val label = if (forward) "快进 ${seconds} 秒" else "快退 ${seconds} 秒"
    val tag = if (forward) PlayerTestTags.PLAYER_SEEK_FORWARD else PlayerTestTags.PLAYER_SEEK_BACK
    val ink = LocalRavenColors.current.inkPrimary
    TransportButton(tag, label, 48.dp, { seek(forward) }) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = if (forward) RavenIcons.Filled.FastForward else RavenIcons.Filled.FastRewind,
                contentDescription = label,
                modifier = Modifier.size(20.dp),
                tint = ink,
            )
            if (LocalDensity.current.fontScale <= 1.35f) {
                Text("${seconds}s", Modifier.clearAndSetSemantics {}, color = ink, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
