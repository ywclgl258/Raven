package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.ReaderPreferences

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReaderPageInterval(uiState: ReaderUiState, onAutoPageIntervalChange: (Int) -> Unit) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.AutoMode,
                contentDescription = null,
                tint = if (uiState.autoPageIntervalSeconds > 0) colors.crimson else colors.inkSecondary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = "翻页间隔",
                style = MaterialTheme.typography.bodyLarge,
                color = colors.inkPrimary,
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            ReaderViewModel.ALLOWED_AUTO_PAGE_INTERVALS.forEach { sec ->
                RavenFilterChip(
                    label = if (sec == 0) "关闭" else "${sec}s",
                    selected = uiState.autoPageIntervalSeconds == sec && !uiState.smoothStripScroll,
                    onClick = { onAutoPageIntervalChange(sec) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReaderSlideshowOrder(uiState: ReaderUiState, onSlideshowOrderChange: (SlideshowOrder) -> Unit) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.Shuffle,
                contentDescription = null,
                tint = colors.inkSecondary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = "幻灯片顺序",
                style = MaterialTheme.typography.bodyLarge,
                color = colors.inkPrimary,
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            RavenFilterChip(
                label = "顺序播放",
                selected = uiState.slideshowOrder == SlideshowOrder.SEQUENTIAL,
                onClick = { onSlideshowOrderChange(SlideshowOrder.SEQUENTIAL) },
            )
            RavenFilterChip(
                label = "随机浏览",
                selected = uiState.slideshowOrder == SlideshowOrder.RANDOM,
                onClick = { onSlideshowOrderChange(SlideshowOrder.RANDOM) },
            )
        }
    }
}

@Composable
internal fun ReaderAutoPageSettings(
    uiState: ReaderUiState,
    onAutoScrollSpeedChange: (Int) -> Unit,
    onSmoothStripScrollChange: (Boolean) -> Unit,
    onResumeStripScrollAfterTouchChange: (Boolean) -> Unit,
    onAutoPageIntervalChange: (Int) -> Unit,
    onSlideshowOrderChange: (SlideshowOrder) -> Unit,
    prefs: ReaderPreferences,
) {
    RavenGroupedSection(
        title = "自动翻页与幻灯片",
        footer = "自动翻页会等待当前页完成渲染后再开始倒计时，避免跳过未加载完成的页面。",
    ) {
        if (prefs.mode == ReaderMode.STRIP) {
            StripScrollSettings(
                uiState, onSmoothStripScrollChange, onAutoScrollSpeedChange, onResumeStripScrollAfterTouchChange,
            )
            RavenGroupedDivider()
        }
        ReaderPageInterval(uiState, onAutoPageIntervalChange)
        RavenGroupedDivider()
        ReaderSlideshowOrder(uiState, onSlideshowOrderChange)
    }
}

@Composable
internal fun ReaderAutoPageSettingsBound(uiState: ReaderUiState, viewModel: ReaderViewModel) {
    val prefs = uiState.preferences
    ReaderAutoPageSettings(
        uiState = uiState,
        onAutoScrollSpeedChange = viewModel::setAutoScrollSpeedDp,
        onSmoothStripScrollChange = viewModel::setSmoothStripScroll,
        onResumeStripScrollAfterTouchChange = viewModel::setResumeStripScrollAfterTouch,
        onAutoPageIntervalChange = viewModel::setAutoPageInterval,
        onSlideshowOrderChange = viewModel::setSlideshowOrder,
        prefs = prefs,
    )
}
