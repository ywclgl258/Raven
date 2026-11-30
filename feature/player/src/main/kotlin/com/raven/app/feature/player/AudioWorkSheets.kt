package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSliderRow
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.media.playback.AudioPlaybackController
import com.raven.app.core.media.playback.AudioSleepTimerState
import kotlin.math.abs
import kotlin.math.roundToInt

/** 音声播放列表 BottomSheet：支持多目录筛选、定位当前轨与续播标记。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AudioPlaylistSheet(
    tracks: List<AudioTrackEntry>,
    folders: List<String>,
    activeIndex: Int,
    resumeTrackIndex: Int?,
    isPlaying: Boolean,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedFolder by remember(folders) { mutableStateOf<String?>(null) }
    val visibleTracks = remember(tracks, selectedFolder) {
        if (selectedFolder == null) tracks else tracks.filter { it.folder == selectedFolder }
    }
    val initialVisiblePos = remember(visibleTracks, activeIndex) {
        visibleTracks.indexOfFirst { it.index == activeIndex }.let { idx ->
            if (idx >= 0) (idx - 1).coerceAtLeast(0) else 0
        }
    }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialVisiblePos)

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "播放列表（${tracks.size}）",
        subtitle = if (activeIndex in tracks.indices) {
            "当前第 ${activeIndex + 1} 轨 · 点击任意音轨立即切换播放"
        } else {
            "点击任意音轨开始播放"
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (folders.size >= 2) {
                AudioFolderFilterRow(
                    tracks = tracks,
                    folders = folders,
                    selectedFolder = selectedFolder,
                    onSelectFolder = { selectedFolder = it },
                )
            }
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                items(items = visibleTracks, key = { it.index }) { track ->
                    AudioTrackRowItem(
                        track = track,
                        active = track.index == activeIndex,
                        isResumeMark = activeIndex !in tracks.indices && track.index == resumeTrackIndex,
                        isPlaying = isPlaying,
                        showFolder = selectedFolder == null,
                        onClick = { onSelect(track.index) },
                    )
                }
            }
        }
    }
}

/** 音声目录筛选芯片条：多版本/多目录（如 SE有 / SE無 / 特典）一键切换。 */
@Composable
internal fun AudioFolderFilterRow(
    tracks: List<AudioTrackEntry>,
    folders: List<String>,
    selectedFolder: String?,
    onSelectFolder: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "folder_all") {
            RavenFilterChip(
                label = "全部 (${tracks.size})",
                selected = selectedFolder == null,
                onClick = { onSelectFolder(null) },
            )
        }
        items(items = folders, key = { "folder_$it" }) { folder ->
            val count = tracks.count { it.folder == folder }
            RavenFilterChip(
                label = "$folder ($count)",
                selected = selectedFolder == folder,
                onClick = { onSelectFolder(folder) },
            )
        }
    }
}

