package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularMediumTextStyle
import com.raven.app.core.designsystem.theme.RavenTabularSmallTextStyle
import com.raven.app.core.designsystem.theme.ravenCardSurface

@Composable
internal fun DailyActivityBars(
    colors: RavenExtendedColors,
    points: List<StatsDailyActivityPoint>,
    maxCount: Int,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(72.dp),
        horizontalArrangement = Arrangement.spacedBy(if (points.size > 14) 2.dp else 4.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        points.forEach { point ->
            val heightFraction = if (point.count == 0) {
                0.08f
            } else {
                (point.count.toFloat() / maxCount.toFloat()).coerceIn(0.18f, 1f)
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(heightFraction)
                    .clip(RoundedCornerShape(topStart = RavenShapes.MicroRadius, topEnd = RavenShapes.MicroRadius))
                    .background(if (point.count > 0) colors.crimson else colors.surface3),
            )
        }
    }
}

@Composable
internal fun StatsDailyActivityCard(
    points: List<StatsDailyActivityPoint>,
    range: StatsTimeRange,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val maxCount = points.maxOfOrNull { it.count }?.coerceAtLeast(1) ?: 1
    val totalEvents = points.sumOf { it.count }
    val activeDays = points.count { it.count > 0 }
    val windowTitle = when (range) {
        StatsTimeRange.LAST_7_DAYS -> "近 7 天活跃趋势"
        StatsTimeRange.LAST_30_DAYS -> "近 30 天活跃趋势"
        StatsTimeRange.ALL -> "近 14 天活跃趋势"
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .ravenCardSurface()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = windowTitle,
                style = MaterialTheme.typography.titleSmall,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "$activeDays 天活跃 · $totalEvents 次记录",
                style = RavenTabularMediumTextStyle,
                color = colors.inkSecondary,
            )
        }
        DailyActivityBars(colors, points, maxCount)
        if (points.isNotEmpty()) {
            val midPoint = points[points.size / 2]
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = points.first().label,
                    style = RavenTabularSmallTextStyle,
                    color = colors.inkTertiary,
                )
                Text(
                    text = midPoint.label,
                    style = RavenTabularSmallTextStyle,
                    color = colors.inkTertiary,
                )
                Text(
                    text = points.last().label,
                    style = RavenTabularSmallTextStyle,
                    color = colors.inkTertiary,
                )
            }
        }
    }
}
