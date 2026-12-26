package com.raven.app.feature.library

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenTabularMediumTextStyle
import com.raven.app.core.designsystem.theme.tabular
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** One slice of the donut chart; [value] is relative to the summed slice values. */
internal data class StatsDonutSlice(
    val key: String,
    val label: String,
    val value: Float,
    val color: Color,
)

private const val START_ANGLE = -90f

@Composable
internal fun StatsDonutChart(
    slices: List<StatsDonutSlice>,
    modifier: Modifier = Modifier,
    diameter: Dp = 136.dp,
    strokeWidth: Dp = 18.dp,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val total = remember(slices) { slices.sumOf { it.value.toDouble() }.toFloat() }
    val animatedSweepState = animateFloatAsState(
        targetValue = if (total > 0f) 1f else 0f,
        animationSpec = if (motionReduced) snap() else tween(640, easing = RavenMotion.HarmonyDecelerationEasing),
        label = "statsDonutSweep",
    )
    val chartDescription = remember(slices, total) {
        slices.joinToString("，") { slice ->
            "${slice.label} ${(slice.fractionOf(total) * 100f).roundToInt()}%"
        }
    }
    Canvas(
        modifier = modifier
            .size(diameter)
            .semantics { contentDescription = chartDescription },
    ) {
        val animatedSweep = animatedSweepState.value
        val strokePx = strokeWidth.toPx().coerceIn(2f, size.minDimension * 0.3f)
        val arcSize = Size(size.minDimension - strokePx, size.minDimension - strokePx)
        val topLeft = Offset((size.width - arcSize.width) / 2f, (size.height - arcSize.height) / 2f)
        drawArc(
            color = colors.surface3,
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokePx),
        )
        if (total <= 0f) return@Canvas
        var start = START_ANGLE
        slices.forEach { slice ->
            val sweep = (slice.value / total) * 360f * animatedSweep
            if (sweep > 0.05f) {
                drawArc(
                    color = slice.color,
                    startAngle = start,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Butt),
                )
            }
            start += (slice.value / total) * 360f
        }
    }
}

@Composable
internal fun StatsDonutLegend(
    slices: List<StatsDonutSlice>,
    modifier: Modifier = Modifier,
    valueFormatter: (Float) -> String = { formatReadingDuration(it.roundToLong()) },
) {
    val colors = LocalRavenColors.current
    val total = slices.sumOf { it.value.toDouble() }.toFloat()
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        slices.forEach { slice ->
            StatsDonutLegendRow(slice, slice.fractionOf(total), colors, valueFormatter)
        }
    }
}

@Composable
private fun StatsDonutLegendRow(
    slice: StatsDonutSlice,
    fraction: Float,
    colors: RavenExtendedColors,
    valueFormatter: (Float) -> String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(modifier = Modifier.size(10.dp).background(slice.color, CircleShape))
        Text(
            text = slice.label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = valueFormatter(slice.value),
            style = RavenTabularMediumTextStyle,
            color = colors.inkSecondary,
        )
        Text(
            text = "${(fraction * 100f).roundToInt()}%",
            style = RavenTabularMediumTextStyle,
            color = colors.crimsonText,
        )
    }
}

@Composable
internal fun StatsDonutCenter(
    value: String,
    caption: String,
    modifier: Modifier = Modifier,
    chart: @Composable () -> Unit,
) {
    val colors = LocalRavenColors.current
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        chart()
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium.tabular(),
                color = colors.inkPrimary,
            )
            if (caption.isNotBlank()) {
                Text(
                    text = caption,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkTertiary,
                )
            }
        }
    }
}

@Composable
internal fun StatsChartCardHeader(title: String, summary: String, modifier: Modifier = Modifier) {
    val colors = LocalRavenColors.current
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = summary,
            style = RavenTabularMediumTextStyle,
            color = colors.inkSecondary,
        )
    }
}

/** Donut chart with centered caption plus its legend, shared by the distribution cards. */
@Composable
internal fun StatsDonutSummary(
    slices: List<StatsDonutSlice>,
    centerValue: String,
    centerCaption: String,
    modifier: Modifier = Modifier,
    valueFormatter: (Float) -> String = { formatReadingDuration(it.roundToLong()) },
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatsDonutCenter(value = centerValue, caption = centerCaption) {
            StatsDonutChart(slices = slices, diameter = 120.dp, strokeWidth = 16.dp)
        }
        StatsDonutLegend(
            slices = slices,
            modifier = Modifier.weight(1f),
            valueFormatter = valueFormatter,
        )
    }
}

