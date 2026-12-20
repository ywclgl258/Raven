package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.media.playback.VideoLoopRange
import kotlinx.coroutines.delay

@Composable
internal fun PlayerLoopMarkers(
    onDismiss: () -> Unit,
    onSetLoopA: () -> Unit,
    onSetLoopB: () -> Unit,
    onJumpToLoopA: () -> Unit,
    onSaveSegment: () -> Unit,
    onClearLoop: () -> Unit,
    loop: VideoLoopRange,
    currentLabel: String,
) {
    RavenGroupedSection {
        RavenGroupedRow(
            title = "设当前位置为 A 点",
            value = if (loop.hasStart) RavenFormatters.formatDurationMs(loop.startMs) else currentLabel,
            icon = RavenIcons.Outlined.Repeat,
            onClick = onSetLoopA,
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "设当前位置为 B 点",
            subtitle = "需比 A 点至少晚 1 秒",
            value = if (loop.isActive) RavenFormatters.formatDurationMs(loop.endMs) else currentLabel,
            icon = RavenIcons.Outlined.Repeat,
            enabled = loop.hasStart,
            onClick = onSetLoopB,
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "跳转到 A 点",
            icon = RavenIcons.Filled.PlayArrow,
            enabled = loop.hasStart,
            onClick = {
                onJumpToLoopA()
                onDismiss()
            },
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "保存为片段书签",
            icon = RavenIcons.Outlined.BookmarkAdd,
            enabled = loop.isActive,
            onClick = onSaveSegment,
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "清除 A-B 循环",
            icon = RavenIcons.Outlined.RestartAlt,
            destructive = true,
            enabled = loop.hasStart,
            onClick = {
                onClearLoop()
                onDismiss()
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun PlayerAbLoopSheet(
    uiState: PlayerUiState,
    currentPositionMsProvider: () -> Long,
    onDismiss: () -> Unit,
    onSetLoopA: () -> Unit,
    onSetLoopB: () -> Unit,
    onJumpToLoopA: () -> Unit,
    onSaveSegment: () -> Unit,
    onClearLoop: () -> Unit,
    onTogglePlayPause: () -> Unit = {},
    onSeekBy: (Long) -> Unit = {},
) {
    val loop = uiState.loopRange
    // `uiState.positionMs` is zeroed by the structural (WhileSubscribed) state, so it reads 00:00
    // whenever the controls have been hidden. Track the live position reactively instead.
    val livePositionMs by produceState(initialValue = currentPositionMsProvider()) {
        while (true) {
            value = currentPositionMsProvider()
            delay(AB_LOOP_LABEL_REFRESH_MS)
        }
    }
    val currentLabel = RavenFormatters.formatDurationMs(livePositionMs)

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "A-B 片段循环",
        subtitle = when {
            loop.isActive -> "循环区间：${RavenFormatters.formatDurationMs(loop.startMs)} → ${RavenFormatters.formatDurationMs(loop.endMs)}"
            loop.hasStart -> "已设定 A 点：${RavenFormatters.formatDurationMs(loop.startMs)}，请继续设定 B 点"
            else -> "手动拖出循环区间外将自动清除 A-B 循环"
        },
        modifier = Modifier.testTag(PlayerTestTags.PLAYER_AB_LOOP_SHEET),
    ) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // P1-V7: Built-in play/pause + ±1s / ±5s nudge controls so A/B points can be tuned in one sheet.
            RavenGroupedSection(title = "当前进度微调 · $currentLabel") {
                RavenGroupedRow(
                    title = if (uiState.showPauseAction) "暂停播放" else "继续播放",
                    value = currentLabel,
                    icon = if (uiState.showPauseAction) RavenIcons.Filled.Pause else RavenIcons.Filled.PlayArrow,
                    onClick = onTogglePlayPause,
                )
                RavenGroupedDivider()
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(-5_000L to "-5s", -1_000L to "-1s", 1_000L to "+1s", 5_000L to "+5s").forEach { (delta, label) ->
                        RavenFilterChip(
                            label = label,
                            selected = false,
                            onClick = { onSeekBy(delta) },
                        )
                    }
                }
            }

            PlayerLoopMarkers(
                onDismiss, onSetLoopA, onSetLoopB, onJumpToLoopA, onSaveSegment, onClearLoop, loop,
                currentLabel,
            )
        }
    }
}
