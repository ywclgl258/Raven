package com.raven.app.feature.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.component.ravenSquashPress
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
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
    // 2a. Top frosted header bar (slides cleanly from top edge)
    AnimatedVisibility(
        visible = showChrome,
        enter = if (motionReduced) {
            EnterTransition.None
        } else {
            fadeIn(tween(160, easing = RavenMotion.HarmonyDecelerationEasing)) +
                slideInVertically(tween(200, easing = RavenMotion.HarmonyDecelerationEasing)) { -it }
        },
        exit = if (motionReduced) {
            ExitTransition.None
        } else {
            fadeOut(tween(140, easing = RavenMotion.HarmonyDecelerationEasing)) +
                slideOutVertically(tween(170, easing = RavenMotion.HarmonyDecelerationEasing)) { -it }
        },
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
    // 2b. Center Play / Pause / Replay medallion
    AnimatedVisibility(
        visible = showChrome && waitingLabel == null && activeError == null,
        enter = if (motionReduced) {
            EnterTransition.None
        } else {
            fadeIn(tween(150, easing = RavenMotion.HarmonyDecelerationEasing)) +
                scaleIn(initialScale = 0.88f, animationSpec = tween(180, easing = RavenMotion.HarmonyDecelerationEasing))
        },
        exit = if (motionReduced) {
            ExitTransition.None
        } else {
            fadeOut(tween(130, easing = RavenMotion.HarmonyDecelerationEasing)) +
                scaleOut(targetScale = 0.88f, animationSpec = tween(150, easing = RavenMotion.HarmonyDecelerationEasing))
        },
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
                .clickable(role = Role.Button, onClick = onTogglePlayPause),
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
