package com.raven.app.feature.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenFrostedBox
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularTextStyle
import com.raven.app.core.designsystem.theme.ravenSpringPress

@Composable
internal fun BoxScope.PlayerTemporarySpeedOverlay(
    uiState: PlayerUiState,
    onUnlockTempSpeed: () -> Unit,
    showChrome: Boolean,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val reduceTransparency = LocalReduceTransparency.current
    val motionReduced = LocalMotionReduced.current
    // 3. Long-press temporary playback speed pill (supports upward-lock & click-to-cancel)
    AnimatedVisibility(
        visible = uiState.local.isTemporarySpeedActive,
        enter = if (motionReduced) {
            EnterTransition.None
        } else {
            RavenMotion.overlayFadeEnter(motionReduced) +
                scaleIn(initialScale = 0.92f, animationSpec = tween(RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing))
        },
        exit = RavenMotion.overlayFadeExit(motionReduced),
        modifier = Modifier
            .align(Alignment.TopCenter)
            .then(if (uiState.local.isFullscreen) Modifier.statusBarsPadding() else Modifier)
            .padding(top = if (showChrome) 64.dp else 14.dp, start = 16.dp, end = 16.dp),
    ) {
        val isLockedSpeed = uiState.local.isTemporarySpeedLocked
        val interactionSource = remember { MutableInteractionSource() }
        val indication = LocalIndication.current
        RavenFrostedBox(
            shape = RavenShapes.PillShape,
            reduceTransparency = reduceTransparency,
            borderColor = if (isLockedSpeed) colors.crimson.copy(alpha = 0.65f) else colors.rimHighlight,
            modifier = Modifier
                .then(
                    if (isLockedSpeed) {
                        Modifier
                            .ravenSpringPress(interactionSource = interactionSource)
                            .clickable(interactionSource = interactionSource, indication = indication, role = Role.Button) {
                                feedback.perform(RavenFeedbackEffect.TAP)
                                onUnlockTempSpeed()
                            }
                    } else {
                        Modifier
                    },
                )
                .testTag(PlayerTestTags.PLAYER_TEMP_SPEED_PILL),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = if (isLockedSpeed) RavenIcons.Filled.Lock else RavenIcons.Filled.FastForward,
                    contentDescription = null,
                    tint = colors.crimson,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = if (isLockedSpeed) {
                        "${formatSpeedLabel(uiState.local.temporarySpeedValue)} 已锁定"
                    } else {
                        formatSpeedLabel(uiState.local.temporarySpeedValue)
                    },
                    style = RavenTabularTextStyle.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.inkPrimary,
                    modifier = Modifier.clearAndSetSemantics {
                        contentDescription = if (isLockedSpeed) {
                            "临时倍速 ${formatSpeedLabel(uiState.local.temporarySpeedValue)} 已锁定，点按取消"
                        } else {
                            "临时倍速 ${formatSpeedLabel(uiState.local.temporarySpeedValue)}，上滑锁定，左右调档"
                        }
                    },
                )
            }
        }
    }
}
