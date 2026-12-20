package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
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
    compactSpotlight: Boolean = false,
    actions: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        if (compactSpotlight || item.siteId.usesPosterCover || !item.kind.isVideo) {
            PosterHero(item, ambient, hasControls, maxPills, compactSpotlight, pageOffset, actions)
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
        Modifier.matchParentSize().ambientHeroGlow(
            tint = ambient.tint,
            alpha = RavenMotion.clampAmbientGlowAlpha(ambient.glowAlpha),
            pageIndex = ambient.pageIndex,
        ),
    ) {
        Box(Modifier.heroScrim(140.dp).background(topScrim))
        Box(Modifier.align(Alignment.BottomCenter).heroScrim(height * 0.72f).background(bottomScrim))
    }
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
            .statusBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 60.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Inline),
    ) {
        HeroSummary(item, maxPills, compact = false, maxLines = 2)
        actions()
    }
}

@Composable
private fun PosterHero(
    item: MediaItem,
    ambient: HeroAmbientConfig,
    hasControls: Boolean,
    maxPills: Int,
    compactSpotlight: Boolean,
    pageOffset: () -> Float?,
    actions: @Composable () -> Unit,
) {
    val colors = LocalRavenColors.current
    val baseBg = if (compactSpotlight) colors.surface1 else colors.canvas
    val scrimBrush = remember(ambient.tint, baseBg, compactSpotlight) {
        Brush.verticalGradient(
            0f to ambient.tint.copy(alpha = if (compactSpotlight) 0.16f else 0.18f),
            0.52f to baseBg.copy(alpha = if (compactSpotlight) 0.78f else 0.84f),
            1f to baseBg.copy(alpha = 0.96f),
        )
    }
    Box(modifier = Modifier.fillMaxSize().background(baseBg)) {
        RavenImage(
            url = item.coverUrl,
            siteId = item.siteId,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().graphicsLayer { alpha = if (compactSpotlight) 0.22f else 0.26f },
        )
        Box(modifier = Modifier.fillMaxSize().background(scrimBrush))
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .then(if (compactSpotlight) Modifier else Modifier.statusBarsPadding())
                .padding(
                    start = 16.dp,
                    end = 16.dp,
                    top = if (compactSpotlight) 16.dp else 60.dp,
                    bottom = if (hasControls) 52.dp else 16.dp,
                )
                .heroPageLayer(pageOffset) { offset ->
                    alpha = RavenMotion.computeHeroPageTransform(offset).contentAlpha
                },
        ) {
            val scale = LocalDensity.current.fontScale
            val stack = maxWidth < 448.dp * scale && maxHeight >= 144.dp
            val coverLimit = maxWidth * 0.40f
            Column(verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item)) {
                PosterSummary(
                    item, maxPills, compactSpotlight,
                    coverMaxWidth = coverLimit,
                    modifier = Modifier.weight(1f),
                    inlineActions = if (stack) null else actions,
                )
                if (stack) actions()
            }
        }
    }
}

@Composable
private fun PosterSummary(
    item: MediaItem,
    maxPills: Int,
    compact: Boolean,
    coverMaxWidth: Dp,
    modifier: Modifier,
    inlineActions: (@Composable () -> Unit)?,
) {
    val colors = LocalRavenColors.current
    val aspect = if (item.kind.isAudio) 1f else item.coverAspectRatio?.takeIf { it in 0.62f..1.45f } ?: 0.72f
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RavenSpacing.GridRow),
    ) {
        RavenImage(
            url = item.coverUrl,
            siteId = item.siteId,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .widthIn(max = coverMaxWidth)
                .aspectRatio(aspect, matchHeightConstraintsFirst = true)
                .clip(RavenShapes.CardShape)
                .background(colors.surface2)
                .border(0.65.dp, colors.lightRimTop, RavenShapes.CardShape),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(RavenSpacing.Inline),
        ) {
            HeroSummary(
                item, minOf(maxPills, 2), compact,
                maxLines = if (compact) 2 else 3,
                date = item.dateLabel.takeUnless { compact },
            )
            inlineActions?.invoke()
        }
    }
}

@Composable
private fun ColumnScope.HeroSummary(
    item: MediaItem,
    maxPills: Int,
    compact: Boolean,
    maxLines: Int,
    date: String? = null,
) {
    val type = MaterialTheme.typography
    val colors = LocalRavenColors.current
    val density = LocalDensity.current
    val pills = remember(item, maxPills) { heroMetadata(item).take(maxPills) }
    // Measure after reserving the actions and top bar. The title gets the last available line.
    BoxWithConstraints(Modifier.weight(1f, fill = false)) {
        val headlineHeight = with(density) { type.headlineMedium.lineHeight.toDp() }
        val titleStyle = if (compact || maxHeight < headlineHeight) {
            type.titleLarge.copy(fontWeight = FontWeight.Bold)
        } else type.headlineMedium
        val line = with(density) { titleStyle.lineHeight.toDp() }
        val metadata = with(density) { RavenTabularTextStyle.lineHeight.toDp() } + 6.dp + RavenSpacing.Inline
        val showMetadata = pills.isNotEmpty() && maxHeight >= line + metadata
        val budget = if (showMetadata) maxHeight - metadata else maxHeight
        val lines = (budget / line).toInt().coerceIn(1, maxLines)
        val dateHeight = with(density) { type.bodyMedium.lineHeight.toDp() } + RavenSpacing.Inline
        Column(verticalArrangement = Arrangement.spacedBy(RavenSpacing.Inline)) {
            if (showMetadata) HeroMetadataRow(pills)
            RavenTextReveal(
                text = item.title,
                revealKey = item.compositeKey,
                style = titleStyle.copy(lineBreak = LineBreak.Heading),
                color = colors.inkPrimary,
                maxLines = lines,
                overflow = TextOverflow.Ellipsis,
            )
            if (!date.isNullOrBlank() && budget >= line * lines + dateHeight) {
                Text(date, style = type.bodyMedium, color = colors.inkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private fun Modifier.heroPageLayer(
    pageOffset: () -> Float?,
    transform: GraphicsLayerScope.(Float) -> Unit,
): Modifier = graphicsLayer {
    pageOffset()?.let { transform(it) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HeroMetadataRow(pills: List<String>) {
    val colors = LocalRavenColors.current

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
