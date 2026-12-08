package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.icon.RavenIcons

/**
 * Queue-level repeat/shuffle controls shared by the queue sheet. Repeat decides what "next" means;
 * the auto-continue switch still decides whether the next item starts automatically.
 */
@Composable
internal fun PlayerQueueModeControls(
    repeatMode: QueueRepeatMode,
    shuffle: Boolean,
    onSelectRepeatMode: (QueueRepeatMode) -> Unit,
    onToggleShuffle: (Boolean) -> Unit,
) {
    RavenGroupedSection(
        title = "循环与随机",
        footer = "单集循环会立即重播当前视频；队列循环在末集后回到首集。是否自动进入下一项仍由自动连播开关决定。",
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            QueueRepeatMode.entries.forEach { mode ->
                RavenFilterChip(
                    label = mode.label,
                    selected = mode == repeatMode,
                    onClick = { onSelectRepeatMode(mode) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        RavenGroupedDivider()
        RavenGroupedSwitchRow(
            title = "随机播放",
            subtitle = "自动连播或手动下一项时随机选择队列条目",
            checked = shuffle,
            onCheckedChange = onToggleShuffle,
            icon = RavenIcons.Outlined.Shuffle,
        )
    }
}
