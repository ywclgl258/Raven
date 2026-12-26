package com.raven.app.shared.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.shared.bridge.port.VideoPlaybackStatus
import com.raven.app.shared.bridge.port.VideoSubtitleStyle
import com.raven.app.shared.designsystem.component.RavenIconButton
import com.raven.app.shared.designsystem.component.RavenOpticalSurface
import com.raven.app.shared.designsystem.component.RavenPrimaryButton
import com.raven.app.shared.designsystem.component.RavenSliderRow
import com.raven.app.shared.designsystem.component.RavenStatusPill
import com.raven.app.shared.designsystem.component.RavenStatusTone
import com.raven.app.shared.designsystem.icon.RavenIcons
import com.raven.app.shared.designsystem.theme.LocalRavenColors
import com.raven.app.shared.designsystem.theme.RavenGlassVariant
import com.raven.app.shared.designsystem.theme.RavenShapes
import com.raven.app.shared.designsystem.theme.RavenSpacing
import com.raven.app.shared.designsystem.theme.tabular
import com.raven.app.shared.player.model.PlayerKeyAction
import com.raven.app.shared.player.model.SkipSegmentKind
import com.raven.app.shared.player.model.formatPlaybackTime
import com.raven.app.shared.player.state.PlayerUiState

/** Event callbacks wired into [PlayerScreen]. */
data class PlayerActions(
    val onBack: () -> Unit = {},
    val onTogglePlayPause: () -> Unit = {},
    val onSeekTo: (Long) -> Unit = {},
    val onSeekBy: (Long) -> Unit = {},
    val onSetSpeed: (Float) -> Unit = {},
    val onSetVolumeBoost: (Int) -> Unit = {},
    val onToggleMute: () -> Unit = {},
    val onSetHardwareDecoding: (Boolean) -> Unit = {},
    val onToggleDetachedWindow: () -> Unit = {},
    val onToggleAlwaysOnTop: () -> Unit = {},
    val onMarkAbPoint: () -> Unit = {},
    val onClearAbLoop: () -> Unit = {},
    val onSkipActiveSegment: () -> Unit = {},
    val onToggleAutoSkipIntro: (Boolean) -> Unit = {},
    val onToggleAutoSkipOutro: (Boolean) -> Unit = {},
    val onSelectSubtitle: (String?) -> Unit = {},
    val onUpdateSubtitleStyle: ((VideoSubtitleStyle) -> VideoSubtitleStyle) -> Unit = {},
    val onToggleHud: () -> Unit = {},
    val onOpenOptions: () -> Unit = {},
    val onDismissOptions: () -> Unit = {},
    val onOpenSubtitles: () -> Unit = {},
    val onDismissSubtitles: () -> Unit = {},
    val onKeyAction: (PlayerKeyAction) -> Boolean = { false },
)

/**
 * Shared HarmonyOS v5.0 video player UI with Clear glass floating chrome, keyboard shortcuts,
 * A-B loop, ASS/SRT subtitle controls, intro/outro skip pill, and detached mini-window toggles.
 */
@Composable
fun PlayerScreen(
    state: PlayerUiState,
    actions: PlayerActions,
    videoSurface: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val mapped = mapPlayerKey(event.key) ?: return@onPreviewKeyEvent false
                actions.onKeyAction(mapped)
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = actions.onToggleHud,
            ),
    ) {
        videoSurface(Modifier.fillMaxSize())
        if (state.hudVisible) {
            PlayerTopHud(
                state = state,
                actions = actions,
                modifier = Modifier.align(Alignment.TopCenter),
            )
            PlayerBottomHud(
                state = state,
                actions = actions,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
        state.activeSkipSegment?.let { segment ->
            RavenPrimaryButton(
                text = if (segment == SkipSegmentKind.INTRO) "跳过片头" else "跳过片尾",
                onClick = actions.onSkipActiveSegment,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = RavenSpacing.GridRow, bottom = 140.dp),
            )
        }
    }

    if (state.optionsSheetOpen) PlayerOptionsSheet(state = state, actions = actions)
    if (state.subtitleSheetOpen) PlayerSubtitleSheet(state = state, actions = actions)
}

