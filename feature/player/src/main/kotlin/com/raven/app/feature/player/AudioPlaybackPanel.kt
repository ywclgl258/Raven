package com.raven.app.feature.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.RavenDuration
import com.raven.app.core.designsystem.theme.RavenFrostedBox
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.RavenShapes

/** Bottom padding reserved for content scrolling behind the floating playback panel. */
internal val AUDIO_PLAYBACK_PANEL_CLEARANCE = 110.dp

/**
 * 极简悬浮播放条：折叠态仅展示「播放/暂停 + 进度 + 下一轨 + 展开」；
 * 展开态切换为标题状态栏 + 字幕 + 完整进度/传输键/工具胶囊，避免双播放键重复。
 */
@Composable
internal fun AudioPlaybackPanel(
    ui: AudioWorkUiState,
    onPrimaryPlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSeekBy: (Long) -> Unit,
    onPrevTrack: () -> Unit,
    onNextTrack: () -> Unit,
    onCycleRepeatMode: () -> Unit,
    onToggleShuffle: () -> Unit,
    onOpenSpeedSheet: () -> Unit,
    onOpenSleepTimerSheet: () -> Unit,
    onOpenPlaylist: () -> Unit,
    onRetryPlayback: () -> Unit,
    modifier: Modifier = Modifier,
    footer: (@Composable () -> Unit)? = null,
) {
    val panel = resolveAudioPanelState(ui)
    val motionReduced = LocalMotionReduced.current
    var expanded by rememberSaveable { mutableStateOf(false) }

    RavenFrostedBox(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp)
            .shadow(
                elevation = 12.dp,
                shape = RavenShapes.ButtonShape,
                ambientColor = Color.Black.copy(alpha = 0.35f),
                spotColor = Color.Black.copy(alpha = 0.40f),
            ),
        shape = RavenShapes.ButtonShape,
        tier = RavenMaterialTier.THICK,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            if (panel.errorText != null) {
                AudioInlineErrorBanner(message = panel.errorText, onRetry = onRetryPlayback)
                Spacer(modifier = Modifier.height(6.dp))
            }
            AnimatedContent(
                targetState = expanded,
                transitionSpec = {
                    val enter = if (motionReduced) fadeIn(tween(0)) else fadeIn(tween(RavenDuration.State))
                    val exit = if (motionReduced) fadeOut(tween(0)) else fadeOut(tween(RavenDuration.MicroFast))
                    (enter togetherWith exit).using(SizeTransform(clip = false))
                },
                label = "audioPlaybackPanelMode",
            ) { isExpanded ->
                if (isExpanded) {
                    AudioExpandedControls(
                        ui, panel,
                        onCollapse = { expanded = false },
                        onPrimaryPlayPause, onSeekTo, onSeekBy, onPrevTrack, onNextTrack,
                        onCycleRepeatMode, onToggleShuffle, onOpenSpeedSheet, onOpenSleepTimerSheet,
                        onOpenPlaylist, footer,
                    )
                } else {
                    AudioCompactControlRow(panel, onPrimaryPlayPause, onSeekTo, onNextTrack) {
                        expanded = true
                    }
                }
            }
        }
    }
}
