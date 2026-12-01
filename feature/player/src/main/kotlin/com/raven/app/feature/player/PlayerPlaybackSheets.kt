package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSliderRow
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.media.playback.PlayerSessionController
import com.raven.app.core.model.VideoStream

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun PlayerSpeedSheet(
    uiState: PlayerUiState,
    onDismiss: () -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onResetToDefault: () -> Unit,
) {
    var sliderSpeed by remember(uiState.effectivePlaybackSpeed) {
        mutableFloatStateOf(uiState.effectivePlaybackSpeed)
    }

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "播放倍速",
        subtitle = if (uiState.sessionUserSpeed != null) {
            "当前为本次会话倍速，优先于站点默认 (${formatSpeedLabel(uiState.playbackPreferences.defaultSpeed)})"
        } else {
            "当前跟随站点默认倍速"
        },
        modifier = Modifier.testTag(PlayerTestTags.PLAYER_SPEED_SHEET),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                PlayerViewModel.SPEED_PRESETS.forEach { preset ->
                    RavenFilterChip(
                        label = formatSpeedLabel(preset),
                        selected = kotlin.math.abs(uiState.effectivePlaybackSpeed - preset) < 0.01f,
                        onClick = { onSelectSpeed(preset) },
                    )
                }
            }

            RavenGroupedSection(title = "精细调节") {
                RavenGroupedSliderRow(
                    title = "当前倍速",
                    value = sliderSpeed,
                    onValueChange = { raw ->
                        val snapped = snapFloatToStep(
                            raw,
                            0.05f,
                            PlayerSessionController.MIN_SPEED,
                            PlayerSessionController.MAX_SPEED,
                        )
                        sliderSpeed = snapped
                        onSelectSpeed(snapped)
                    },
                    valueLabel = formatSpeedLabel(sliderSpeed),
                    icon = RavenIcons.Outlined.Speed,
                    valueRange = PlayerSessionController.MIN_SPEED..PlayerSessionController.MAX_SPEED,
                )
                if (uiState.sessionUserSpeed != null) {
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedRow(
                        title = "恢复站点默认倍速",
                        value = formatSpeedLabel(uiState.playbackPreferences.defaultSpeed),
                        icon = RavenIcons.Outlined.RestartAlt,
                        onClick = onResetToDefault,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerQualitySheet(
    uiState: PlayerUiState,
    onDismiss: () -> Unit,
    onSelectQuality: (VideoStream, Boolean) -> Unit,
) {
    val colors = LocalRavenColors.current
    var saveAsSiteDefault by remember { mutableStateOf(false) }

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "清晰度选择",
        subtitle = "当前：${uiState.activeQualityLabel}",
        modifier = Modifier.testTag(PlayerTestTags.PLAYER_QUALITY_SHEET),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            RavenGroupedSection {
                RavenGroupedSwitchRow(
                    title = "设为该站点默认清晰度",
                    checked = saveAsSiteDefault,
                    onCheckedChange = { saveAsSiteDefault = it },
                )
            }

            RavenGroupedSection(title = "可用视频流") {
                uiState.availableStreams.forEachIndexed { index, stream ->
                    if (index > 0) RavenGroupedDivider()
                    val isCurrent = uiState.currentStream?.url == stream.url &&
                        uiState.currentStream.quality == stream.quality
                    val label = stream.label.ifBlank { stream.quality.ifBlank { "默认流" } }
                    val meta = buildList {
                        if (stream.isHls) add("HLS") else add("MP4")
                        stream.bandwidthBps?.takeIf { it > 0L }?.let { bps ->
                            add("${bps / 1_000L} kbps")
                        }
                        if (stream.isPreviewOnly) add("预览")
                    }.joinToString(" · ")
                    RavenGroupedRow(
                        title = label,
                        subtitle = meta,
                        onClick = { onSelectQuality(stream, saveAsSiteDefault) },
                        trailingContent = if (isCurrent) {
                            {
                                Icon(
                                    imageVector = RavenIcons.Outlined.Check,
                                    contentDescription = "当前清晰度",
                                    tint = colors.crimson,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        } else {
                            null
                        },
                    )
                }
            }
        }
    }
}
