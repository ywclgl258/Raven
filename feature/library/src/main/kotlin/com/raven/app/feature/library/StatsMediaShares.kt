package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.ravenCardSurface
import com.raven.app.core.model.MediaKind
import kotlin.math.roundToInt

internal val mediaKindColors = mapOf<MediaKind, (RavenExtendedColors) -> Color>(
    MediaKind.VIDEO to { it.crimson },
    MediaKind.COMIC to { it.inkPrimary },
    MediaKind.PHOTO to { it.inkSecondary },
    MediaKind.AUDIO to { it.warning },
    MediaKind.NOVEL to { it.success },
)

internal fun mediaKindColor(kind: MediaKind, colors: RavenExtendedColors): Color =
    mediaKindColors[kind]?.invoke(colors) ?: colors.inkTertiary

@Composable
internal fun StatsMediaKindDistributionCard(
    shares: List<StatsMediaKindShare>,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val totalCount = shares.sumOf { it.count }
    val slices = shares.map { share ->
        StatsDonutSlice(
            key = share.kind.name,
            label = share.label,
            value = share.count.toFloat(),
            color = mediaKindColor(share.kind, colors),
        )
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .ravenCardSurface()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        StatsChartCardHeader(title = "媒体类型占比", summary = "共 $totalCount 部")
        StatsDonutSummary(
            slices = slices,
            centerValue = totalCount.toString(),
            centerCaption = "部作品",
            valueFormatter = { value -> "${value.roundToInt()} 部" },
        )
    }
}
