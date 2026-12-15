package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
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
import com.raven.app.core.designsystem.component.RavenSheetContentColumn
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.media.playback.PlayerSessionController
import com.raven.app.core.media.playback.StreamSelector
import com.raven.app.core.model.VideoStream
import com.raven.app.core.model.qualityCaption
import com.raven.app.core.model.sameSelectionAs
import com.raven.app.core.model.sourceId
import com.raven.app.core.sitespi.PlaybackSourceState
import com.raven.app.core.sitespi.playbackSources

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> PlaybackChips(options: Collection<T>, chip: @Composable (T) -> Unit) {
    if (options.isEmpty()) return
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEach { chip(it) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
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
        subtitle = if (uiState.local.sessionUserSpeed != null) {
            "当前为本次会话倍速，优先于站点默认 (${formatSpeedLabel(uiState.playbackPreferences.defaultSpeed)})"
        } else {
            "当前跟随站点默认倍速"
        },
        modifier = Modifier.testTag(PlayerTestTags.PLAYER_SPEED_SHEET),
    ) {
        RavenSheetContentColumn(spacing = 14.dp) {
            PlaybackChips(PlayerViewModel.SPEED_PRESETS) { preset ->
                RavenFilterChip(
                    label = formatSpeedLabel(preset),
                    selected = kotlin.math.abs(uiState.effectivePlaybackSpeed - preset) < 0.01f,
                    onClick = { onSelectSpeed(preset) },
                )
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
                if (uiState.local.sessionUserSpeed != null) {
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
    onRetrySource: (String) -> Unit = {},
    onOpenExternal: () -> Unit = {},
) {
    var saveAsSiteDefault by remember { mutableStateOf(false) }
    val statuses = uiState.local.detail?.playbackSources.orEmpty()
    val sources = remember(uiState.availableStreams, statuses) {
        uiState.availableStreams.groupBy { it.sourceId.orEmpty() }
            .takeIf { "" !in it && (it.size > 1 || statuses.isNotEmpty()) }.orEmpty()
    }
    val current = uiState.currentStream
    val selected = current?.sourceId.orEmpty()
    val visible = sources[selected] ?: uiState.availableStreams

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = if (uiState.hasNativeSources) "线路与清晰度" else "清晰度选择",
        subtitle = "当前：${uiState.activeQualityLabel}",
        modifier = Modifier.testTag(PlayerTestTags.PLAYER_QUALITY_SHEET),
    ) {
        RavenSheetContentColumn(spacing = 14.dp) {
            PlaybackChips(sources.entries) { (id, options) ->
                RavenFilterChip(
                    label = if (id in statuses) "$id · 可播放" else id,
                    selected = id == selected,
                    onClick = {
                        StreamSelector.preferred(options, current?.quality.orEmpty())?.let { onSelectQuality(it, false) }
                    },
                )
            }
            if (statuses.isNotEmpty()) {
                PlaybackSourceRows(statuses, onRetrySource, onOpenExternal)
            }
            if (visible.isEmpty()) return@RavenSheetContentColumn
            RavenGroupedSection {
                RavenGroupedSwitchRow(
                    title = "设为该站点默认清晰度",
                    checked = saveAsSiteDefault,
                    onCheckedChange = { saveAsSiteDefault = it },
                )
            }

            RavenGroupedSection(title = if (selected in sources) "清晰度" else "可用视频流") {
                visible.forEachIndexed { index, stream ->
                    if (index > 0) RavenGroupedDivider()
                    QualityRow(
                        stream = stream,
                        label = if (selected in sources) stream.qualityCaption else stream.label,
                        selected = current?.sameSelectionAs(stream) == true,
                    ) { onSelectQuality(stream, saveAsSiteDefault) }
                }
            }
        }
    }
}

@Composable
private fun PlaybackSourceRows(
    statuses: Map<String, PlaybackSourceState>,
    onRetry: (String) -> Unit,
    onOpenExternal: () -> Unit,
) {
    val busy = PlaybackSourceState.CHECKING in statuses.values
    RavenGroupedSection(title = "线路状态") {
        statuses.filterValues { it != PlaybackSourceState.READY }.forEach { (id, status) ->
            val retry = status == PlaybackSourceState.FAILED && !busy
            RavenGroupedRow(
                title = "$id · ${status.displayName}",
                value = "重试".takeIf { retry },
                enabled = retry || status == PlaybackSourceState.EXTERNAL,
                onClick = { if (retry) onRetry(id) else onOpenExternal() },
                modifier = Modifier.testTag("source_status_$id"),
            )
            RavenGroupedDivider()
        }
        RavenGroupedRow(title = "原站选源", onClick = onOpenExternal)
    }
}

@Composable
private fun QualityRow(stream: VideoStream, label: String, selected: Boolean, onClick: () -> Unit) {
    val meta = buildList {
        add(if (stream.isHls) "HLS" else "MP4")
        stream.bandwidthBps?.takeIf { it > 0L }?.let { add("${it / 1_000L} kbps") }
        if (stream.isPreviewOnly) add("预览")
    }.joinToString(" · ")
    RavenGroupedRow(
        title = label.ifBlank { stream.quality.ifBlank { "默认流" } },
        subtitle = meta,
        onClick = onClick,
        trailingContent = if (selected) {
            {
                Icon(
                    imageVector = RavenIcons.Outlined.Check,
                    contentDescription = "当前清晰度",
                    tint = LocalRavenColors.current.crimson,
                    modifier = Modifier.size(20.dp),
                )
            }
        } else null,
    )
}