private fun StatsDonutSlice.fractionOf(total: Float): Float =
    if (total > 0f) (value / total).coerceIn(0f, 1f) else 0f

/** One series drawn on [StatsLineChart]. */
internal data class StatsLineSeries(
    val key: String,
    val label: String,
    val values: List<Float>,
    val color: Color,
    val valueFormatter: (Float) -> String = { it.roundToInt().toString() },
)

internal data class StatsLinePoint(val label: String, val fullLabel: String)

/**
 * Multi-series line chart with soft area fill, dot markers, optional baseline and tap selection.
 * [valuesBySeries] holds one list per [series] entry with exactly [points].size values.
 */
@Composable
internal fun StatsLineChart(
    points: List<StatsLinePoint>,
    series: List<StatsLineSeries>,
    valuesBySeries: List<List<Float>>,
    modifier: Modifier = Modifier,
    chartHeight: Dp = 120.dp,
    selectedIndex: Int? = null,
    onSelect: ((Int?) -> Unit)? = null,
) {
    val motionReduced = LocalMotionReduced.current
    val maxValue = valuesBySeries.flatMap { it.map { value -> value.coerceAtLeast(0f) } }.maxOrNull()
        ?.takeIf { it > 0f } ?: 1f
    val animatedProgress by animateFloatAsState(
        targetValue = if (points.isEmpty()) 0f else 1f,
        animationSpec = if (motionReduced) snap() else tween(700, easing = RavenMotion.HarmonyDecelerationEasing),
        label = "statsLineProgress",
    )
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (series.size > 1) StatsLineLegend(series)
        if (points.isEmpty()) return@Column
        StatsLineCanvas(points, series, valuesBySeries, maxValue, animatedProgress, selectedIndex, onSelect, chartHeight)
        StatsLineAxisLabels(points)
        if (selectedIndex != null) StatsLineSelection(points, series, valuesBySeries, selectedIndex)
    }
}

@Composable
private fun StatsLineLegend(series: List<StatsLineSeries>) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        series.forEach { item ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Box(modifier = Modifier.size(8.dp).background(item.color, CircleShape))
                Text(text = item.label, style = MaterialTheme.typography.bodySmall, color = colors.inkSecondary)
            }
        }
    }
}

@Composable
private fun StatsLineCanvas(
    points: List<StatsLinePoint>,
    series: List<StatsLineSeries>,
    valuesBySeries: List<List<Float>>,
    maxValue: Float,
    progress: Float,
    selectedIndex: Int?,
    onSelect: ((Int?) -> Unit)?,
    chartHeight: Dp,
) {
    val colors = LocalRavenColors.current
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(chartHeight)
            .onSizeChanged { canvasSize = it }
            .pointerInput(points, selectedIndex, onSelect) {
                detectTapGestures { offset ->
                    if (onSelect == null || points.isEmpty() || canvasSize.width <= 0) return@detectTapGestures
                    val width = canvasSize.width.toFloat()
                    val step = if (points.size > 1) width / (points.size - 1).toFloat() else 1f
                    val index = if (points.size > 1) (offset.x / step).roundToInt() else 0
                    val clamped = index.coerceIn(0, points.lastIndex)
                    onSelect(if (selectedIndex == clamped) null else clamped)
                }
            }
            .semantics {
                contentDescription = statsLineDescription(points, series, valuesBySeries)
            },
    ) {
        drawStatsLines(points, series, valuesBySeries, maxValue, progress, selectedIndex, colors)
    }
}

private fun statsLineDescription(
    points: List<StatsLinePoint>,
    series: List<StatsLineSeries>,
    valuesBySeries: List<List<Float>>,
): String {
    val header = series.joinToString("、") { it.label } + " 趋势，共 ${points.size} 个数据点"
    val detail = points.mapIndexed { index, point ->
        val values = series.mapIndexedNotNull { seriesIndex, item ->
            valuesBySeries.getOrNull(seriesIndex)?.getOrNull(index)?.let { "${item.label} ${item.valueFormatter(it)}" }
        }
        "${point.label} ${values.joinToString(" ")}"
    }.joinToString("；")
    return "$header：$detail"
}

private data class StatsLineGeometry(
    val pointCount: Int,
    val bottom: Float,
    val top: Float,
    val height: Float,
    val step: Float,
    val maxValue: Float,
    val progress: Float,
) {
    fun xAt(index: Int, width: Float): Float = if (pointCount > 1) index * step else width / 2f

    fun yAt(value: Float, width: Float): Float =
        bottom - height * ((value.coerceAtLeast(0f) * progress / maxValue).coerceIn(0f, 1f))
}

