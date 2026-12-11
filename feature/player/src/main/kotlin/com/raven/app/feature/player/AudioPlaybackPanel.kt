package com.raven.app.feature.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenCompactBanner
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenSlider
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenTextButtonTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenDuration
import com.raven.app.core.designsystem.theme.RavenFrostedBox
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.media.playback.AudioRepeatMode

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

private data class AudioPanelDerivedState(
    val active: Boolean,
    val isPlaying: Boolean,
    val isBuffering: Boolean,
    val isEnded: Boolean,
    val hasStreams: Boolean,
    val errorText: String?,
    val statusLine: String?,
    val positionMs: Long,
    val durationMs: Long,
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
    val positionMs = when {
        active -> playback.positionMs
        ui.savedResume != null -> ui.savedResume.positionMs
        else -> 0L
    }
    val statusLine = currentTrack?.let { track ->
        val statusPrefix = when {
            active && playback.isBuffering -> "缓冲中 · "
            active -> ""
            ui.savedResume != null -> "上次听到 · "
            else -> ""
        }
        "$statusPrefix${previewIndex + 1}/${tracks.size} · ${track.title}"
    }
    val isEnded = active && !playback.isPlaying && !playback.isBuffering &&
        durationMs > 0L && positionMs >= (durationMs - 500L).coerceAtLeast(0L) &&
        previewIndex >= tracks.lastIndex.coerceAtLeast(0)
    val repeatAll = ui.repeatMode == AudioRepeatMode.REPEAT_ALL
    return AudioPanelDerivedState(
        active = active,
        isPlaying = active && playback.isPlaying,
        isBuffering = active && playback.isBuffering,
        isEnded = isEnded,
        hasStreams = tracks.isNotEmpty(),
        errorText = if (active) playback.errorMessage else ui.loadError,
        statusLine = statusLine,
        positionMs = positionMs,
        durationMs = durationMs,
        canSeekBack = active && (durationMs > 0L || positionMs > 0L),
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
    onCollapse: () -> Unit,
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
    footer: (@Composable () -> Unit)?,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        AudioExpandedHeaderRow(ui = ui, panel = panel, onCollapse = onCollapse)
        AudioTrackSubtitles(ui)
        AudioProgressBar(
            active = panel.active,
            positionMs = panel.positionMs,
            durationMs = panel.durationMs,
            onSeekTo = onSeekTo,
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
            onPrimaryPlayPause = onPrimaryPlayPause, onSeekBy = onSeekBy,
            onPrev = onPrevTrack, onNext = onNextTrack,
        )
        Spacer(modifier = Modifier.height(8.dp))
        AudioPanelFooterRow(
            repeatMode = ui.repeatMode, shuffleMode = ui.shuffleMode,
            speed = ui.effectiveSpeed, sleepTimer = ui.sleepTimer, trackCount = panel.trackCount,
            onCycleRepeatMode = onCycleRepeatMode, onToggleShuffle = onToggleShuffle,
            onOpenSpeedSheet = onOpenSpeedSheet, onOpenSleepTimerSheet = onOpenSleepTimerSheet,
            onOpenPlaylist = onOpenPlaylist,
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
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (ui.hasOtherActiveAudio) {
                Text(
                    text = "其他作品正在后台播放 · 点击播放将切换",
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
    onPrimaryPlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onNextTrack: () -> Unit,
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
            onPrimaryPlayPause = onPrimaryPlayPause,
        )
        AudioCompactProgress(
            active = panel.active,
            positionMs = panel.positionMs,
            durationMs = panel.durationMs,
            onSeekTo = onSeekTo,
            modifier = Modifier.weight(1f),
        )
        if (panel.trackCount > 1) {
            AudioControlIcon(
                imageVector = RavenIcons.Filled.SkipNext,
                label = "下一轨",
                enabled = panel.canNext,
                onClick = onNextTrack,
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

@Composable
private fun AudioCompactProgress(
    active: Boolean,
    positionMs: Long,
    durationMs: Long,
    onSeekTo: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    var dragging by remember { mutableStateOf(false) }
    var dragPosition by remember { mutableFloatStateOf(0f) }
    RavenSlider(
        value = when {
            dragging -> dragPosition
            durationMs > 0L && active -> (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        },
        onValueChange = {
            dragging = true
            dragPosition = it
        },
        onValueChangeFinished = {
            if (durationMs > 0L && active) onSeekTo((dragPosition * durationMs).toLong())
            dragging = false
        },
        enabled = active && durationMs > 0L,
        activeTrackColor = colors.crimson,
        inactiveTrackColor = colors.surface3,
        modifier = modifier.semantics { contentDescription = "播放进度" },
    )
}

@Composable
internal fun AudioInlineErrorBanner(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    RavenCompactBanner(
        message = message,
        tone = RavenStatusTone.ERROR,
        messageMaxLines = 2,
        modifier = modifier,
        trailing = {
            RavenTextButton(
                text = "重试",
                onClick = onRetry,
                size = RavenButtonSize.Small,
                tone = RavenTextButtonTone.Neutral,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            )
        },
    )
}

@Composable
internal fun AudioProgressBar(
    active: Boolean,
    positionMs: Long,
    durationMs: Long,
    onSeekTo: (Long) -> Unit,
) {
    val colors = LocalRavenColors.current
    var dragging by remember { mutableStateOf(false) }
    var dragPosition by remember { mutableFloatStateOf(0f) }

    RavenSlider(
        value = when {
            dragging -> dragPosition
            durationMs > 0L && active -> (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        },
        onValueChange = {
            dragging = true
            dragPosition = it
        },
        onValueChangeFinished = {
            if (durationMs > 0L && active) {
                onSeekTo((dragPosition * durationMs).toLong())
            }
            dragging = false
        },
        enabled = active && durationMs > 0L,
        activeTrackColor = colors.crimson,
        inactiveTrackColor = colors.surface2,
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = "播放进度" },
    )
    val displayedPositionMs = if (dragging && durationMs > 0L) {
        (dragPosition * durationMs).toLong().coerceIn(0L, durationMs)
    } else {
        positionMs
    }
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = RavenFormatters.formatDurationMs(displayedPositionMs),
            style = MaterialTheme.typography.labelSmall.tabular(),
            color = colors.inkTertiary,
        )
        Spacer(modifier = Modifier.weight(1f))
        Text(
            text = if (durationMs > 0L) RavenFormatters.formatDurationMs(durationMs) else "--:--",
            style = MaterialTheme.typography.labelSmall.tabular(),
            color = colors.inkTertiary,
        )
    }
}
