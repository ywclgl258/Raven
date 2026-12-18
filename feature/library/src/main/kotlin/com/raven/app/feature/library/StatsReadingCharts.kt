package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.ravenCardSurface
import kotlin.math.roundToInt

/** Line chart of daily reading duration with tap-to-inspect pages. */
@Composable
internal fun StatsReadingTrendCard(
    points: List<StatsReadingDailyPoint>,
    range: StatsTimeRange,
    modifier: Modifier = Modifier,
) {
    val totalDuration = points.sumOf { it.durationMs }
    val totalPages = points.sumOf { it.pagesRead }
    if (totalDuration <= 0L && totalPages <= 0) return
    val colors = LocalRavenColors.current
    val activeDays = points.count { it.durationMs > 0L || it.pagesRead > 0 }
    val windowTitle = when (range) {
        StatsTimeRange.LAST_7_DAYS -> "近 7 天阅读趋势"
        StatsTimeRange.LAST_30_DAYS -> "近 30 天阅读趋势"
        StatsTimeRange.ALL -> "近 14 天阅读趋势"
    }
    val linePoints = remember(points) {
        points.map { point -> StatsLinePoint(label = point.label, fullLabel = "${point.label} · ${point.pagesRead} 页") }
    }
    val values = remember(points) { points.map { it.durationMs / 60_000f } }
    val series = remember(colors, values) {
        listOf(
            StatsLineSeries(
                key = "reading",
                label = "阅读分钟",
                values = values,
                color = colors.success,
                valueFormatter = { minutes -> formatReadingDuration((minutes * 60_000f).roundToInt().toLong()) },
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
        StatsChartCardHeader(title = windowTitle, summary = "$activeDays 天阅读 · 共 $totalPages 页")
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

/** Donut chart of recorded reading time split between comics and novels. */
@Composable
internal fun StatsReadingKindCard(
    shares: List<StatsReadingKindShare>,
    modifier: Modifier = Modifier,
) {
    val total = shares.sumOf { it.durationMs }
    if (shares.isEmpty() || total <= 0L) return
    val colors = LocalRavenColors.current
    val slices = shares.map { share ->
        StatsDonutSlice(
            key = share.kind.name,
            label = share.label,
            value = share.durationMs.toFloat(),
            color = readingKindColor(share.kind, colors),
        )
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .ravenCardSurface()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        StatsChartCardHeader(title = "阅读类型占比", summary = "共 ${formatReadingDuration(total)}")
        StatsDonutSummary(
            slices = slices,
            centerValue = "阅读",
            centerCaption = "",
            valueFormatter = { value -> formatReadingDuration(value.roundToInt().toLong()) },
        )
    }
}

private fun readingKindColor(kind: ReadingTimeKind, colors: RavenExtendedColors): Color = when (kind) {
    ReadingTimeKind.COMIC -> colors.crimson
    ReadingTimeKind.NOVEL -> colors.success
}
