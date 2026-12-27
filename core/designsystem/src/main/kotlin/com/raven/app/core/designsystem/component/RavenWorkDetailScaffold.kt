package com.raven.app.core.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.ravenAmbientArtworkBlur
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenGlassBackdrop
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.LocalSafeCoverMode
import com.raven.app.core.designsystem.theme.RavenGlassGroup
import com.raven.app.core.designsystem.theme.RavenLayout
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.designsystem.theme.ravenGlassBackdropSource
import com.raven.app.core.designsystem.theme.ravenSilkAmbientCanvas
import com.raven.app.core.designsystem.theme.rememberRavenGlassBackdropState
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.WorkLayout
import com.raven.app.core.model.WorkSection

/** The overview occupies one list item on phones and scrolls independently in the leading pane. */
class RavenWorkDetailLayout internal constructor(
    val listState: LazyListState,
    val bodyWidth: Dp,
    internal val overviewWidth: Dp,
    internal val overviewScroll: ScrollState,
) {
    val twoPane: Boolean get() = overviewWidth > 0.dp
}

@Composable
fun RavenWorkDetailScaffold(
    item: MediaItem?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
    notice: @Composable () -> Unit = {},
    content: @Composable BoxScope.(RavenWorkDetailLayout) -> Unit,
) {
    val density = LocalDensity.current
    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val listState = rememberLazyListState()
    val overviewScroll = rememberScrollState()
    val tint = rememberWorkTint(item)
    BoxWithConstraints(modifier.fillMaxSize()) {
        val wide = maxWidth >= RavenLayout.BREAKPOINT_LG_DP.dp && maxHeight >= RavenLayout.HEIGHT_SHORT_MAX_DP.dp
        val leadingWidth = if (wide) (maxWidth * 0.4f).coerceIn(336.dp, 420.dp) else 0.dp
        val threshold = if (item == null || item.coverUrl.isBlank()) {
            96.dp
        } else {
            val headerWidth = (if (wide) leadingWidth else maxWidth) - RavenSpacing.ScreenHorizontal * 2
            val coverHeight = minOf(workCoverHeightLimit(maxHeight), headerWidth / workCoverRatio(item.coverAspectRatio))
            coverHeight.coerceAtLeast(96.dp) + RavenSpacing.Section
        }
        val thresholdPx = with(density) { threshold.toPx() }
        val fraction = rememberRavenTopBarScrollFraction(listState, threshold)
        val scroll = remember(wide, fraction, overviewScroll, thresholdPx) {
            { if (wide) (overviewScroll.value / thresholdPx).coerceIn(0f, 1f) else fraction.value }
        }
        val layout = remember(maxWidth, leadingWidth, listState, overviewScroll) {
            RavenWorkDetailLayout(listState, maxWidth - leadingWidth, leadingWidth, overviewScroll)
        }
        val backdrop = rememberRavenGlassBackdropState()
        val hasAmbientBackdrop = false
        Box(
            Modifier
                .matchParentSize()
                .ravenGlassBackdropSource(backdrop, hasAmbientBackdrop)
                .ravenSilkAmbientCanvas(),
        ) {
            if (tint != null && item != null) {
                WorkAmbientBand(item, tint, statusBar + 56.dp, leadingWidth, scroll)
            }
        }
        // v4.0: one glass group per detail page keeps the live optical regions inside the budget.
        RavenGlassGroup {
            Column(Modifier.fillMaxSize()) {
                CompositionLocalProvider(LocalRavenGlassBackdrop provides if (hasAmbientBackdrop) backdrop else null) {
                    RavenCollapsingLargeTitleTopBar(
                        title = item?.title.orEmpty(),
                        navigationIcon = { RavenBackAction(onClick = onBack) },
                        actions = actions,
                        ambientTint = tint,
                        collapseFractionProvider = scroll,
                    )
                }
                notice()
                Box(Modifier.weight(1f).fillMaxWidth()) { content(layout) }
            }
        }
    }
}

@Composable
private fun rememberWorkTint(item: MediaItem?): Color? {
    if (item == null || item.coverUrl.isBlank() || LocalSafeCoverMode.current) return null
    val reduced = LocalMotionReduced.current || LocalReduceTransparency.current
    val colors = LocalRavenColors.current
    val tint = rememberRavenCoverTint(item.coverUrl, item.siteId, enabled = !reduced, scopeKey = item.compositeKey)
    val animated by animateColorAsState(
        targetValue = tint ?: colors.crimson,
        animationSpec = tween(RavenMotion.PUSH_TRANSITION_DURATION_MS),
        label = "workCoverTint",
    )
    return workAmbientTint(animated, reduced)
}

