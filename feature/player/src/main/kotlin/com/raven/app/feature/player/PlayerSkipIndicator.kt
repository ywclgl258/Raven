package com.raven.app.feature.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFrostedBox
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularTextStyle

@Composable
internal fun BoxScope.PlayerSkipOverlay(
    uiState: PlayerUiState,
    onExecuteSkipPrompt: () -> Unit,
    onDismissSkipPrompt: () -> Unit,
    activeError: String?,
    showChrome: Boolean,
    timelineHeight: Dp,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val reduceTransparency = LocalReduceTransparency.current
    val motionReduced = LocalMotionReduced.current
    // 4c. Local offline Intro / Outro Skip Prompt pill (bottom-end frosted capsule, Phase 4)
    val skipPrompt = uiState.activeSkipPrompt
    AnimatedVisibility(
        visible = skipPrompt != null && activeError == null && !uiState.showQueueNextOverlay,
        enter = if (motionReduced) EnterTransition.None else fadeIn(tween(160, easing = RavenMotion.HarmonyDecelerationEasing)),
        exit = if (motionReduced) ExitTransition.None else fadeOut(tween(140, easing = RavenMotion.HarmonyDecelerationEasing)),
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .then(if (uiState.isFullscreen && !showChrome) Modifier.displayCutoutPadding().navigationBarsPadding() else Modifier)
            .padding(end = 14.dp, bottom = if (showChrome) timelineHeight + 8.dp else 18.dp),
    ) {
        if (skipPrompt != null) {
            RavenFrostedBox(
                shape = RavenShapes.PillShape,
                reduceTransparency = reduceTransparency,
                borderColor = colors.rimHighlight,
                modifier = Modifier.testTag(PlayerTestTags.PLAYER_SKIP_PROMPT_PILL),
            ) {
                Row(
                    modifier = Modifier.padding(start = 14.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                            .ravenSpringPress(interactionSource = interactionSource)
                        .clickable(interactionSource = interactionSource, indication = LocalIndication.current, role = Role.Button) {
                            feedback.perform(RavenFeedbackEffect.TAP)
                            onExecuteSkipPrompt()
                        },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = RavenIcons.Filled.SkipNext,
                            contentDescription = null,
                            tint = colors.crimson,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = skipPrompt.label,
                            style = RavenTabularTextStyle.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.inkPrimary,
                        )
                    }
                    RavenIconButton(
                        onClick = onDismissSkipPrompt,
                        contentDescription = "忽略跳过提示",
                    ) {
                        Icon(
                            imageVector = RavenIcons.Outlined.Close,
                            contentDescription = null,
                            tint = colors.inkSecondary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
    }
}
