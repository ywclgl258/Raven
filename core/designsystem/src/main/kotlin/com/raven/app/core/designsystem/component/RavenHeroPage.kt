package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.designsystem.theme.RavenTabularTextStyle
import com.raven.app.core.designsystem.theme.ambientHeroGlow
import com.raven.app.core.model.MediaItem

internal data class HeroAmbientConfig(
    val tint: Color,
    val glowAlpha: Float,
    val pageIndex: Int = 0,
)

@Composable
internal fun HeroPage(
    item: MediaItem,
    height: Dp,
    hasControls: Boolean,
    maxPills: Int,
    ambient: HeroAmbientConfig,
    pageOffset: () -> Float?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        if (item.siteId.usesPosterCover) {
            PosterHero(item, ambient, hasControls, pageOffset, actions)
            return@Box
        }
        RavenImage(
            url = item.coverUrl,
            siteId = item.siteId,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().heroPageLayer(pageOffset) { offset ->
                val transform = RavenMotion.computeHeroPageTransform(offset)
                translationX = transform.parallaxFraction * size.width
                scaleX = transform.artworkScale
                scaleY = transform.artworkScale
            },
        )
        HeroScrims(height, ambient)
        HeroForeground(
            item = item,
            maxPills = maxPills,
            bottomPadding = if (hasControls) 52.dp else 20.dp,
            pageOffset = pageOffset,
            modifier = Modifier.align(Alignment.BottomStart),
            actions = actions,
        )
    }
}

@Composable
private fun BoxScope.HeroScrims(height: Dp, ambient: HeroAmbientConfig) {
    val colors = LocalRavenColors.current
    val topScrim = remember(colors.canvas, colors.scrimTop) {
        Brush.verticalGradient(colors = listOf(colors.canvas.copy(alpha = 0.65f), colors.scrimTop))
    }
    val bottomScrim = remember(colors.scrimTop, colors.canvas, colors.scrimBottom) {
        // v4.0: >= 5 stop eased hero bottom fade to avoid OLED banding.
        Brush.verticalGradient(
            colorStops = arrayOf(
                0.0f to colors.scrimTop,
                0.16f to colors.canvas.copy(alpha = 0.18f),
                0.42f to colors.canvas.copy(alpha = 0.52f),
                0.72f to colors.canvas.copy(alpha = 0.86f),
                1.0f to colors.scrimBottom,
            ),
        )
    }
    Box(
        modifier = Modifier
            .heroScrim(140.dp)
            .align(Alignment.TopCenter)
            .ambientHeroGlow(
                tint = ambient.tint,
                alpha = RavenMotion.clampAmbientGlowAlpha(ambient.glowAlpha),
                pageIndex = ambient.pageIndex,
            )
            .background(brush = topScrim),
    )
    Box(
        modifier = Modifier
            .heroScrim(height * 0.72f)
            .align(Alignment.BottomCenter)
            .background(brush = bottomScrim),
    )
}

private fun Modifier.heroScrim(height: Dp): Modifier = fillMaxWidth().height(height)

@Composable
private fun HeroForeground(
    item: MediaItem,
    maxPills: Int,
    bottomPadding: Dp,
    pageOffset: () -> Float?,
    modifier: Modifier = Modifier,
    actions: @Composable () -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .heroPageLayer(pageOffset) { offset ->
                alpha = RavenMotion.computeHeroPageTransform(offset).contentAlpha
                translationX = offset.coerceIn(-1f, 1f) * size.width * 0.05f
            }
            .padding(start = 16.dp, end = 16.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        HeroMetadataRow(item, maxPills)
        HeroTitle(item, maxLines = 2)
        actions()
    }
}

@Composable
private fun PosterHero(
    item: MediaItem,
    ambient: HeroAmbientConfig,
    hasControls: Boolean,
    pageOffset: () -> Float?,
    actions: @Composable () -> Unit,
) {
    val colors = LocalRavenColors.current
    val backdropBrush = remember(ambient.tint, colors.canvas) {
        Brush.linearGradient(listOf(ambient.tint.copy(alpha = 0.28f), colors.canvas))
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(backdropBrush)
            .statusBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 60.dp, bottom = if (hasControls) 52.dp else 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            modifier = Modifier.weight(1f).fillMaxWidth().heroPageLayer(pageOffset) { offset ->
                alpha = RavenMotion.computeHeroPageTransform(offset).contentAlpha
            },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            RavenCoverFrame(
                siteId = item.siteId,
                url = item.coverUrl,
                coverAspectRatio = item.coverAspectRatio,
                modifier = Modifier.weight(0.45f, fill = false).clip(RavenShapes.CardShape),
            )
            Column(
                modifier = Modifier.weight(0.55f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                HeroTitle(item, maxLines = 4)
                item.dateLabel?.takeIf { it.isNotBlank() }?.let { label ->
                    Text(label, style = MaterialTheme.typography.bodyMedium, color = colors.inkSecondary, maxLines = 1)
                }
            }
        }
        actions()
    }
}

@Composable
private fun HeroTitle(item: MediaItem, maxLines: Int) {
    val titleStyle = MaterialTheme.typography.headlineMedium
    RavenTextReveal(
        text = item.title,
        revealKey = item.compositeKey,
        style = if (item.siteId.usesPosterCover) titleStyle.copy(lineBreak = LineBreak.Heading) else titleStyle,
        color = LocalRavenColors.current.inkPrimary,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

private fun Modifier.heroPageLayer(
    pageOffset: () -> Float?,
    transform: GraphicsLayerScope.(Float) -> Unit,
): Modifier = graphicsLayer {
    pageOffset()?.let { transform(it) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HeroMetadataRow(item: MediaItem, maxPills: Int) {
    val colors = LocalRavenColors.current
    val pills = remember(item, maxPills) { heroMetadata(item).take(maxPills.coerceAtLeast(1)) }
    if (pills.isEmpty()) return

    FlowRow(
        maxLines = 1,
        horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline),
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Tight),
    ) {
        pills.forEach { text ->
            Box(
                modifier = Modifier
                    .clip(RavenShapes.PillShape)
                    .background(colors.badgeBackdrop)
                    .border(0.5.dp, colors.hairline, RavenShapes.PillShape)
                    .padding(horizontal = 9.dp, vertical = 3.dp),
            ) {
                Text(
                    text = text,
                    style = RavenTabularTextStyle,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

internal fun heroMetadata(item: MediaItem): List<String> = buildList {
    val duration = RavenFormatters.formatDuration(item.durationSeconds)
    if (duration.isNotEmpty()) add(duration)
    val pages = RavenFormatters.formatPageCount(item.pageCount)
    if (pages.isNotEmpty()) add(pages)
    item.rating?.takeIf { it > 0f }?.let { add(formatOneDecimal(it) + "★") }
    item.author?.name?.takeIf { it.isNotBlank() }?.let { add(it) }
    val views = RavenFormatters.formatCount(item.views)
    if (views.isNotEmpty()) add("$views 观看")
}

private fun formatOneDecimal(value: Float): String {
    val tenths = kotlin.math.floor(value * 10.0 + 0.5).toInt()
    val whole = tenths / 10
    val frac = tenths % 10
    return "$whole.$frac"
}