@Composable
private fun PlayerTopHud(
    state: PlayerUiState,
    actions: PlayerActions,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val snap = state.playback
    RavenOpticalSurface(
        variant = RavenGlassVariant.Clear,
        brightBackdrop = true,
        shape = RavenShapes.CardShape,
        modifier = modifier.fillMaxWidth().padding(RavenSpacing.Item),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = RavenSpacing.Inline, vertical = RavenSpacing.Tight),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Tight),
        ) {
            RavenIconButton(RavenIcons.Back, contentDescription = "返回", onClick = actions.onBack)
            Text(
                text = state.title.ifBlank { "视频播放" },
                style = MaterialTheme.typography.titleSmall,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            RavenStatusPill(text = "${snap.speed}x", tone = RavenStatusTone.BRAND)
            RavenStatusPill(
                text = if (snap.hardwareDecoding) "HW" else "SW",
                tone = if (snap.hardwareDecoding) RavenStatusTone.SUCCESS else RavenStatusTone.NEUTRAL,
            )
            RavenIconButton(
                icon = if (snap.detachedWindow) RavenIcons.FullscreenExit else RavenIcons.Fullscreen,
                contentDescription = if (snap.detachedWindow) "停靠回主窗口" else "弹出独立播放窗",
                onClick = actions.onToggleDetachedWindow,
            )
            RavenIconButton(
                icon = if (snap.alwaysOnTop) RavenIcons.Bookmark else RavenIcons.BookmarkBorder,
                contentDescription = if (snap.alwaysOnTop) "取消置顶" else "窗口置顶",
                onClick = actions.onToggleAlwaysOnTop,
            )
            RavenIconButton(RavenIcons.Settings, contentDescription = "播放设置", onClick = actions.onOpenOptions)
        }
    }
}

@Composable
private fun PlayerBottomHud(
    state: PlayerUiState,
    actions: PlayerActions,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val snap = state.playback
    val duration = snap.durationMs.coerceAtLeast(1L)
    RavenOpticalSurface(
        variant = RavenGlassVariant.Clear,
        brightBackdrop = true,
        shape = RavenShapes.CardShape,
        modifier = modifier.fillMaxWidth().padding(RavenSpacing.Item),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = RavenSpacing.Inline, vertical = RavenSpacing.Tight)) {
            RavenSliderRow(
                title = "${formatPlaybackTime(snap.positionMs)} / ${formatPlaybackTime(snap.durationMs)}",
                value = snap.positionMs.coerceIn(0L, duration).toFloat(),
                valueRange = 0f..duration.toFloat(),
                onValueChange = { actions.onSeekTo(it.toLong()) },
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Tight),
            ) {
                RavenIconButton(RavenIcons.ChevronLeft, contentDescription = "快退 10 秒", onClick = { actions.onSeekBy(-10_000L) })
                RavenIconButton(
                    icon = if (snap.status == VideoPlaybackStatus.PLAYING) RavenIcons.Pause else RavenIcons.Play,
                    contentDescription = if (snap.status == VideoPlaybackStatus.PLAYING) "暂停" else "播放",
                    onClick = actions.onTogglePlayPause,
                )
                RavenIconButton(RavenIcons.ChevronRight, contentDescription = "快进 10 秒", onClick = { actions.onSeekBy(10_000L) })
                RavenIconButton(
                    icon = if (snap.muted) RavenIcons.VolumeOff else RavenIcons.VolumeUp,
                    contentDescription = if (snap.muted) "取消静音" else "静音",
                    onClick = actions.onToggleMute,
                )
                if (snap.abLoop != null) {
                    RavenStatusPill(text = "A-B", tone = RavenStatusTone.WARNING)
                }
                Spacer(Modifier.weight(1f))
                Text(
                    text = "${snap.volumePercent}%",
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    color = colors.inkSecondary,
                )
                RavenIconButton(RavenIcons.Refresh, contentDescription = "A-B 循环", onClick = actions.onMarkAbPoint)
                RavenIconButton(RavenIcons.Novel, contentDescription = "字幕", onClick = actions.onOpenSubtitles)
            }
        }
    }
}

private fun mapPlayerKey(key: Key): PlayerKeyAction? = when (key) {
    Key.Spacebar -> PlayerKeyAction.TOGGLE_PLAY_PAUSE
    Key.DirectionLeft -> PlayerKeyAction.SEEK_BACK
    Key.DirectionRight -> PlayerKeyAction.SEEK_FORWARD
    Key.DirectionUp -> PlayerKeyAction.VOLUME_UP
    Key.DirectionDown -> PlayerKeyAction.VOLUME_DOWN
    Key.LeftBracket -> PlayerKeyAction.SPEED_DOWN
    Key.RightBracket -> PlayerKeyAction.SPEED_UP
    Key.M -> PlayerKeyAction.TOGGLE_MUTE
    Key.L -> PlayerKeyAction.MARK_AB_POINT
    Key.K -> PlayerKeyAction.SKIP_ACTIVE_SEGMENT
    Key.H -> PlayerKeyAction.TOGGLE_HUD
    else -> null
}
