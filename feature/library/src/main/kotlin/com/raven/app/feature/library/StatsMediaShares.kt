@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularMediumTextStyle
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.MediaKind
import kotlin.math.roundToInt

private val mediaKindColors = mapOf<MediaKind, (RavenExtendedColors) -> Color>(
    MediaKind.VIDEO to { it.crimson },
    MediaKind.COMIC to { it.inkPrimary },
    MediaKind.PHOTO to { it.inkSecondary },
    MediaKind.AUDIO to { it.warning },
    MediaKind.NOVEL to { it.success },
)

private fun mediaKindColor(kind: MediaKind, colors: RavenExtendedColors): Color =
    mediaKindColors[kind]?.invoke(colors) ?: colors.inkTertiary

@Composable
internal fun MediaShareLegend(colors: RavenExtendedColors, shares: List<StatsMediaKindShare>) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        shares.forEach { share ->
            val dotColor = mediaKindColor(share.kind, colors)
            val pct = (share.fraction * 100f).roundToInt()
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(dotColor),
                )
                Text(
                    text = "${share.label} ${share.count} (${pct}%)",
                    style = MaterialTheme.typography.bodySmall.tabular(),
                    color = colors.inkSecondary,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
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
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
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
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clip(RavenShapes.PillShape)
                .background(colors.surface3),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            shares.forEach { share ->
                val segmentColor = mediaKindColor(share.kind, colors)
                Box(
                    modifier = Modifier
                        .weight(share.fraction.coerceAtLeast(0.02f))
                        .fillMaxHeight()
                        .background(segmentColor),
                )
            }
        }
        MediaShareLegend(colors, shares)
    }
}
