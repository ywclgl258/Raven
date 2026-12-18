package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.tabular

/** Total recorded reading time + top works by accumulated time across comic and novel sessions. */
internal fun LazyListScope.statsReadingTime(uiState: StatsUiState) {
    if (uiState.totalReadingDurationMs <= 0L && uiState.topReadBooks.isEmpty()) return
    if (uiState.readingKindShares.isNotEmpty()) {
        item(key = "stats_reading_kind_share") {
            StatsReadingKindCard(
                shares = uiState.readingKindShares,
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .testTag("stats_reading_kind_chart"),
            )
        }
    }
    if (uiState.readingDaily.any { it.durationMs > 0L || it.pagesRead > 0 }) {
        item(key = "stats_reading_daily_trend") {
            StatsReadingTrendCard(
                points = uiState.readingDaily,
                range = uiState.selectedRange,
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .testTag("stats_reading_daily_chart"),
            )
        }
    }
    item(key = "stats_reading_time") {
        RavenGroupedSection(
            title = "阅读时长（漫画 / 小说）",
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .testTag("stats_reading_time"),
        ) {
            StatsReadingTimeHeader(uiState.totalReadingDurationMs)
            uiState.topReadBooks.forEach { book ->
                StatsReadingBookRow(book)
            }
        }
    }
}

@Composable
private fun StatsReadingTimeHeader(totalDurationMs: Long) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = RavenIcons.AutoMirrored.MenuBook,
            contentDescription = null,
            tint = colors.crimson,
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = formatReadingDuration(totalDurationMs),
                style = MaterialTheme.typography.titleMedium.tabular(),
                color = colors.inkPrimary,
            )
            Text(
                text = "前台累计阅读时长（漫画与轻小说合计）",
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkTertiary,
            )
        }
    }
}

@Composable
private fun StatsReadingBookRow(book: ReadingBookEntry) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = book.stat.mediaTitle.ifBlank { book.stat.mediaId },
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = book.kind.label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.inkTertiary,
        )
        Text(
            text = formatReadingDuration(book.stat.totalDurationMs),
            style = MaterialTheme.typography.labelLarge.tabular(),
            color = colors.inkSecondary,
        )
    }
}

internal fun formatReadingDuration(durationMs: Long): String {
    val totalMinutes = (durationMs.coerceAtLeast(0L) / 60_000L)
    val hours = totalMinutes / 60L
    val mins = totalMinutes % 60L
    return when {
        hours > 0L -> "${hours} 小时 ${mins} 分钟"
        totalMinutes > 0L -> "${totalMinutes} 分钟"
        else -> "不足 1 分钟"
    }
}
