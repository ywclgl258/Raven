package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedSliderRow
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenFrostedSurface
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReaderQuickAutoPaging(
    onSmoothStripScrollChange: ((Boolean) -> Unit)?,
    onAutoPageIntervalChange: (Int) -> Unit,
    onSlideshowOrderChange: (SlideshowOrder) -> Unit,
    smoothStripScroll: Boolean,
    autoPageIntervalSeconds: Int,
    slideshowOrder: SlideshowOrder,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = "自动翻页（等待本页渲染完成）",
            style = MaterialTheme.typography.labelMedium,
            color = colors.inkSecondary,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            ReaderViewModel.ALLOWED_AUTO_PAGE_INTERVALS.forEach { sec ->
                RavenFilterChip(
                    label = if (sec == 0) "关闭" else "${sec}s",
                    selected = autoPageIntervalSeconds == sec && !smoothStripScroll,
                    onClick = { onAutoPageIntervalChange(sec) },
                )
            }
        }
        if (onSmoothStripScrollChange != null) {
            RavenFilterChip(
                label = "平滑连续滚动",
                selected = smoothStripScroll,
                enabled = !LocalMotionReduced.current,
                onClick = { onSmoothStripScrollChange(!smoothStripScroll) },
            )
        }
        if (autoPageIntervalSeconds > 0) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                RavenFilterChip(
                    label = "顺序",
                    selected = slideshowOrder == SlideshowOrder.SEQUENTIAL,
                    onClick = { onSlideshowOrderChange(SlideshowOrder.SEQUENTIAL) },
                )
                RavenFilterChip(
                    label = "随机",
                    selected = slideshowOrder == SlideshowOrder.RANDOM,
                    onClick = { onSlideshowOrderChange(SlideshowOrder.RANDOM) },
                )
            }
        }
    }
}

/**
 * Compact frosted quick panel floating above the bottom bar for instant brightness & auto-page control.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReaderQuickBrightnessAutoPagePanel(
    brightnessPercent: Int,
    smoothStripScroll: Boolean,
    onSmoothStripScrollChange: ((Boolean) -> Unit)?,
    autoPageIntervalSeconds: Int,
    slideshowOrder: SlideshowOrder,
    onBrightnessPercentChange: (Int) -> Unit,
    onAutoPageIntervalChange: (Int) -> Unit,
    onSlideshowOrderChange: (SlideshowOrder) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val followSystem = brightnessPercent < 0

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .ravenFrostedSurface(
                reduceTransparency = reduceTransparency,
                shape = RavenShapes.CardShape,
            )
            .padding(vertical = 8.dp)
            .testTag(ReaderTestTags.READER_BRIGHTNESS_PANEL),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        RavenGroupedSwitchRow(
            title = "亮度跟随系统",
            icon = RavenIcons.Outlined.Brightness6,
            checked = followSystem,
            onCheckedChange = { follow ->
                onBrightnessPercentChange(if (follow) -1 else 60)
            },
        )
        if (!followSystem) {
            RavenGroupedSliderRow(
                title = "屏幕亮度",
                value = brightnessPercent.coerceIn(0, 100).toFloat(),
                onValueChange = { onBrightnessPercentChange(it.roundToInt()) },
                valueLabel = "${brightnessPercent.coerceIn(0, 100)}%",
                valueRange = 0f..100f,
            )
        }
        ReaderQuickAutoPaging(onSmoothStripScrollChange, onAutoPageIntervalChange, onSlideshowOrderChange, smoothStripScroll, autoPageIntervalSeconds, slideshowOrder)
    }
}
