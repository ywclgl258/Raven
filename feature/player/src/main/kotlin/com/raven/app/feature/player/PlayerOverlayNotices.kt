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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFrostedBox
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress

@Composable
internal fun BoxScope.PlayerNoticeOverlay(
    uiState: PlayerUiState,
    onDismissNotice: () -> Unit,
    showChrome: Boolean,
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val motionReduced = LocalMotionReduced.current
    // 4. Transient notice banner (dynamically clears top bar + statusBar insets)
    AnimatedVisibility(
        visible = !uiState.noticeMessage.isNullOrBlank() && !uiState.isTemporarySpeedActive,
        enter = if (motionReduced) EnterTransition.None else fadeIn(tween(150, easing = RavenMotion.HarmonyDecelerationEasing)),
        exit = if (motionReduced) ExitTransition.None else fadeOut(tween(140, easing = RavenMotion.HarmonyDecelerationEasing)),
        modifier = Modifier
            .align(Alignment.TopCenter)
            .then(if (uiState.isFullscreen) Modifier.statusBarsPadding() else Modifier)
            .padding(top = if (showChrome) 64.dp else 14.dp, start = 20.dp, end = 20.dp),
    ) {
        val notice = uiState.noticeMessage.orEmpty()
        RavenFrostedBox(
            shape = RavenShapes.PillShape,
            reduceTransparency = reduceTransparency,
            borderColor = colors.hairline,
            modifier = Modifier
                .clickable(onClick = onDismissNotice)
                .testTag(PlayerTestTags.PLAYER_NOTICE_BANNER),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = notice,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun BoxScope.PlayerCastOverlay(
    uiState: PlayerUiState,
    onStopCast: () -> Unit,
    activeError: String?,
    showChrome: Boolean,
) {
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val motionReduced = LocalMotionReduced.current
    // 4b. Active LAN Cast viewport status pill (P2-V3)
    val castDevice = uiState.activeCastDevice
    AnimatedVisibility(
        visible = castDevice != null && activeError == null,
        enter = if (motionReduced) EnterTransition.None else fadeIn(tween(150, easing = RavenMotion.HarmonyDecelerationEasing)),
        exit = if (motionReduced) ExitTransition.None else fadeOut(tween(130, easing = RavenMotion.HarmonyDecelerationEasing)),
        modifier = Modifier
            .align(Alignment.TopCenter)
            .then(if (uiState.isFullscreen) Modifier.statusBarsPadding() else Modifier)
            .padding(top = if (showChrome) 66.dp else 18.dp, start = 20.dp, end = 20.dp),
    ) {
        if (castDevice != null) {
            RavenFrostedBox(
                shape = RavenShapes.PillShape,
                reduceTransparency = reduceTransparency,
                borderColor = colors.crimson.copy(alpha = 0.55f),
            ) {
                Row(
                    modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = RavenIcons.Filled.CastConnected,
                        contentDescription = null,
                        tint = colors.crimson,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = "正在投屏至 ${castDevice.friendlyName}",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Text(
                        text = "断开",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.crimson,
                        modifier = Modifier
                            .clip(RavenShapes.PillShape)
                            .ravenSpringPress(interactionSource = interactionSource)
                            .clickable(interactionSource = interactionSource, indication = LocalIndication.current, role = Role.Button) {
                                feedback.perform(RavenFeedbackEffect.TAP)
                                onStopCast()
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}
