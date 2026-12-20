package com.raven.app.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularTextStyle
import com.raven.app.core.model.MediaItem

@Composable
fun BoxScope.RavenPosterOverlay(
    badge: String?,
    cornerLabel: String = "",
    progress: Float? = null,
) {
    val showProgress = progress != null && progress.isFinite() && progress > 0f
    if (!badge.isNullOrBlank()) {
        OverlayMicroBadge(badge, Modifier.align(Alignment.TopStart).padding(8.dp))
    }
    if (cornerLabel.isNotBlank()) {
        OverlayMicroBadge(
            cornerLabel,
            Modifier.align(Alignment.BottomEnd).padding(end = 8.dp, bottom = if (showProgress) 14.dp else 8.dp),
        )
    }
    if (showProgress) {
        RavenCrimsonProgressBar(
            fraction = progress,
            trackHeight = 3.dp,
            modifier = Modifier.align(Alignment.BottomCenter)
                .padding(start = 8.dp, end = 8.dp, bottom = 6.dp)
                .clip(RavenShapes.PillShape),
        )
    }
}

@Composable
internal fun OverlayMicroBadge(
    text: String,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val canvasColor = colors.canvas
    val surface2Color = colors.surface2
    val outlineColor = colors.outlineSubtle
    Box(
        modifier = modifier
            .drawWithCache {
                val radius = size.height * 0.5f
                val corner = CornerRadius(radius, radius)
                val strokePx = (if (reduceTransparency) 1.dp else 0.55.dp).toPx()
                val half = strokePx * 0.5f
                val rimSize = Size(
                    width = (size.width - strokePx).coerceAtLeast(0f),
                    height = (size.height - strokePx).coerceAtLeast(0f),
                )
                val rimCorner = CornerRadius((radius - half).coerceAtLeast(0f))
                val fillBrush = if (reduceTransparency) {
                    SolidColor(surface2Color)
                } else {
                    Brush.verticalGradient(
                        0f to canvasColor.copy(alpha = 0.64f),
                        0.48f to canvasColor.copy(alpha = 0.72f),
                        1f to canvasColor.copy(alpha = 0.80f),
                    )
                }
                val sheenBrush = if (reduceTransparency) {
                    null
                } else {
                    Brush.verticalGradient(
                        0f to Color.White.copy(alpha = 0.11f),
                        0.55f to Color.Transparent,
                    )
                }
                val rimBrush = if (reduceTransparency) {
                    SolidColor(outlineColor)
                } else {
                    Brush.linearGradient(
                        0f to Color.White.copy(alpha = 0.36f),
                        0.45f to Color.White.copy(alpha = 0.08f),
                        1f to Color.White.copy(alpha = 0.20f),
                    )
                }
                onDrawBehind {
                    drawRoundRect(brush = fillBrush, cornerRadius = corner)
                    sheenBrush?.let { drawRoundRect(brush = it, cornerRadius = corner) }
                    if (rimSize.width > 0f && rimSize.height > 0f) {
                        drawRoundRect(
                            brush = rimBrush,
                            topLeft = Offset(half, half),
                            size = rimSize,
                            cornerRadius = rimCorner,
                            style = Stroke(width = strokePx),
                        )
                    }
                }
            }
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            style = RavenTabularTextStyle.copy(fontWeight = FontWeight.SemiBold),
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

internal fun buildMediaMetadataLine(item: MediaItem): String = buildList {
    item.author?.name?.takeIf { it.isNotBlank() }?.let { add(it) }
    val views = RavenFormatters.formatCount(item.views)
    if (views.isNotEmpty()) add("$views 次")
    item.dateLabel?.let(::compactMediaDateLabel)?.takeIf { it.isNotBlank() }?.let { add(it) }
    item.language?.takeIf { it.isNotBlank() }?.let { add(it) }
}.take(2).joinToString(" · ")

/**
 * Strips noisy server seconds & timezone suffixes (`2026-06-19 13:58:00-05` -> `2026-06-19`)
 * in O(1) without Regex while leaving human-readable relative labels (`3 天前`) untouched.
 */
internal fun compactMediaDateLabel(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.length <= 10) return trimmed
    val sep1 = trimmed[4]
    val sep2 = trimmed[7]
    val isIsoPrefix = (sep1 == '-' || sep1 == '/') && sep1 == sep2 &&
        trimmed[0].isDigit() && trimmed[1].isDigit() && trimmed[2].isDigit() && trimmed[3].isDigit() &&
        trimmed[5].isDigit() && trimmed[6].isDigit() && trimmed[8].isDigit() && trimmed[9].isDigit()
    if (!isIsoPrefix) return trimmed
    val boundary = trimmed[10]
    if ((boundary == ' ' || boundary == 'T' || boundary == 't') && trimmed.getOrNull(11)?.isDigit() == true) {
        val dateOnly = trimmed.substring(0, 10)
        return if (sep1 == '/') dateOnly.replace('/', '-') else dateOnly
    }
    return trimmed
}
