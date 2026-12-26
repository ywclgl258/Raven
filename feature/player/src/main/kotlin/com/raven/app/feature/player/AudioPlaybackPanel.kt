package com.raven.app.feature.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenDuration
import com.raven.app.core.designsystem.theme.RavenFrostedBox
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.media.playback.AudioRepeatMode
import kotlinx.coroutines.flow.StateFlow

/** Callbacks shared by the audio panel and expanded controls. */
internal class AudioPanelActions(
    val onPrimaryPlayPause: () -> Unit,
    val onSeekTo: (Long) -> Unit,
    val onSeekBy: (Long) -> Unit,
    val onPrevTrack: () -> Unit,
    val onNextTrack: () -> Unit,
    val onCycleRepeatMode: () -> Unit,
    val onToggleShuffle: () -> Unit,
    val onOpenSpeedSheet: () -> Unit,
    val onOpenSleepTimerSheet: () -> Unit,
    val onOpenPlaylist: () -> Unit,
    val onRetryPlayback: () -> Unit,
)

/** 展开态控件：折叠回调单独传入，其余动作与状态来自 [actions] / [panel] / [ui]。 */
private class AudioExpandedActions(
    val onCollapse: () -> Unit,
    val panel: AudioPanelActions,
)

/**
 * 极简悬浮播放条：折叠态仅展示「播放/暂停 + 进度 + 下一轨 + 展开」；
 * 展开态切换为标题状态栏 + 字幕 + 完整进度/传输键/工具胶囊，避免双播放键重复。
 */
@Composable
internal fun AudioPlaybackPanel(
    ui: AudioWorkUiState,
    playbackProgress: StateFlow<AudioProgressSnapshot>,
    actions: AudioPanelActions,
    modifier: Modifier = Modifier,
    footer: (@Composable () -> Unit)? = null,
) {
    val panel = resolveAudioPanelState(ui)
    val colors = LocalRavenColors.current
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
                ambientColor = colors.canvas.copy(alpha = 0.35f),
                spotColor = colors.canvas.copy(alpha = 0.40f),
            ),
        shape = RavenShapes.ButtonShape,
        tier = RavenMaterialTier.THICK,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            if (panel.errorText != null) {
                AudioInlineErrorBanner(message = panel.errorText, onRetry = actions.onRetryPlayback)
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
                        ui = ui,
                        panel = panel,
                        playbackProgress = playbackProgress,
                        actions = AudioExpandedActions(
                            onCollapse = { expanded = false },
                            panel = actions,
                        ),
                        footer = footer,
                    )
                } else {
                    AudioCompactControlRow(panel, playbackProgress, actions) { expanded = true }
                }
            }
        }
    }
}

private data class AudioPanelDerivedState(
    val active: Boolean,
    val isPlaying: Boolean,
    val isBuffering: Boolean,
    val isEnded: Boolean,
    val hasStreams: Boolean,
    val errorText: String?,
    val statusLine: String?,
    val canSeekBack: Boolean,
    val canSeekForward: Boolean,
    val canPrev: Boolean,
    val canNext: Boolean,
    val trackCount: Int,
)

private fun resolveAudioPanelState(ui: AudioWorkUiState): AudioPanelDerivedState {
    val playback = ui.playback
    val active = playback != null && ui.isLoadedWorkActive
    val tracks = ui.tracks
    val previewIndex = ui.previewTrackIndex
    val currentTrack = tracks.getOrNull(previewIndex)
    val durationMs = if (active) playback.durationMs else 0L
    val statusLine = currentTrack?.let { track ->
        val statusPrefix = when {
            active && playback.isBuffering -> "缓冲中 · "
            active -> ""
            ui.savedResume != null -> "上次听到 · "
            else -> ""
        }
        "$statusPrefix${previewIndex + 1}/${tracks.size} · ${track.title}"
    }
    val isEnded = active && playback.isEnded
    val repeatAll = ui.repeatMode == AudioRepeatMode.REPEAT_ALL
    return AudioPanelDerivedState(
        active = active,
        isPlaying = active && playback.isPlaying,
        isBuffering = active && playback.isBuffering,
        isEnded = isEnded,
        hasStreams = tracks.isNotEmpty(),
        errorText = if (active) playback.errorMessage else ui.loadError,
        statusLine = statusLine,
        canSeekBack = active && (durationMs > 0L || !playback.isBuffering),
        canSeekForward = active && durationMs > 0L,
        canPrev = active && tracks.size > 1 && (previewIndex > 0 || repeatAll),
        canNext = tracks.size > 1 && (!active || previewIndex < tracks.lastIndex || repeatAll),
        trackCount = tracks.size,
    )
}

