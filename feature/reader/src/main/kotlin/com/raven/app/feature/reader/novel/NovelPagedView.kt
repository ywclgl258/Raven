package com.raven.app.feature.reader.novel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.model.NovelAnnotation
import com.raven.app.core.database.model.NovelReadingDirection
import com.raven.app.core.database.model.NovelTypographySettings
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.RAVEN_LONGFORM_MAX_WIDTH
import com.raven.app.core.designsystem.theme.NovelReaderPalette
import com.raven.app.core.model.NovelChapterContent
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NovelPagedContentView(
    content: NovelChapterContent,
    typography: NovelTypographySettings,
    palette: NovelReaderPalette,
    fontFamily: FontFamily = FontFamily.Default,
    annotationState: NovelAnnotationState,
    pager: NovelPagerControl,
    actions: NovelPagedActions,
) {
    val rtl = typography.readingDirection == NovelReadingDirection.PAGED_RTL
    val scope = rememberCoroutineScope()
    val motionReduced = LocalMotionReduced.current
    val effectiveAnimation = if (motionReduced) NovelPageAnimation.NONE else pager.pageAnimation
    val stableInsets = WindowInsets.statusBarsIgnoringVisibility
        .union(WindowInsets.navigationBarsIgnoringVisibility)
        .union(WindowInsets.displayCutout)
        .asPaddingValues()
    val topPadding = stableInsets.calculateTopPadding() + 16.dp
    val bottomPadding = stableInsets.calculateBottomPadding() + 28.dp
    BoxWithConstraints(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        // v4.0: long-form reading copy caps its line measure at 65ch on wide screens.
        val pageWidth = maxWidth.coerceAtMost(RAVEN_LONGFORM_MAX_WIDTH)
        val availWidth = (pageWidth.value - typography.horizontalMarginDp * 2f).coerceAtLeast(120f)
        val availHeight = (maxHeight.value - topPadding.value - bottomPadding.value).coerceAtLeast(180f)
        val charsPerLine = (availWidth / (typography.fontSizeSp * 1.04f)).toInt().coerceAtLeast(10)
        val lineHeightDp = typography.fontSizeSp * typography.lineHeight
        val linesPerPage = (availHeight / lineHeightDp).toInt().coerceAtLeast(4)
        val gapLines = (typography.paragraphSpacingDp / lineHeightDp).coerceAtLeast(0.25f)
        val pages = remember(content.chapterId, charsPerLine, linesPerPage, typography.paragraphIndentChars, gapLines) {
            paginateNovelContent(content.title, content.blocks, charsPerLine, linesPerPage, typography.paragraphIndentChars, gapLines)
        }
        val initialPage = remember(content.chapterId, pages.size) { findPageIndexForBlock(pages, pager.initialBlockIndex) }
        val pagerState = rememberPagerState(initialPage = initialPage, pageCount = { pages.size })
        val stepPage: (Int) -> Unit = { step ->
            val target = pagerState.currentPage + step
            when {
                target < 0 -> actions.onPrevChapter()
                target >= pages.size -> actions.onNextChapter()
                effectiveAnimation == NovelPageAnimation.NONE ->
                    scope.launch { pagerState.scrollToPage(target) }
                else -> scope.launch { pagerState.animateScrollToPage(target) }
            }
        }
        NovelPagedEffects(pagerState, pages, pager.pageStepEvents, pager.pageJumpEvents, stepPage, actions.onProgressChanged, actions.onPageSettled)
        NovelPagedJumpEffect(pagerState, pages, annotationState.jumpTarget, actions.onConsumeJump)
        NovelPagedTapLayer(rtl = rtl, pageCount = pages.size, stepPage = stepPage, onToggleChrome = actions.onToggleChrome) {
            NovelPagePager(
                pagerState = pagerState,
                rtl = rtl,
                pages = pages,
                content = content,
                typography = typography,
                palette = palette,
                fontFamily = fontFamily,
                pageAnimation = effectiveAnimation,
                onOpenImage = actions.onOpenImage,
                annotations = annotationState.annotations,
                annotationTarget = annotationState.annotationTarget,
                onLongPressParagraph = actions.onLongPressParagraph,
                topPadding = topPadding,
                bottomPadding = bottomPadding,
            )
        }
    }
}

/**
 * Paged body with the requested transition:
 * - [NovelPageAnimation.SLIDE] uses the native pager drag offset (pages track the finger).
 * - [NovelPageAnimation.FADE] pins pages in place and cross-fades by drag progress.
 * - [NovelPageAnimation.NONE] pins pages and shows only the settled page (instant swap).
 */
