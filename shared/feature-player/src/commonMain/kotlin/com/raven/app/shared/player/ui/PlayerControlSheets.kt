package com.raven.app.shared.player.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.raven.app.shared.bridge.port.VideoSubtitleStyle
import com.raven.app.shared.designsystem.component.RavenBottomSheet
import com.raven.app.shared.designsystem.component.RavenDivider
import com.raven.app.shared.designsystem.component.RavenFilterChip
import com.raven.app.shared.designsystem.component.RavenListItem
import com.raven.app.shared.designsystem.component.RavenSecondaryButton
import com.raven.app.shared.designsystem.component.RavenSectionHeader
import com.raven.app.shared.designsystem.component.RavenSliderRow
import com.raven.app.shared.designsystem.component.RavenSwitchRow
import com.raven.app.shared.designsystem.icon.RavenIcons
import com.raven.app.shared.designsystem.theme.LocalRavenColors
import com.raven.app.shared.designsystem.theme.RavenSpacing
import com.raven.app.shared.player.model.PLAYER_MAX_SUB_OFFSET_MS
import com.raven.app.shared.player.model.PLAYER_MAX_VOLUME_BOOST
import com.raven.app.shared.player.model.PLAYER_MIN_SUB_OFFSET_MS
import com.raven.app.shared.player.model.PLAYER_MIN_VOLUME_BOOST
import com.raven.app.shared.player.model.PLAYER_SPEED_PRESETS
import com.raven.app.shared.player.model.formatPlaybackTime
import com.raven.app.shared.player.state.PlayerUiState
import kotlin.math.roundToInt

@Composable
internal fun PlayerOptionsSheet(
    state: PlayerUiState,
    actions: PlayerActions,
) {
    val snap = state.playback
    RavenBottomSheet(
        title = "播放设置",
        onDismissRequest = actions.onDismissOptions,
    ) {
        RavenSectionHeader(title = "倍速")
        LazyRow(horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline)) {
            items(PLAYER_SPEED_PRESETS) { preset ->
                RavenFilterChip(
                    label = "${preset}x",
                    selected = snap.speed == preset,
                    onClick = { actions.onSetSpeed(preset) },
                )
            }
        }
        RavenSliderRow(
            title = "音量放大",
            value = snap.volumeBoostPercent.toFloat(),
            valueRange = PLAYER_MIN_VOLUME_BOOST.toFloat()..PLAYER_MAX_VOLUME_BOOST.toFloat(),
            valueLabel = "${snap.volumeBoostPercent}%",
            onValueChange = { actions.onSetVolumeBoost(it.roundToInt()) },
        )
        RavenSwitchRow(
            title = "硬件解码（D3D11VA）",
            subtitle = "关闭后回退至软解模式",
            checked = snap.hardwareDecoding,
            onCheckedChange = actions.onSetHardwareDecoding,
        )
        RavenDivider()
        PlayerAbLoopSection(state = state, actions = actions)
        RavenSwitchRow(
            title = "自动跳过片头",
            checked = state.skipRule.autoSkipIntro,
            onCheckedChange = actions.onToggleAutoSkipIntro,
        )
        RavenSwitchRow(
            title = "自动跳过片尾",
            checked = state.skipRule.autoSkipOutro,
            onCheckedChange = actions.onToggleAutoSkipOutro,
        )
    }
}

@Composable
private fun PlayerAbLoopSection(
    state: PlayerUiState,
    actions: PlayerActions,
) {
    val colors = LocalRavenColors.current
    val ab = state.playback.abLoop
    val pendingStart = state.pendingAbStartMs
    val loopText = when {
        ab != null -> "循环 ${formatPlaybackTime(ab.startMs)} - ${formatPlaybackTime(ab.endMs)}"
        pendingStart != null -> "已标记起点 ${formatPlaybackTime(pendingStart)}"
        else -> "未设置 A-B 循环"
    }
    RavenSectionHeader(title = "A-B 循环", subtitle = loopText)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline),
    ) {
        RavenSecondaryButton(text = "标记循环点", onClick = actions.onMarkAbPoint, modifier = Modifier.weight(1f))
        if (state.playback.abLoop != null || state.pendingAbStartMs != null) {
            RavenSecondaryButton(text = "清除循环", onClick = actions.onClearAbLoop, modifier = Modifier.weight(1f))
        }
    }
    if (state.errorMessage != null) {
        Text(text = state.errorMessage, color = colors.error, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun PlayerSubtitleSheet(
    state: PlayerUiState,
    actions: PlayerActions,
) {
    val snap = state.playback
    RavenBottomSheet(
        title = "字幕与偏移（ASS / SRT）",
        onDismissRequest = actions.onDismissSubtitles,
    ) {
        RavenListItem(
            title = "关闭字幕",
            leadingIcon = if (snap.activeSubtitleId == null) RavenIcons.Check else RavenIcons.Close,
            onClick = { actions.onSelectSubtitle(null) },
        )
        snap.subtitles.forEach { track ->
            RavenListItem(
                title = track.label,
                subtitle = track.language.ifBlank { if (track.external) "外挂字幕" else "内封字幕" },
                leadingIcon = if (snap.activeSubtitleId == track.id) RavenIcons.Check else RavenIcons.Novel,
                onClick = { actions.onSelectSubtitle(track.id) },
            )
        }
        RavenDivider()
        PlayerSubtitleSliders(style = snap.subtitleStyle, onUpdate = actions.onUpdateSubtitleStyle)
    }
}

@Composable
private fun PlayerSubtitleSliders(
    style: VideoSubtitleStyle,
    onUpdate: ((VideoSubtitleStyle) -> VideoSubtitleStyle) -> Unit,
) {
    RavenSliderRow(
        title = "时间偏移",
        value = style.offsetMs.toFloat(),
        valueRange = PLAYER_MIN_SUB_OFFSET_MS.toFloat()..PLAYER_MAX_SUB_OFFSET_MS.toFloat(),
        valueLabel = "${style.offsetMs} ms",
        onValueChange = { raw -> onUpdate { it.copy(offsetMs = raw.roundToInt()) } },
    )
    RavenSliderRow(
        title = "字幕缩放",
        value = style.fontScale,
        valueRange = 0.6f..2.0f,
        valueLabel = "${(style.fontScale * 100).roundToInt()}%",
        onValueChange = { raw -> onUpdate { it.copy(fontScale = raw) } },
    )
}
