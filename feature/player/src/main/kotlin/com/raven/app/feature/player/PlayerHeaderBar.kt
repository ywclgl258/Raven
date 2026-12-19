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
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.RavenMediaHudGlass
import com.raven.app.core.designsystem.theme.RavenShapes

@Composable
internal fun RowScope.PlayerHeaderActions(
    uiState: PlayerUiState,
    supportsPip: Boolean,
    onToggleLock: () -> Unit,
    onRequestPip: () -> Unit,
    onOpenSettingsSheet: () -> Unit,
    onCycleOrientationLock: () -> Unit,
) {
    val colors = LocalRavenColors.current
    RavenIconButton(
        onClick = onCycleOrientationLock,
        modifier = Modifier.testTag(PlayerTestTags.PLAYER_ORIENTATION_BUTTON),
        contentDescription = "屏幕方向：${uiState.local.orientationLock.label}（点击切换）",
    ) {
        Icon(
            imageVector = PlayerOrientationGlyphs.getValue(uiState.local.orientationLock),
            contentDescription = null,
            tint = if (uiState.local.orientationLock == PlayerOrientationLock.AUTO) {
                colors.inkPrimary
            } else {
                colors.crimson
            },
            modifier = Modifier.size(22.dp),
        )
    }

    RavenIconButton(
        onClick = onToggleLock,
        modifier = Modifier.testTag(PlayerTestTags.PLAYER_LOCK_BUTTON),
        contentDescription = "锁屏",
    ) {
        RavenMorphIcon(
            glyph = if (uiState.local.isLocked) RavenMorphIcons.LockClosed else RavenMorphIcons.LockOpen,
            contentDescription = null,
            tint = colors.inkPrimary,
            size = 22.dp,
            springPreset = MorphSpringPreset.SNAPPY,
        )
    }

    if (supportsPip) {
        RavenIconButton(
            onClick = onRequestPip,
            modifier = Modifier.testTag(PlayerTestTags.PLAYER_PIP_BUTTON),
            contentDescription = "画中画",
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.PictureInPictureAlt,
                contentDescription = null,
                tint = colors.inkPrimary,
                modifier = Modifier.size(22.dp),
            )
        }
    }

    RavenIconButton(
        onClick = onOpenSettingsSheet,
        modifier = Modifier.testTag(PlayerTestTags.PLAYER_MORE_BUTTON),
        contentDescription = "播放设置",
    ) {
        Icon(
            imageVector = RavenIcons.Outlined.Tune,
            contentDescription = null,
            tint = colors.inkPrimary,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
internal fun PlayerTopBar(
    uiState: PlayerUiState,
    supportsPip: Boolean,
    onBackClick: () -> Unit,
    onToggleLock: () -> Unit,
    onRequestPip: () -> Unit,
    onOpenSettingsSheet: () -> Unit,
    onCycleOrientationLock: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(colors.canvas.copy(alpha = 0.84f), colors.canvas.copy(alpha = 0.36f), Color.Transparent),
                ),
            )
            .then(if (uiState.local.isFullscreen) Modifier.displayCutoutPadding().statusBarsPadding() else Modifier)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        RavenIconButton(
            onClick = onBackClick,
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

        RavenMediaHudGlass(
            tier = RavenMaterialTier.ULTRA_THIN,
            shape = RavenShapes.PillShape,
            borderWidth = 0.75.dp,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.padding(horizontal = 2.dp),
            ) {
                PlayerHeaderActions(
                    uiState, supportsPip, onToggleLock,
                    onRequestPip, onOpenSettingsSheet, onCycleOrientationLock,
                )
            }
        }
    }
}

private val PlayerOrientationGlyphs = mapOf(
    PlayerOrientationLock.AUTO to RavenIcons.Outlined.AutoMode,
    PlayerOrientationLock.PORTRAIT to RavenIcons.Outlined.ScreenLockPortrait,
    PlayerOrientationLock.LANDSCAPE to RavenIcons.Outlined.AspectRatio,
)
