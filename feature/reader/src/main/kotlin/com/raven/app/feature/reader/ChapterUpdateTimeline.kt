package com.raven.app.feature.reader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenSheetContentColumn
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.MediaItem
import java.util.Locale

internal data class ChapterUpdateDay(
    val epochDay: Long,
    val dateLabel: String,
    val chapterCount: Int,
    val sampleTitle: String,
)

internal data class ChapterUpdateTimeline(
    val days: List<ChapterUpdateDay>,
    val intervalsDays: List<Int>,
    val averageIntervalDays: Double?,
    val daysSinceLastUpdate: Int?,
)

private val DATE_PREFIX_REGEX = Regex("""(\d{4})[-/.](\d{1,2})[-/.](\d{1,2})""")

/**
 * Parses a calendar date prefix (`YYYY-MM-DD`, `YYYY/MM/DD`, `YYYY.MM.DD`, or ISO-8601)
 * into a UTC epoch day using pure civil-date math (minSdk 24 safe, zero desugaring).
 */
internal fun parseChapterDateEpochDay(raw: String?): Long? {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return null
    val match = DATE_PREFIX_REGEX.find(text) ?: return null
    val year = match.groupValues[1].toIntOrNull() ?: return null
    val month = match.groupValues[2].toIntOrNull() ?: return null
    val day = match.groupValues[3].toIntOrNull() ?: return null
    if (year !in 1970..2100 || month !in 1..12 || day !in 1..31) return null
    val maxDay = daysInMonth(year, month)
    if (day > maxDay) return null
    return daysFromCivil(year, month, day)
}

internal fun currentUtcEpochDay(nowMillis: Long = System.currentTimeMillis()): Long =
    Math.floorDiv(nowMillis, 86_400_000L)

private fun isLeapYear(year: Int): Boolean =
    (year % 4 == 0 && year % 100 != 0) || (year % 400 == 0)

private fun daysInMonth(year: Int, month: Int): Int = when (month) {
    2 -> if (isLeapYear(year)) 29 else 28
    4, 6, 9, 11 -> 30
    else -> 31
}

/** Howard Hinnant's civil-to-days algorithm returning days since 1970-01-01. */
private fun daysFromCivil(year: Int, month: Int, day: Int): Long {
    val y = year.toLong() - if (month <= 2) 1L else 0L
    val era = (if (y >= 0L) y else y - 399L) / 400L
    val yoe = y - era * 400L
    val m = month.toLong()
    val doy = (153L * (m + if (m > 2L) -3L else 9L) + 2L) / 5L + day.toLong() - 1L
    val doe = yoe * 365L + yoe / 4L - yoe / 100L + doy
    return era * 146_097L + doe - 719_468L
}

private fun formatEpochDay(epochDay: Long): String {
    val z = epochDay + 719_468L
    val era = (if (z >= 0L) z else z - 146_096L) / 146_097L
    val doe = z - era * 146_097L
    val yoe = (doe - doe / 1_460L + doe / 36_524L - doe / 146_096L) / 365L
    var y = yoe + era * 400L
    val doy = doe - (365L * yoe + yoe / 4L - yoe / 100L)
    val mp = (5L * doy + 2L) / 153L
    val d = doy - (153L * mp + 2L) / 5L + 1L
    val m = mp + if (mp < 10L) 3L else -9L
    if (m <= 2L) y += 1L
    return String.format(Locale.ROOT, "%04d-%02d-%02d", y, m, d)
}