@Composable
private fun AudioExpandedControls(
    ui: AudioWorkUiState,
    panel: AudioPanelDerivedState,
    playbackProgress: StateFlow<AudioProgressSnapshot>,
    actions: AudioExpandedActions,
    footer: (@Composable () -> Unit)?,
) {
    val panelActions = actions.panel
    Column(modifier = Modifier.fillMaxWidth()) {
        AudioExpandedHeaderRow(ui = ui, panel = panel, onCollapse = actions.onCollapse)
        AudioTrackSubtitles(ui, playbackProgress)
        AudioLiveProgressBar(
            active = panel.active,
            playbackProgress = playbackProgress,
            onSeekTo = panelActions.onSeekTo,
        )
        Spacer(modifier = Modifier.height(6.dp))
        AudioTransportRow(
            active = panel.active, isPlaying = panel.isPlaying, isBuffering = panel.isBuffering,
            isEnded = panel.isEnded, hasStreams = panel.hasStreams,
            capabilities = AudioTransportCapabilities(
                canSeekBack = panel.canSeekBack, canSeekForward = panel.canSeekForward,
                multiTrack = panel.trackCount > 1, canPrev = panel.canPrev, canNext = panel.canNext,
            ),
            seekStepMs = ui.audioSeekStepSeconds * 1_000L,
            onPrimaryPlayPause = panelActions.onPrimaryPlayPause, onSeekBy = panelActions.onSeekBy,
            onPrev = panelActions.onPrevTrack, onNext = panelActions.onNextTrack,
        )
        Spacer(modifier = Modifier.height(8.dp))
        val liveSleepTimerFlow = LocalAudioSleepTimerState.current
        val liveSleepTimer = if (liveSleepTimerFlow != null) {
            liveSleepTimerFlow.collectAsStateWithLifecycle().value
        } else {
            ui.sleepTimer
        }
        AudioPanelFooterRow(
            repeatMode = ui.repeatMode, shuffleMode = ui.shuffleMode,
            speed = ui.effectiveSpeed, sleepTimer = liveSleepTimer, trackCount = panel.trackCount,
            onCycleRepeatMode = panelActions.onCycleRepeatMode, onToggleShuffle = panelActions.onToggleShuffle,
            onOpenSpeedSheet = panelActions.onOpenSpeedSheet,
            onOpenSleepTimerSheet = panelActions.onOpenSleepTimerSheet,
            onOpenPlaylist = panelActions.onOpenPlaylist,
        )
        footer?.invoke()
    }
}

@Composable
private fun AudioExpandedHeaderRow(
    ui: AudioWorkUiState,
    panel: AudioPanelDerivedState,
    onCollapse: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (panel.statusLine != null) {
                Text(
                    text = panel.statusLine,
                    style = MaterialTheme.typography.titleSmall.tabular(),
                    fontWeight = FontWeight.SemiBold,
                    color = if (panel.active) colors.inkPrimary else colors.inkSecondary,
                    maxLines = 2,
                )
            }
            if (ui.hasOtherActiveAudio) {
                Text(
                    text = "其他作品正在后台播放",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        RavenIconButton(
            onClick = onCollapse,
            contentDescription = "收起播放控制",
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.ExpandMore,
                contentDescription = null,
                tint = colors.inkSecondary,
            )
        }
    }
}

@Composable
private fun AudioCompactControlRow(
    panel: AudioPanelDerivedState,
    playbackProgress: StateFlow<AudioProgressSnapshot>,
    actions: AudioPanelActions,
    onExpand: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AudioCompactPlayPauseControl(
            active = panel.active,
            isPlaying = panel.isPlaying,
            isBuffering = panel.isBuffering,
            isEnded = panel.isEnded,
            hasStreams = panel.hasStreams,
            onPrimaryPlayPause = actions.onPrimaryPlayPause,
        )
        AudioLiveCompactProgress(
            active = panel.active,
            playbackProgress = playbackProgress,
            onSeekTo = actions.onSeekTo,
            modifier = Modifier.weight(1f),
        )
        if (panel.trackCount > 1) {
            AudioControlIcon(
                imageVector = RavenIcons.Filled.SkipNext,
                label = "下一轨",
                enabled = panel.canNext,
                onClick = actions.onNextTrack,
            )
        }
        RavenIconButton(
            onClick = onExpand,
            contentDescription = "展开播放控制",
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.ExpandLess,
                contentDescription = null,
                tint = colors.inkSecondary,
            )
        }
    }
}
