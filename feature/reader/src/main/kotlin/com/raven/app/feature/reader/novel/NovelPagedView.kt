package com.raven.app.feature.reader.novel

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.raven.app.core.database.model.NovelReadingDirection
import com.raven.app.core.database.model.NovelTypographySettings
import com.raven.app.core.designsystem.theme.NovelReaderPalette
import com.raven.app.core.model.NovelChapterContent
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
internal fun NovelPagedContentView(
    content: NovelChapterContent,
    typography: NovelTypographySettings,
    palette: NovelReaderPalette,
    initialBlockIndex: Int,
    pageStepEvents: SharedFlow<Int>,
    pageJumpEvents: SharedFlow<Int>,
    onToggleChrome: () -> Unit,
    onProgressChanged: (blockIndex: Int, percent: Int, page: Int, totalPages: Int) -> Unit,
    onOpenImage: (String) -> Unit,
    onPrevChapter: () -> Unit,
    onNextChapter: () -> Unit,
) {
    val rtl = typography.readingDirection == NovelReadingDirection.PAGED_RTL
    val scope = rememberCoroutineScope()
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val availWidth = (maxWidth.value - typography.horizontalMarginDp * 2f).coerceAtLeast(120f)
        val availHeight = (maxHeight.value - 92f).coerceAtLeast(180f)
        val charsPerLine = (availWidth / (typography.fontSizeSp * 1.04f)).toInt().coerceAtLeast(10)
        val lineHeightDp = typography.fontSizeSp * typography.lineHeight
        val linesPerPage = (availHeight / lineHeightDp).toInt().coerceAtLeast(4)
        val gapLines = (typography.paragraphSpacingDp / lineHeightDp).coerceAtLeast(0.25f)
        val pages = remember(content.chapterId, charsPerLine, linesPerPage, typography.paragraphIndentChars, gapLines) {
            paginateNovelContent(content.title, content.blocks, charsPerLine, linesPerPage, typography.paragraphIndentChars, gapLines)
        }
        val initialPage = remember(content.chapterId, pages.size) { findPageIndexForBlock(pages, initialBlockIndex) }
        val pagerState = rememberPagerState(initialPage = initialPage, pageCount = { pages.size })
        val stepPage: (Int) -> Unit = { step ->
            val target = pagerState.currentPage + step
            when {
                target < 0 -> onPrevChapter()
                target >= pages.size -> onNextChapter()
                else -> scope.launch { pagerState.animateScrollToPage(target) }
            }
        }
        NovelPagedEffects(pagerState, pages, pageStepEvents, pageJumpEvents, stepPage, onProgressChanged)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(rtl, pages.size) {
                    detectTapGestures { offset ->
                        val ratio = offset.x / size.width.coerceAtLeast(1)
                        when {
                            ratio < 0.30f -> stepPage(if (rtl) 1 else -1)
                            ratio > 0.70f -> stepPage(if (rtl) -1 else 1)
                            else -> onToggleChrome()
                        }
                    }
                },
        ) {
            HorizontalPager(state = pagerState, reverseLayout = rtl, modifier = Modifier.fillMaxSize()) { pageIdx ->
                NovelSinglePageBody(pages[pageIdx], pageIdx == 0, content, typography, palette, onOpenImage)
            }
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
}

@Composable
private fun NovelSinglePageBody(
    page: NovelReaderPage,
    isFirstPage: Boolean,
    content: NovelChapterContent,
    typography: NovelTypographySettings,
    palette: NovelReaderPalette,
    onOpenImage: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = typography.horizontalMarginDp.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(typography.paragraphSpacingDp.dp),
    ) {
        if (isFirstPage) Text(content.title, style = MaterialTheme.typography.headlineSmall, color = palette.inkPrimary)
        page.items.forEach { item ->
            NovelContentBlockView(item.block, item.textOverride, typography, palette, isTtsActive = false, siteId = content.siteId, onOpenImage = onOpenImage)
        }
    }
}