@Composable
private fun NovelPagePager(
    pagerState: PagerState,
    rtl: Boolean,
    pages: List<NovelReaderPage>,
    content: NovelChapterContent,
    typography: NovelTypographySettings,
    palette: NovelReaderPalette,
    fontFamily: FontFamily,
    pageAnimation: NovelPageAnimation,
    onOpenImage: (String) -> Unit,
    annotations: List<NovelAnnotation>,
    annotationTarget: NovelSelection?,
    onLongPressParagraph: ((NovelSelection) -> Unit)?,
    topPadding: Dp,
    bottomPadding: Dp,
) {
    if (pageAnimation == NovelPageAnimation.SLIDE) {
        HorizontalPager(state = pagerState, reverseLayout = rtl, modifier = Modifier.fillMaxSize()) { pageIdx ->
            NovelSinglePageBody(
                pages[pageIdx], pageIdx == 0, content, typography, palette, onOpenImage, fontFamily,
                annotations, annotationTarget, onLongPressParagraph, topPadding, bottomPadding,
            )
        }
        return
    }
    val crossfade = pageAnimation == NovelPageAnimation.FADE
    HorizontalPager(state = pagerState, reverseLayout = rtl, modifier = Modifier.fillMaxSize()) { pageIdx ->
        Box(
            modifier = Modifier.fillMaxSize().graphicsLayer {
                val offset = resolveNovelPageOffset(
                    currentPage = pagerState.currentPage,
                    pageIndex = pageIdx,
                    currentPageOffsetFraction = pagerState.currentPageOffsetFraction,
                )
                translationX = resolveNovelPageTranslationX(offset, size.width, rtl)
                alpha = if (crossfade) (1f - kotlin.math.abs(offset)).coerceIn(0f, 1f)
                else if (pageIdx == pagerState.currentPage) 1f else 0f
            },
        ) {
            NovelSinglePageBody(
                pages[pageIdx], pageIdx == 0, content, typography, palette, onOpenImage, fontFamily,
                annotations, annotationTarget, onLongPressParagraph, topPadding, bottomPadding,
            )
        }
    }
}

@Composable
private fun NovelPagedEffects(
    pagerState: PagerState,
    pages: List<NovelReaderPage>,
    pageStepEvents: SharedFlow<Int>,
    pageJumpEvents: SharedFlow<Int>,
    onStepPage: (Int) -> Unit,
    onProgressChanged: (Int, Int, Int, Int) -> Unit,
    onPageSettled: () -> Unit,
) {
    LaunchedEffect(pageJumpEvents, pages.size) {
        pageJumpEvents.collectLatest { page -> pagerState.scrollToPage(page.coerceIn(0, pages.lastIndex)) }
    }
    LaunchedEffect(pageStepEvents, pages.size) {
        pageStepEvents.collectLatest { step -> onStepPage(step) }
    }
    LaunchedEffect(pagerState, pages) {
        snapshotFlow { pagerState.currentPage }.collectLatest { page ->
            val firstBlock = pages.getOrNull(page)?.items?.firstOrNull()?.blockIndex ?: 0
            val pct = if (pages.size <= 1) 100 else (((page + 1).toFloat() / pages.size) * 100f).roundToInt()
            onProgressChanged(firstBlock, pct, page, pages.size)
        }
    }
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collectLatest { onPageSettled() }
    }
}

/** Scrolls to the page holding a jumped annotation block, once per [NovelJumpTarget.token]. */
@Composable
private fun NovelPagedJumpEffect(
    pagerState: PagerState,
    pages: List<NovelReaderPage>,
    target: NovelJumpTarget?,
    onConsume: () -> Unit,
) {
    LaunchedEffect(target?.token, pages.size) {
        val jump = target ?: return@LaunchedEffect
        pagerState.scrollToPage(findPageIndexForBlock(pages, jump.blockIndex).coerceIn(0, pages.lastIndex.coerceAtLeast(0)))
        onConsume()
    }
}

@Composable
private fun NovelSinglePageBody(
    page: NovelReaderPage,
    isFirstPage: Boolean,
    content: NovelChapterContent,
    typography: NovelTypographySettings,
    palette: NovelReaderPalette,
    onOpenImage: (String) -> Unit,
    fontFamily: FontFamily = FontFamily.Default,
    annotations: List<NovelAnnotation> = emptyList(),
    annotationTarget: NovelSelection? = null,
    onLongPressParagraph: ((NovelSelection) -> Unit)? = null,
    topPadding: Dp = 20.dp,
    bottomPadding: Dp = 28.dp,
) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .widthIn(max = RAVEN_LONGFORM_MAX_WIDTH)
                .fillMaxWidth()
                .padding(
                start = typography.horizontalMarginDp.dp,
                end = typography.horizontalMarginDp.dp,
                top = topPadding,
                bottom = bottomPadding,
            ),
        verticalArrangement = Arrangement.spacedBy(typography.paragraphSpacingDp.dp),
    ) {
        if (isFirstPage) {
            Text(content.title, style = MaterialTheme.typography.headlineSmall, fontFamily = fontFamily, color = palette.inkPrimary)
        }
        page.items.forEach { item ->
            NovelContentBlockView(
                item.block, item.textOverride, typography, palette,
                isTtsActive = false, siteId = content.siteId, onOpenImage = onOpenImage, fontFamily = fontFamily,
                annotations = annotations.forBlock(item.blockIndex),
                selection = annotationTarget?.takeIf { it.blockIndex == item.blockIndex },
                onLongPressParagraph = onLongPressParagraph,
                charOffset = item.charOffset,
                blockIndex = item.blockIndex,
            )
        }
    }
    }
}

/**
 * Visual page offset of [pageIndex] relative to the settled page. In PAGED_RTL the pager lays
 * pages out right-to-left, so [resolveNovelPageTranslationX] mirrors it; otherwise a fade or
 * instant swap flies out in the wrong direction.
 */
internal fun resolveNovelPageOffset(
    currentPage: Int,
    pageIndex: Int,
    currentPageOffsetFraction: Float,
): Float = (currentPage - pageIndex) + currentPageOffsetFraction

internal fun resolveNovelPageTranslationX(offset: Float, widthPx: Float, rtl: Boolean): Float =
    if (rtl) -offset * widthPx else offset * widthPx
