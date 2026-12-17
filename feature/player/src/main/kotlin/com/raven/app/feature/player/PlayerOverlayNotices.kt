package com.raven.app.feature.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCompactActionPill
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFrostedBox
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes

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
        visible = !uiState.noticeMessage.isNullOrBlank() && !uiState.local.isTemporarySpeedActive,
        enter = RavenMotion.overlayFadeEnter(motionReduced),
        exit = RavenMotion.overlayFadeExit(motionReduced),
        modifier = Modifier
            .align(Alignment.TopCenter)
            .then(if (uiState.local.isFullscreen) Modifier.statusBarsPadding() else Modifier)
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
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val motionReduced = LocalMotionReduced.current
    // 4b. Active LAN Cast viewport status pill (P2-V3)
    val castDevice = uiState.local.activeCastDevice
    AnimatedVisibility(
        visible = castDevice != null && activeError == null,
        enter = RavenMotion.overlayFadeEnter(motionReduced),
        exit = RavenMotion.overlayFadeExit(motionReduced),
        modifier = Modifier
            .align(Alignment.TopCenter)
            .then(if (uiState.local.isFullscreen) Modifier.statusBarsPadding() else Modifier)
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
                    RavenCompactActionPill(text = "断开", onClick = onStopCast)
                }
            }
        }
    }
}

@Composable
internal fun BoxScope.PlayerDowngradePromptOverlay(
    uiState: PlayerUiState,
    onConfirmDowngrade: () -> Unit,
    onDismissDowngrade: () -> Unit,
    activeError: String?,
    showChrome: Boolean,
    timelineHeight: Dp,
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val motionReduced = LocalMotionReduced.current
    val prompt = uiState.activeDowngradePrompt
    AnimatedVisibility(
        visible = prompt != null && activeError == null && !uiState.showQueueNextOverlay && !uiState.local.isTemporarySpeedActive,
        enter = RavenMotion.overlayFadeEnter(motionReduced),
        exit = RavenMotion.overlayFadeExit(motionReduced),
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .then(if (uiState.local.isFullscreen && !showChrome) Modifier.displayCutoutPadding().navigationBarsPadding() else Modifier)
            .padding(start = 14.dp, end = 14.dp, bottom = if (showChrome) timelineHeight + 8.dp else 14.dp),
    ) {
        if (prompt != null) {
            RavenFrostedBox(
                shape = RavenShapes.PillShape,
                reduceTransparency = reduceTransparency,
                borderColor = colors.rimHighlight,
                modifier = Modifier.testTag(PlayerTestTags.PLAYER_DOWNGRADE_PROMPT_PILL),
            ) {
                Row(
                    modifier = Modifier.padding(start = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = RavenIcons.Outlined.NetworkCheck,
                        contentDescription = null,
                        tint = colors.crimson,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = prompt.reasonLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    RavenCompactActionPill(
                        text = "降至 ${prompt.targetQualityLabel}",
                        emphasized = true,
                        onClick = onConfirmDowngrade,
                        modifier = Modifier.testTag(PlayerTestTags.PLAYER_DOWNGRADE_CONFIRM_BUTTON),
                    )
                    RavenIconButton(
                        onClick = onDismissDowngrade,
                        contentDescription = "保持当前清晰度",
                        modifier = Modifier.testTag(PlayerTestTags.PLAYER_DOWNGRADE_DISMISS_BUTTON),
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
