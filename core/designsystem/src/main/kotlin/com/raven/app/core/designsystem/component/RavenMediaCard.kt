package com.raven.app.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.MediaItem

/**
 * Netflix-style Top-10 ranked video card displaying an oversized tabular rank numeral (`1`–`10`)
 * paired with [RavenVideoCard] inside horizontal shelves.
 */
@Composable
fun RavenRankedVideoCard(
    rank: Int,
    item: MediaItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    cardWidth: Dp = item.siteId.shelfCoverWidth(204.dp),
    progressFraction: Float? = null,
    badgeText: String? = null,
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val rankFontSp = minOf(52f, 64f / fontScale).sp
    val poster = item.siteId.usesPosterCover
    val rankMinWidth = if (rank >= 10) 56.dp else 34.dp
    val rankBrush = remember(colors.inkPrimary, colors.inkSecondary, colors.inkQuaternary, reduceTransparency) {
        if (reduceTransparency) {
            null
        } else {
            Brush.verticalGradient(
                0f to colors.inkPrimary.copy(alpha = 0.96f),
                0.56f to colors.inkSecondary.copy(alpha = 0.54f),
                1f to colors.inkQuaternary.copy(alpha = 0.20f),
            )
        }
    }

    Row(
        modifier = modifier.testTag("raven_ranked_card_$rank"),
        verticalAlignment = if (poster) Alignment.CenterVertically else Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .widthIn(min = rankMinWidth)
                .then(if (poster) Modifier else Modifier.height(cardWidth / RavenFormatters.VIDEO_ASPECT_RATIO)),
            contentAlignment = Alignment.BottomEnd,
        ) {
            val baseRankStyle = MaterialTheme.typography.displayLarge.tabular().copy(
                fontSize = rankFontSp,
                lineHeight = rankFontSp,
                fontWeight = FontWeight.Black,
                letterSpacing = (-2).sp,
                shadow = Shadow(
                    color = colors.canvas,
                    offset = Offset(2f, 2f),
                    blurRadius = 6f,
                ),
            )
            Text(
                text = rank.coerceAtLeast(1).toString(),
                style = if (rankBrush != null) baseRankStyle.copy(brush = rankBrush) else baseRankStyle.copy(color = colors.inkPrimary.copy(alpha = 0.88f)),
                maxLines = 1,
                softWrap = false,
            )
        }

        RavenVideoCard(
            item = item,
            onClick = onClick,
            onLongClick = onLongClick,
            progressFraction = progressFraction,
            badgeText = badgeText,
            modifier = Modifier.width(cardWidth),
        )
    }
}
