package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenTabularMediumTextStyle
import com.raven.app.core.designsystem.theme.ravenCardSurface
import kotlin.math.roundToInt

@Composable
internal fun StatsDailyActivityCard(
    points: List<StatsDailyActivityPoint>,
    range: StatsTimeRange,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val totalEvents = points.sumOf { it.count }
    val activeDays = points.count { it.count > 0 }
    val windowTitle = when (range) {
        StatsTimeRange.LAST_7_DAYS -> "近 7 天活跃趋势"
        StatsTimeRange.LAST_30_DAYS -> "近 30 天活跃趋势"
        StatsTimeRange.ALL -> "近 14 天活跃趋势"
    }
    val linePoints = remember(points) {
        points.map { point -> StatsLinePoint(label = point.label, fullLabel = "${point.label} · ${point.count} 次记录") }
    }
    val values = remember(points) { points.map { it.count.toFloat() } }
    val series = remember(colors, values) {
        listOf(
            StatsLineSeries(
                key = "activity",
                label = "互动次数",
                values = values,
                color = colors.crimson,
                valueFormatter = { value -> "${value.roundToInt()} 次" },
            ),
        )
    }
    var selectedIndex by remember(points) { mutableStateOf<Int?>(null) }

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
        StatsLineChart(
            points = linePoints,
            series = series,
            valuesBySeries = listOf(values),
            selectedIndex = selectedIndex,
            onSelect = { selectedIndex = it },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