internal fun workAmbientTint(tint: Color?, reduced: Boolean): Color? = tint?.takeUnless { reduced }

internal fun workAmbientAlpha(scrollFraction: Float): Float =
    if (scrollFraction.isFinite()) (1f - scrollFraction).coerceIn(0f, 1f) else 1f

@Composable
private fun WorkAmbientBand(item: MediaItem, tint: Color, topInset: Dp, leadingWidth: Dp, scroll: () -> Float) {
    val canvas = LocalRavenColors.current.canvas
    Box(Modifier.fillMaxWidth().height(topInset + 420.dp).graphicsLayer { alpha = workAmbientAlpha(scroll()) }) {
        RavenImage(
            url = item.coverUrl,
            siteId = item.siteId,
            showErrorIcon = false,
            modifier = Modifier.fillMaxSize().ravenAmbientArtworkBlur(32.dp).drawWithCache {
                val shade = Brush.verticalGradient(
                    0f to canvas.copy(alpha = 0.72f),
                    0.38f to canvas.copy(alpha = 0.68f),
                    0.74f to canvas.copy(alpha = 0.90f),
                    1f to canvas,
                )
                val glow = Brush.verticalGradient(
                    0f to tint.copy(alpha = 0.08f),
                    0.48f to tint.copy(alpha = RavenMotion.AMBIENT_GLOW_MAX_ALPHA),
                    1f to tint.copy(alpha = 0f),
                )
                val bodyShade = if (leadingWidth == 0.dp) null else Brush.horizontalGradient(
                    colors = listOf(canvas.copy(alpha = 0f), canvas.copy(alpha = 0.82f)),
                    startX = leadingWidth.toPx() * 0.66f,
                    endX = leadingWidth.toPx() * 1.2f,
                )
                onDrawWithContent {
                    drawContent()
                    drawRect(shade)
                    drawRect(glow)
                    if (bodyShade != null) drawRect(bodyShade)
                }
            },
        )
    }
}

@Composable
fun RavenWorkDetailList(
    layout: RavenWorkDetailLayout,
    overview: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = RavenSpacing.ScreenHorizontal,
    itemSpacing: Dp = RavenSpacing.Item,
    wideBody: (@Composable () -> Unit)? = null,
    items: LazyListScope.() -> Unit,
) {
    val top = RavenSpacing.GridRow
    val bottom = RavenSpacing.PageBottom
    Row(modifier.fillMaxSize()) {
        if (layout.twoPane) {
            Column(
                Modifier.width(layout.overviewWidth).fillMaxHeight()
                    .verticalScroll(layout.overviewScroll)
                    .padding(start = horizontalPadding, end = horizontalPadding, top = top, bottom = bottom),
            ) { overview() }
            VerticalDivider(thickness = 0.5.dp, color = LocalRavenColors.current.hairline)
        }
        if (layout.twoPane && wideBody != null) {
            Box(Modifier.weight(1f)) { wideBody() }
        } else {
            Box(Modifier.weight(1f).fillMaxHeight()) {
                LazyColumn(
                    state = layout.listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontalPadding, top, horizontalPadding, bottom),
                    verticalArrangement = Arrangement.spacedBy(itemSpacing),
                ) {
                    if (!layout.twoPane) {
                        item(key = "work_overview", contentType = "work_overview") {
                            Box(Modifier.padding(bottom = (RavenSpacing.Section - itemSpacing).coerceAtLeast(0.dp))) { overview() }
                        }
                    }
                    items()
                }
                RavenScrollToTopButton(
                    listState = layout.listState,
                    modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding()
                        .padding(end = 18.dp, bottom = 96.dp),
                )
            }
        }
    }
}

/** The host supplies the only renderable blocks and their fallback order. */
fun LazyListScope.ravenWorkSections(
    layout: WorkLayout,
    vararg blocks: Pair<WorkSection, LazyListScope.() -> Unit>,
) {
    if (layout.detail == null) {
        blocks.forEach { (_, render) -> render() }
        return
    }
    val renderers = mapOf(*blocks)
    layout.sections(*renderers.keys.toTypedArray()).forEach { renderers.getValue(it).invoke(this) }
}