private fun DrawScope.drawStatsLines(
    points: List<StatsLinePoint>,
    series: List<StatsLineSeries>,
    valuesBySeries: List<List<Float>>,
    maxValue: Float,
    progress: Float,
    selectedIndex: Int?,
    colors: RavenExtendedColors,
) {
    val bottom = size.height - 6f
    val top = 8f
    val height = (bottom - top).coerceAtLeast(1f)
    val step = if (points.size > 1) size.width / (points.size - 1).toFloat() else 0f
    val geometry = StatsLineGeometry(points.size, bottom, top, height, step, maxValue, progress)
    drawLine(color = colors.surface3, start = Offset(0f, bottom), end = Offset(size.width, bottom), strokeWidth = 1f)
    drawLine(
        color = colors.surface3.copy(alpha = 0.6f),
        start = Offset(0f, bottom - height * 0.5f),
        end = Offset(size.width, bottom - height * 0.5f),
        strokeWidth = 1f,
    )
    series.forEachIndexed { seriesIndex, item ->
        val values = valuesBySeries.getOrNull(seriesIndex) ?: return@forEachIndexed
        drawSeriesLine(values, item.color, geometry)
    }
    selectedIndex?.let { index ->
        if (index in points.indices) drawSelectionMarker(index, valuesBySeries, series, geometry, colors)
    }
}

private fun DrawScope.drawSeriesLine(values: List<Float>, color: Color, geometry: StatsLineGeometry) {
    if (values.isEmpty()) return
    val linePath = Path()
    val fillPath = Path()
    values.forEachIndexed { index, raw ->
        val x = geometry.xAt(index, size.width)
        val y = geometry.yAt(raw, size.width)
        if (index == 0) {
            linePath.moveTo(x, y)
            fillPath.moveTo(x, geometry.bottom)
            fillPath.lineTo(x, y)
        } else {
            linePath.lineTo(x, y)
            fillPath.lineTo(x, y)
        }
    }
    val lastX = geometry.xAt(values.lastIndex, size.width)
    val firstX = geometry.xAt(0, size.width)
    fillPath.lineTo(lastX, geometry.bottom)
    fillPath.lineTo(firstX, geometry.bottom)
    fillPath.close()
    drawPath(path = fillPath, color = color.copy(alpha = 0.12f))
    drawPath(path = linePath, color = color, style = Stroke(width = 2.25.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    values.forEachIndexed { index, raw ->
        drawCircle(color = color, radius = 2.5.dp.toPx(), center = Offset(geometry.xAt(index, size.width), geometry.yAt(raw, size.width)))
    }
}

private fun DrawScope.drawSelectionMarker(
    index: Int,
    valuesBySeries: List<List<Float>>,
    series: List<StatsLineSeries>,
    geometry: StatsLineGeometry,
    colors: RavenExtendedColors,
) {
    val x = geometry.xAt(index, size.width)
    drawLine(color = colors.inkTertiary, start = Offset(x, geometry.top), end = Offset(x, geometry.bottom), strokeWidth = 1.dp.toPx())
    series.forEachIndexed { seriesIndex, item ->
        val raw = valuesBySeries.getOrNull(seriesIndex)?.getOrNull(index) ?: return@forEachIndexed
        drawCircle(color = item.color, radius = 4.dp.toPx(), center = Offset(x, geometry.yAt(raw, size.width)))
    }
}

@Composable
private fun StatsLineAxisLabels(points: List<StatsLinePoint>) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        listOfNotNull(points.firstOrNull(), points.getOrNull(points.lastIndex / 2), points.lastOrNull())
            .distinctBy { it.label }
            .forEach { point ->
                Text(text = point.label, style = MaterialTheme.typography.labelSmall, color = colors.inkTertiary)
            }
    }
}

@Composable
private fun StatsLineSelection(
    points: List<StatsLinePoint>,
    series: List<StatsLineSeries>,
    valuesBySeries: List<List<Float>>,
    selectedIndex: Int,
) {
    val colors = LocalRavenColors.current
    val point = points.getOrNull(selectedIndex) ?: return
    val details = series.mapIndexedNotNull { seriesIndex, item ->
        valuesBySeries.getOrNull(seriesIndex)?.getOrNull(selectedIndex)?.let { item.label + " " + item.valueFormatter(it) }
    }
    Text(
        text = (listOf(point.fullLabel) + details).joinToString(" · "),
        style = MaterialTheme.typography.bodySmall,
        color = colors.inkSecondary,
    )
}
