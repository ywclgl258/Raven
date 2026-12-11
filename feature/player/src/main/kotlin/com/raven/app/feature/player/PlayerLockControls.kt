package com.raven.app.feature.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCompactActionPill
import com.raven.app.core.designsystem.component.RavenCompactPillTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFrostedBox
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes

@Composable
internal fun BoxScope.PlayerLockedControls(
    uiState: PlayerUiState,
    unlockPillVisible: Boolean,
    onToggleLock: () -> Unit,
    activeError: String?,
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val motionReduced = LocalMotionReduced.current
    AnimatedVisibility(
        visible = unlockPillVisible,
        enter = RavenMotion.overlayFadeEnter(motionReduced),
        exit = RavenMotion.overlayFadeExit(motionReduced),
        modifier = Modifier
            .align(Alignment.CenterStart)
            .then(if (uiState.local.isFullscreen) Modifier.displayCutoutPadding() else Modifier)
            .padding(start = 16.dp),
    ) {
        RavenCompactActionPill(
            text = "解锁画面", onClick = onToggleLock, leadingIcon = RavenIcons.Outlined.LockOpen,
            modifier = Modifier.testTag(PlayerTestTags.PLAYER_UNLOCK_PILL),
            tone = RavenCompactPillTone.Overlay,
        )
    }
    // 锁屏时失败只表现为静止画面，给一个能解锁查看的最简提示。
    if (activeError != null) {
        RavenFrostedBox(
            shape = RavenShapes.PillShape,
            reduceTransparency = reduceTransparency,
            borderColor = colors.rimHighlight,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 28.dp),
        ) {
            Text(
                text = "播放出错 · 解锁查看",
                style = MaterialTheme.typography.labelMedium,
                color = colors.inkPrimary,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
    }
}