internal fun buildChapterUpdateTimeline(
    chapters: List<MediaItem>,
    todayEpochDay: Long = currentUtcEpochDay(),
): ChapterUpdateTimeline {
    val grouped = LinkedHashMap<Long, MutableList<MediaItem>>()
    for (chapter in chapters) {
        val day = parseChapterDateEpochDay(chapter.dateLabel) ?: continue
        grouped.getOrPut(day) { mutableListOf() }.add(chapter)
    }
    if (grouped.isEmpty()) {
        return ChapterUpdateTimeline(emptyList(), emptyList(), null, null)
    }
    val sortedAsc = grouped.entries.sortedBy { it.key }
    val daysAsc = sortedAsc.map { (epochDay, items) ->
        ChapterUpdateDay(
            epochDay = epochDay,
            dateLabel = formatEpochDay(epochDay),
            chapterCount = items.size,
            sampleTitle = items.first().title,
        )
    }
    val intervals = if (daysAsc.size >= 2) {
        daysAsc.zipWithNext { prev, next -> (next.epochDay - prev.epochDay).toInt().coerceAtLeast(1) }
    } else {
        emptyList()
    }
    val average = intervals.takeIf { it.isNotEmpty() }?.average()
    val sinceLast = (todayEpochDay - daysAsc.last().epochDay).toInt().coerceAtLeast(0)
    return ChapterUpdateTimeline(
        days = daysAsc.asReversed(),
        intervalsDays = intervals,
        averageIntervalDays = average,
        daysSinceLastUpdate = sinceLast,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun UpdateTimelineSheet(
    timeline: ChapterUpdateTimeline,
    onDismiss: () -> Unit,
) {
    val colors = LocalRavenColors.current
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "更新节奏",
        subtitle = "基于当前章节列表已提供的发布日期统计",
        modifier = Modifier.testTag("chapter_update_timeline_sheet"),
    ) {
        RavenSheetContentColumn(spacing = 14.dp) {
            RavenGroupedSection(title = "概览") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    TimelineMetricCell(
                        label = "平均间隔",
                        value = timeline.averageIntervalDays?.let {
                            String.format(Locale.ROOT, "约 %.1f 天", it)
                        } ?: "样本不足",
                        highlight = timeline.averageIntervalDays != null,
                        modifier = Modifier.weight(1f),
                    )
                    TimelineMetricCell(
                        label = "距上次更新",
                        value = timeline.daysSinceLastUpdate?.let {
                            if (it == 0) "今天" else "$it 天前"
                        } ?: "未知",
                        highlight = false,
                        modifier = Modifier.weight(1f),
                    )
                    TimelineMetricCell(
                        label = "记录天数",
                        value = "${timeline.days.size} 天",
                        highlight = false,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            val chartIntervals = timeline.intervalsDays.takeLast(16)
            if (chartIntervals.isNotEmpty()) {
                RavenGroupedSection(title = "近期更新间隔（天）") {
                    IntervalBarChart(
                        intervals = chartIntervals,
                        barColor = colors.crimson,
                        trackColor = colors.surface2,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp)
                            .height(84.dp),
                    )
                }
            }

            RavenGroupedSection(title = "最近更新日期") {
                timeline.days.take(30).forEachIndexed { index, day ->
                    if (index > 0) RavenGroupedDivider()
                    RavenGroupedRow(
                        title = day.dateLabel,
                        subtitle = day.sampleTitle.takeIf { it.isNotBlank() },
                        value = "${day.chapterCount} 章",
                    )
                }
            }
        }
    }
}

@Composable
private fun TimelineMetricCell(
    label: String,
    value: String,
    highlight: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.inkSecondary,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.tabular(),
            color = if (highlight) colors.crimson else colors.inkPrimary,
        )
    }
}

@Composable
private fun IntervalBarChart(
    intervals: List<Int>,
    barColor: androidx.compose.ui.graphics.Color,
    trackColor: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val count = intervals.size
        if (count == 0) return@Canvas
        val maxVal = intervals.maxOrNull()?.coerceAtLeast(1) ?: 1
        val gap = 6.dp.toPx()
        val barWidth = ((size.width - gap * (count - 1)) / count).coerceAtLeast(4f)
        val radius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
        intervals.forEachIndexed { index, value ->
            val left = index * (barWidth + gap)
            drawRoundRect(
                color = trackColor,
                topLeft = Offset(left, 0f),
                size = Size(barWidth, size.height),
                cornerRadius = radius,
            )
            val fraction = (value.toFloat() / maxVal.toFloat()).coerceIn(0.12f, 1f)
            val barHeight = size.height * fraction
            drawRoundRect(
                color = barColor,
                topLeft = Offset(left, size.height - barHeight),
                size = Size(barWidth, barHeight),
                cornerRadius = radius,
            )
        }
    }
}
