package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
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
import kotlin.math.abs
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenDarkTheme
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.MediaItem

/**
 * Pure STATELESS frameless native-aspect-ratio card for comic, photo, and audio masonry grids.
 * Safely clamps aspect ratios via [RavenFormatters.clampAspectRatio] and displays a crisp
 * tabular page-count (or audio duration) pill.
 */
@Composable
fun RavenGalleryCard(
    item: MediaItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    aspectRatioOverride: Float? = null,
    onAspectRatioResolved: ((Float) -> Unit)? = null,
    progressFraction: Float? = null,
    badgeText: String? = null,
    showCaption: Boolean = true,
) {
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    var resolvedRatio by remember(item.compositeKey) { mutableStateOf<Float?>(null) }
    val effectiveRatio = RavenFormatters.clampAspectRatio(
        aspectRatio = aspectRatioOverride ?: resolvedRatio ?: item.coverAspectRatio,
    )
    val cornerLabel = remember(item.kind, item.pageCount, item.durationSeconds) {
        if (item.kind.isAudio) {
            RavenFormatters.formatDuration(item.durationSeconds)
        } else {
            RavenFormatters.formatPageCount(item.pageCount)
        }
    }
    val caption = remember(item, badgeText) { resolveGalleryCardCaption(item, badgeText) }

    Column(
        modifier = modifier
            .semantics(mergeDescendants = true) {}
            .ravenFocusRing(focused = isFocused, shape = RavenShapes.CardShape)
            .ravenSpringPress(interactionSource = interactionSource)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onLongClickLabel = onLongClick?.let { "更多操作" },
                onClick = {
                    feedback.perform(RavenFeedbackEffect.TAP)
                    onClick()
                },
                onLongClick = onLongClick?.let { callback ->
                    {
                        feedback.perform(RavenFeedbackEffect.LONG_PRESS)
                        callback()
                    }
                },
            )
            .testTag("raven_gallery_card_${item.id}"),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        RavenGalleryCardPoster(
            item = item,
            effectiveRatio = effectiveRatio,
            showCaption = showCaption,
            badgeText = badgeText,
            cornerLabel = cornerLabel,
            progressFraction = progressFraction,
            onRatioResolved = { ratio ->
                val clamped = RavenFormatters.clampAspectRatio(ratio)
                if (resolvedRatio == null && abs(effectiveRatio - clamped) <= 0.015f) {
                    onAspectRatioResolved?.invoke(effectiveRatio)
                } else {
                    if (resolvedRatio == null || abs((resolvedRatio ?: effectiveRatio) - clamped) > 0.015f) {
                        resolvedRatio = clamped
                    }
                    onAspectRatioResolved?.invoke(clamped)
                }
            },
        )

        if (showCaption) {
            RavenGalleryCardCaption(caption = caption)
        }
    }
}

@Composable
private fun RavenGalleryCardPoster(
    item: MediaItem,
    effectiveRatio: Float,
    showCaption: Boolean,
    badgeText: String?,
    cornerLabel: String,
    progressFraction: Float?,
    onRatioResolved: (Float) -> Unit,
) {
    val colors = LocalRavenColors.current
    val darkTheme = LocalRavenDarkTheme.current
    val reduceTransparency = LocalReduceTransparency.current
    val hasProgress = progressFraction != null && progressFraction > 0f
    val surfaceLayerMod = rememberPosterSurfaceLayer(darkTheme, reduceTransparency)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(effectiveRatio)
            .then(surfaceLayerMod)
            .background(colors.surface1),
    ) {
        RavenImage(
            url = item.coverUrl,
            siteId = item.siteId,
            contentDescription = if (showCaption) null else item.title,
            contentScale = ContentScale.Crop,
            onAspectRatioResolved = onRatioResolved,
            modifier = Modifier
                .fillMaxSize()
                .posterForegroundFrame(
                    darkTheme = darkTheme,
                    reduceTransparency = reduceTransparency,
                    showBottomVignette = cornerLabel.isNotEmpty() || hasProgress,
                    hairline = colors.hairline,
                    lightRimTop = colors.lightRimTop,
                    outlineSubtle = colors.outlineSubtle,
                ),
        )
        if (!badgeText.isNullOrBlank()) {
            OverlayMicroBadge(text = badgeText, modifier = Modifier.align(Alignment.TopStart).padding(7.5.dp))
        }
        if (cornerLabel.isNotEmpty()) {
            OverlayMicroBadge(
                text = cornerLabel,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 7.5.dp, bottom = if (hasProgress) 13.dp else 7.5.dp),
            )
        }
        if (hasProgress && progressFraction != null) {
            RavenCrimsonProgressBar(
                fraction = progressFraction,
                trackHeight = 3.dp,
                modifier = Modifier.align(Alignment.BottomCenter).padding(start = 8.dp, end = 8.dp, bottom = 6.dp).fillMaxWidth().graphicsLayer { shape = RavenShapes.PillShape; clip = true },
            )
        }
    }
}

