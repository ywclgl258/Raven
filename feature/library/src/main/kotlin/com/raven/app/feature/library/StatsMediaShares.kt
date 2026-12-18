package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenTabularMediumTextStyle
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
    Column(
        modifier = modifier
            .fillMaxWidth()
            .ravenCardSurface()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "媒体类型占比",
                style = MaterialTheme.typography.titleSmall,
                color = colors.inkPrimary,
            )
            Text(
                text = "共 $totalCount 部",
                style = RavenTabularMediumTextStyle,
                color = colors.inkSecondary,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatsDonutCenter(value = totalCount.toString(), caption = "部作品") {
                StatsDonutChart(
                    slices = shares.map { share ->
                        StatsDonutSlice(
                            key = share.kind.name,
                            label = share.label,
                            value = share.count.toFloat(),
                            color = mediaKindColor(share.kind, colors),
                        )
                    },
                    diameter = 120.dp,
                    strokeWidth = 16.dp,
                )
            }
            MediaKindShareLegend(shares, colors, Modifier.weight(1f))
        }
    }
}

@Composable
private fun MediaKindShareLegend(
    shares: List<StatsMediaKindShare>,
    colors: RavenExtendedColors,
    modifier: Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        shares.forEach { share ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(mediaKindColor(share.kind, colors)),
                )
                Text(
                    text = share.label,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${share.count} · ${(share.fraction * 100f).roundToInt()}%",
                    style = RavenTabularMediumTextStyle,
                    color = colors.inkSecondary,
                )
            }
        }
    }
}