/** 音声睡眠定时 BottomSheet：支持预设分钟、自定义滑块及“播完当前音轨后暂停”。 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun AudioSleepTimerSheet(
    sleepTimer: AudioSleepTimerState,
    onDismiss: () -> Unit,
    onSetMinutes: (Int) -> Unit,
    onSetAfterCurrentTrack: () -> Unit,
    onCancelTimer: () -> Unit,
) {
    val colors = LocalRavenColors.current
    var customMinutes by remember(sleepTimer.durationMinutes) {
        mutableIntStateOf(
            sleepTimer.durationMinutes?.takeIf {
                it in AudioPlaybackController.MIN_SLEEP_MINUTES..AudioPlaybackController.MAX_SLEEP_MINUTES
            } ?: 30,
        )
    }

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "睡眠定时",
        subtitle = when {
            sleepTimer.stopAfterCurrentTrack -> "将在当前音轨播放完成后自动暂停"
            sleepTimer.isActive -> "剩余 ${sleepTimer.formattedRemaining} 后自动暂停播放（后台生效）"
            else -> "离开本页继续后台播放时同样生效"
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (sleepTimer.isActive) {
                RavenGroupedSection {
                    RavenGroupedRow(
                        title = if (sleepTimer.stopAfterCurrentTrack) "已开启本轨播完暂停" else "定时倒计时中",
                        value = sleepTimer.formattedRemaining,
                        icon = Icons.Rounded.Bedtime,
                        iconTint = colors.crimson,
                    )
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedRow(
                        title = "取消睡眠定时",
                        destructive = true,
                        onClick = {
                            onCancelTimer()
                            onDismiss()
                        },
                    )
                }
            }

            RavenGroupedSection(title = "按音轨结束") {
                RavenGroupedRow(
                    title = "播完当前音轨后暂停",
                    subtitle = "避免助眠音频在句中突然截断",
                    icon = Icons.Rounded.SkipNext,
                    iconTint = if (sleepTimer.stopAfterCurrentTrack) colors.crimson else colors.inkSecondary,
                    trailingContent = if (sleepTimer.stopAfterCurrentTrack) {
                        {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = "已选中",
                                tint = colors.crimson,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    } else {
                        null
                    },
                    onClick = {
                        onSetAfterCurrentTrack()
                        onDismiss()
                    },
                )
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AudioWorkViewModel.AUDIO_SLEEP_TIMER_PRESETS_MINUTES.forEach { preset ->
                    RavenFilterChip(
                        label = "${preset} 分钟",
                        selected = !sleepTimer.stopAfterCurrentTrack &&
                            sleepTimer.isActive &&
                            sleepTimer.durationMinutes == preset,
                        onClick = {
                            onSetMinutes(preset)
                            onDismiss()
                        },
                    )
                }
            }

            RavenGroupedSection(title = "自定义时长 (1–180 分钟)") {
                RavenGroupedSliderRow(
                    title = "定时暂停",
                    value = customMinutes.toFloat(),
                    onValueChange = { raw ->
                        customMinutes = raw.roundToInt().coerceIn(
                            AudioPlaybackController.MIN_SLEEP_MINUTES,
                            AudioPlaybackController.MAX_SLEEP_MINUTES,
                        )
                    },
                    valueLabel = "${customMinutes} 分钟",
                    icon = Icons.Rounded.Bedtime,
                    valueRange = AudioPlaybackController.MIN_SLEEP_MINUTES.toFloat()..
                        AudioPlaybackController.MAX_SLEEP_MINUTES.toFloat(),
                )
            }

            RavenPrimaryButton(
                text = "开启 ${customMinutes} 分钟定时",
                onClick = {
                    onSetMinutes(customMinutes)
                    onDismiss()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                variant = RavenPrimaryButtonVariant.Cta,
                contentPadding = PaddingValues(vertical = 13.dp),
            )
        }
    }
}

/** 音声倍速 BottomSheet：支持慢放（0.75×/0.85×）与快放预设以及 0.05× 精细调节。 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun AudioSpeedSheet(
    currentSpeed: Float,
    onDismiss: () -> Unit,
    onSelectSpeed: (Float) -> Unit,
) {
    var sliderSpeed by remember(currentSpeed) { mutableFloatStateOf(currentSpeed) }

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "播放倍速",
        subtitle = "当前：${formatAudioSpeedLabel(currentSpeed)}",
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
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AudioWorkViewModel.AUDIO_SPEED_PRESETS.forEach { preset ->
                    RavenFilterChip(
                        label = formatAudioSpeedLabel(preset),
                        selected = abs(currentSpeed - preset) < 0.01f,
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
                            value = raw,
                            step = 0.05f,
                            min = AudioPlaybackController.MIN_SPEED,
                            max = AudioPlaybackController.MAX_SPEED,
                        )
                        sliderSpeed = snapped
                        onSelectSpeed(snapped)
                    },
                    valueLabel = formatAudioSpeedLabel(sliderSpeed),
                    icon = Icons.Rounded.Speed,
                    valueRange = AudioPlaybackController.MIN_SPEED..AudioPlaybackController.MAX_SPEED,
                )
                if (abs(currentSpeed - 1.0f) >= 0.01f) {
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedRow(
                        title = "恢复原速",
                        value = "1×",
                        icon = Icons.Rounded.RestartAlt,
                        onClick = { onSelectSpeed(1.0f) },
                    )
                }
            }
        }
    }
}

internal fun formatAudioSpeedLabel(speed: Float): String {
    val rounded = kotlin.math.round(speed * 100f) / 100f
    val num = if (rounded % 1f == 0f) rounded.toInt().toString() else rounded.toString()
    return "${num}×"
}