@Composable
internal fun rememberPosterSurfaceLayer(darkTheme: Boolean, reduceTransparency: Boolean): Modifier =
    remember(darkTheme, reduceTransparency) {
        if (reduceTransparency) {
            Modifier.graphicsLayer {
                shape = RavenShapes.CardShape
                clip = true
            }
        } else {
            val ambient = Color.Black.copy(alpha = if (darkTheme) 0.48f else 0.10f)
            val spot = Color.Black.copy(alpha = if (darkTheme) 0.64f else 0.16f)
            Modifier.graphicsLayer {
                shadowElevation = (if (darkTheme) 8.dp else 4.dp).toPx()
                shape = RavenShapes.CardShape
                clip = true
                ambientShadowColor = ambient
                spotShadowColor = spot
            }
        }
    }

internal fun Modifier.posterForegroundFrame(
    darkTheme: Boolean,
    reduceTransparency: Boolean,
    showBottomVignette: Boolean,
    hairline: Color,
    lightRimTop: Color,
    outlineSubtle: Color,
): Modifier = drawWithCache {
    val radius = RavenShapes.CardRadius.toPx().coerceIn(0f, size.minDimension * 0.5f)
    val strokePx = (if (reduceTransparency) 1.dp else 0.55.dp).toPx()
    val half = strokePx * 0.5f
    val arcSize = Size((size.width - strokePx).coerceAtLeast(0f), (size.height - strokePx).coerceAtLeast(0f))
    val rimCorner = CornerRadius((radius - half).coerceAtLeast(0f))
    val rimBrush = if (reduceTransparency) {
        SolidColor(outlineSubtle)
    } else {
        Brush.linearGradient(
            0f to if (darkTheme) Color.White.copy(alpha = 0.22f) else lightRimTop,
            0.38f to hairline,
            0.74f to hairline.copy(alpha = hairline.alpha * 0.5f),
            1f to if (darkTheme) Color.White.copy(alpha = 0.11f) else hairline,
        )
    }
    val topH = 22.dp.toPx().coerceAtMost(size.height)
    val botH = 36.dp.toPx().coerceAtMost(size.height)
    val topBrush = if (!reduceTransparency && darkTheme) {
        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.055f), Color.Transparent), startY = 0f, endY = topH)
    } else null
    val botBrush = if (!reduceTransparency && showBottomVignette) {
        Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.34f)), startY = size.height - botH, endY = size.height)
    } else null
    onDrawWithContent {
        drawContent()
        topBrush?.let { drawRect(brush = it, size = Size(size.width, topH)) }
        botBrush?.let { drawRect(brush = it, topLeft = Offset(0f, size.height - botH), size = Size(size.width, botH)) }
        if (arcSize.width > 0f && arcSize.height > 0f) {
            drawRoundRect(brush = rimBrush, topLeft = Offset(half, half), size = arcSize, cornerRadius = rimCorner, style = Stroke(strokePx))
        }
    }
}

@Composable
private fun RavenGalleryCardCaption(caption: GalleryCardCaptionText) {
    val colors = LocalRavenColors.current
    Column(verticalArrangement = Arrangement.spacedBy(2.5.dp)) {
        Text(
            text = caption.title,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold, lineHeight = 19.sp),
            color = colors.inkPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (caption.metadataLine.isNotEmpty()) {
            Text(
                text = caption.metadataLine,
                style = MaterialTheme.typography.labelSmall.tabular(),
                color = colors.inkSecondary.copy(alpha = 0.88f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
