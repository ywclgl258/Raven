package com.raven.app.feature.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.component.ravenSquashPress
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenFrostedBox
import com.raven.app.core.designsystem.theme.RavenMotion

@Composable
internal fun BoxScope.PlayerHeaderOverlay(
    uiState: PlayerUiState,
    onBackClick: () -> Unit,
    onToggleLock: () -> Unit,
    onRequestPip: () -> Unit,
    onOpenSleepTimerSheet: () -> Unit,
    onOpenSettingsSheet: () -> Unit,
    onOpenQueue: () -> Unit,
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
            onOpenQueue = onOpenQueue,
            onOpenSleepTimerSheet = onOpenSleepTimerSheet,
            onToggleLock = onToggleLock,
            onRequestPip = onRequestPip,
            onOpenSettingsSheet = onOpenSettingsSheet,
        )
    }
}

@Composable
internal fun BoxScope.PlayerPlayButtonOverlay(
    uiState: PlayerUiState,
    onTogglePlayPause: () -> Unit,
    activeError: String?,
    waitingLabel: String?,
    showChrome: Boolean,
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val motionReduced = LocalMotionReduced.current
    AnimatedVisibility(
        visible = showChrome && waitingLabel == null && activeError == null,
        enter = RavenMotion.mediaChromeEnter(motionReduced),
        exit = RavenMotion.mediaChromeExit(motionReduced),
        modifier = Modifier.align(Alignment.Center),
    ) {
        RavenFrostedBox(
            shape = CircleShape,
            reduceTransparency = reduceTransparency,
            borderColor = colors.rimHighlight,
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(58.dp)
                .ravenSquashPress()
                .clickable(role = Role.Button, onClick = onTogglePlayPause)
                .playerPlayButtonRim(reduceTransparency, colors),
        ) {
            RavenMorphIcon(
                glyph = when {
                    uiState.isEnded -> RavenMorphIcons.Replay
                    uiState.isPlaying -> RavenMorphIcons.Pause
                    else -> RavenMorphIcons.Play
                },
                contentDescription = if (uiState.isPlaying && !uiState.isEnded) "暂停" else "播放",
                tint = colors.inkPrimary,
                size = 30.dp,
                strokeWidth = 2.2.dp,
                springPreset = MorphSpringPreset.SNAPPY,
            )
        }
    }
}

private fun Modifier.playerPlayButtonRim(
    reduceTransparency: Boolean,
    colors: RavenExtendedColors,
): Modifier {
    if (reduceTransparency) return this
    return drawWithCache {
        val rimWidth = 1.dp.toPx()
        val rim = Brush.linearGradient(
            0f to colors.hairline,
            0.57f to colors.accentGlow,
            0.82f to colors.crimson.copy(alpha = 0.72f),
            1f to colors.accentGlow,
            start = Offset(size.width, 0f),
            end = Offset(0f, size.height),
        )
        onDrawWithContent {
            drawContent()
            drawCircle(rim, radius = size.minDimension / 2f - rimWidth, style = Stroke(rimWidth))
        }
    }
}
