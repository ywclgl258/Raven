package com.raven.app.feature.reader

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.outlined.List
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenFrostedBox
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.media.reader.PanOffset
import com.raven.app.core.media.reader.ReaderGeometry
import com.raven.app.core.model.ReaderFit
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs

/** 阅读器视口层：条漫 / 左翻 / 右翻 / 双页四种渲染视口与条漫条目模型。从 `ReaderScreen.kt` 拆出，包名与 `testTag` 契约不变。 */

internal sealed interface StripFeedEntry {
    val key: String

    sealed interface Page : StripFeedEntry {
        val chapterId: String
        val pageNumber: Int
    }

    data class PrimaryPage(
        override val chapterId: String,
        override val pageNumber: Int,
    ) : Page {
        override val key: String = "strip_page_$pageNumber"
    }

    data class ChapterDivider(
        val chapterId: String,
        val title: String,
        val pageCount: Int,
    ) : StripFeedEntry {
        override val key: String = "strip_sep_$chapterId"
    }

    data class AppendedPage(
        override val chapterId: String,
        override val pageNumber: Int,
    ) : Page {
        override val key: String = "strip_chap_${chapterId}_p_$pageNumber"
    }
}

internal fun resolveStripIndex(entries: List<StripFeedEntry>, chapterId: String?, page: Int): Int {
    return entries.indexOfFirst { entry ->
        entry is StripFeedEntry.Page && (chapterId == null || entry.chapterId == chapterId) && entry.pageNumber == page
    }
}

@Composable
internal fun StripReaderViewport(
    uiState: ReaderUiState,
    events: SharedFlow<ReaderEvent>,
    scrollTouch: StripScrollTouch?,
    onStripProgressChanged: (
        anchorChapterId: String,
        anchorPage: Int,
        visiblePagesByChapter: Map<String, Set<Int>>,
        scrollOffsetPx: Int,
        remainingItemsToBottom: Int,
    ) -> Unit,
    onConsumePendingOffset: () -> Unit,
    onSingleTap: () -> Unit,
    onRetryPage: (chapterMediaId: String, pageNumber: Int) -> Unit,
    onRetryAppendChapter: () -> Unit,
    onInteractionChanged: (Boolean) -> Unit,
    onEndReached: () -> Unit,
    onChapterPullReleased: () -> Unit,
    keyboardZoomSteps: SharedFlow<Float>,
) {
    val colors = LocalRavenColors.current
    val colorFilter = rememberReaderColorFilter(uiState.preferences)
    val pageNumbers = uiState.pageNumbers
    val stripEntries = remember(uiState.mediaId, pageNumbers, uiState.appendedChapters) {
        buildList {
            for (p in pageNumbers) {
                add(StripFeedEntry.PrimaryPage(uiState.mediaId, p))
            }
            for (chapter in uiState.appendedChapters) {
                add(StripFeedEntry.ChapterDivider(chapter.mediaId, chapter.title, chapter.pageNumbers.size))
                for (p in chapter.pageNumbers) {
                    add(StripFeedEntry.AppendedPage(chapter.mediaId, p))
                }
            }
        }
    }
    val appendedChapterMap = remember(uiState.appendedChapters) {
        uiState.appendedChapters.associateBy { it.mediaId }
    }
    val initialIndex = remember(pageNumbers) {
        pageNumbers.indexOf(uiState.currentPage).coerceAtLeast(0)
    }
    val initialOffset = remember(pageNumbers) { uiState.stripScrollOffsetPx.coerceAtLeast(0) }
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = initialIndex,
        initialFirstVisibleItemScrollOffset = initialOffset,
    )

    val motionReduced = LocalMotionReduced.current
    val scope = rememberCoroutineScope()
    var zoom by remember { mutableFloatStateOf(ReaderGeometry.MIN_ZOOM) }
    var pan by remember { mutableStateOf(PanOffset.ZERO) }
    var doubleTapAnimJob by remember { mutableStateOf<Job?>(null) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    val currentOnSingleTap by rememberUpdatedState(onSingleTap)
    val currentOnInteraction by rememberUpdatedState(onInteractionChanged)
    val currentOnStripProgress by rememberUpdatedState(onStripProgressChanged)
    val currentEntries by rememberUpdatedState(stripEntries)
    val currentIsSerialComic by rememberUpdatedState(uiState.isSerialComic)
    val currentCanStopAtSerialEnd by rememberUpdatedState(
        !uiState.isSerialComic ||
            (uiState.hasReachedFinalSerialChapter && uiState.nextStripChapter == null && !uiState.isAppendingNextChapter),
    )
    val isZoomed by remember { derivedStateOf { zoom > ReaderGeometry.MIN_ZOOM + 0.01f } }
    val stripAutoScrollEnabled = scrollTouch != null && !motionReduced && !isZoomed && !uiState.isLoading &&
        !uiState.showReaderTutorial && !uiState.chromeVisible &&
        uiState.activeSheet == ReaderSheet.NONE &&
        uiState.activeQuickPanel == ReaderQuickPanel.NONE && !uiState.isChapterTransitionLoading &&
        uiState.pendingStripRestoreOffsetPx == null
    if (stripAutoScrollEnabled && scrollTouch != null) {
        StripAutoScrollEffect(listState, uiState.preferences.autoScrollSpeedDp, scrollTouch)
    }
    val nextChapter = uiState.nextStripChapter
    val chapterPull = rememberStripChapterPull(
        listState = listState,
        nextChapterId = nextChapter?.id,
        enabled = nextChapter != null && !isZoomed && !uiState.isChapterTransitionLoading &&
            !uiState.isAppendingNextChapter && uiState.activeSheet == ReaderSheet.NONE,
        onRelease = onChapterPullReleased,
    )

    LaunchedEffect(listState) {
        snapshotFlow { isZoomed || listState.isScrollInProgress }.collect { currentOnInteraction(it) }
    }

    LaunchedEffect(keyboardZoomSteps) {
        keyboardZoomSteps.collect { step ->
            doubleTapAnimJob?.cancel()
            zoom = ReaderGeometry.clampZoom(zoom + step)
            pan = clampReaderViewportPan(pan, viewportSize, ReaderFit.WIDTH, zoom)
        }
    }

    // Restore exact pixel offset when returning to STRIP mode or initial resume.
    LaunchedEffect(uiState.pendingStripRestoreOffsetPx, pageNumbers) {
        val pendingOffset = uiState.pendingStripRestoreOffsetPx ?: return@LaunchedEffect
        val idx = pageNumbers.indexOf(uiState.currentPage).coerceAtLeast(0)
        listState.scrollToItem(idx, pendingOffset.coerceAtLeast(0))
        onConsumePendingOffset()
    }

    // Programmatic jump-to-page handler.
    LaunchedEffect(events) {
        events.collect { event ->
            if (event is ReaderEvent.ScrollToPage) {
                val idx = resolveStripIndex(currentEntries, event.chapterId, event.page)
                if (idx >= 0) {
                    doubleTapAnimJob?.cancel()
                    zoom = ReaderGeometry.MIN_ZOOM
                    pan = PanOffset.ZERO
                    listState.scrollToItem(idx, event.scrollOffsetPx.coerceAtLeast(0))
                }
            }
        }
    }

    // Pixel movement within the same visible range does not change the decode window.
    // Report an exact pixel offset when the scroll settles, including a touch or lifecycle pause.
    fun reportStripProgress(leaving: Boolean = false) {
        val entries = currentEntries
        val visible = listState.layoutInfo.visibleItemsInfo
        val byChapter = LinkedHashMap<String, MutableSet<Int>>()
        var anchorOffset = 0
        for (item in visible) {
            val page = entries.getOrNull(item.index) as? StripFeedEntry.Page ?: continue
            if (byChapter.isEmpty()) {
                anchorOffset = (listState.layoutInfo.viewportStartOffset - item.offset).coerceAtLeast(0)
            }
            byChapter.getOrPut(page.chapterId) { LinkedHashSet() }.add(page.pageNumber)
        }
        val anchor = byChapter.entries.firstOrNull() ?: return
        val lastIndex = visible.lastOrNull()?.index ?: return
        val remaining = if (leaving) Int.MAX_VALUE else (entries.lastIndex - lastIndex).coerceAtLeast(0)
        currentOnStripProgress(anchor.key, anchor.value.first(), byChapter, anchorOffset, remaining)
    }

    LaunchedEffect(listState, stripEntries, nextChapter?.id) {
        snapshotFlow {
            val visible = listState.layoutInfo.visibleItemsInfo
            visible.firstOrNull()?.index to visible.lastOrNull()?.index
        }.collect { reportStripProgress() }
    }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (!scrolling) reportStripProgress()
        }
    }
    DisposableEffect(listState) {
        onDispose { reportStripProgress(leaving = true) }
    }

    // Observe the settled final frame too: an automatic scroll releases its mutation at the edge.
    LaunchedEffect(listState, stripEntries, scrollTouch) {
        snapshotFlow {
            val totalCount = listState.layoutInfo.totalItemsCount
            totalCount > 0 &&
                (listState.isScrollInProgress || scrollTouch != null) &&
                !listState.canScrollForward &&
                (listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) >= totalCount - 1
        }.collect { atEnd ->
            // When smooth auto-scroll reaches the chapter bottom, invoke onEndReached so serial
            // comics seamlessly append the next chapter instead of stalling forever at the footer.
            if (atEnd && (currentCanStopAtSerialEnd || scrollTouch != null)) onEndReached()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
            .nestedScroll(chapterPull)
            .onSizeChanged { viewportSize = it }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { currentOnSingleTap() },
                    onDoubleTap = {
                        doubleTapAnimJob?.cancel()
                        val startZoom = zoom
                        val startPan = pan
                        val nextZoom = ReaderGeometry.toggleDoubleTapZoom(startZoom)
                        val targetPan = if (nextZoom <= ReaderGeometry.MIN_ZOOM) PanOffset.ZERO else startPan
                        if (motionReduced) {
                            zoom = nextZoom
                            pan = targetPan
                        } else {
                            doubleTapAnimJob = scope.launch {
                                val progress = Animatable(0f)
                                progress.animateTo(
                                    targetValue = 1f,
                                    animationSpec = RavenMotion.interactiveSpringSpec(),
                                ) {
                                    val t = value
                                    zoom = startZoom + (nextZoom - startZoom) * t
                                    pan = PanOffset(
                                        x = startPan.x + (targetPan.x - startPan.x) * t,
                                        y = startPan.y + (targetPan.y - startPan.y) * t,
                                    )
                                }
                            }
                        }
                    },
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    doubleTapAnimJob?.cancel()
                    var gestureActive = false
                    val touchSlop = viewConfiguration.touchSlop
                    var accumZoom = 1f
                    var accumPanX = 0f
                    var accumPanY = 0f

                    do {
                        val event = awaitPointerEvent()
                        val canceled = event.changes.any { it.isConsumed }
                        if (!canceled) {
                            val pointers = event.changes.count { it.pressed }
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            if (!gestureActive) {
                                accumZoom *= zoomChange
                                accumPanX += panChange.x
                                accumPanY += panChange.y
                                val centroidSize = event.calculateCentroidSize(useCurrent = false)
                                val zoomMotion = abs(1f - accumZoom) * centroidSize
                                val panMotion = kotlin.math.hypot(accumPanX, accumPanY)
                                if (pointers >= 2 && (zoomMotion > touchSlop || abs(1f - accumZoom) > 0.03f)) {
                                    gestureActive = true
                                } else if (zoom > ReaderGeometry.MIN_ZOOM + 0.01f && panMotion > touchSlop) {
                                    gestureActive = true
                                }
                            }
                            if (gestureActive) {
                                val nextZoom = ReaderGeometry.clampZoom(zoom * zoomChange)
                                val nextPan = if (nextZoom <= ReaderGeometry.MIN_ZOOM + 0.005f) {
                                    PanOffset.ZERO
                                } else if (viewportSize.width > 0 && viewportSize.height > 0) {
                                    val limit = ReaderGeometry.computePanLimit(
                                        bitmapWidth = viewportSize.width,
                                        bitmapHeight = viewportSize.height,
                                        containerWidth = viewportSize.width,
                                        containerHeight = viewportSize.height,
                                        fit = ReaderFit.WIDTH,
                                        cropPercent = 0,
                                        zoom = nextZoom,
                                    )
                                    ReaderGeometry.clampPan(PanOffset(pan.x + panChange.x, pan.y + panChange.y), limit)
                                } else {
                                    PanOffset.ZERO
                                }
                                zoom = nextZoom
                                pan = nextPan
                                event.changes.forEach { change ->
                                    if (change.positionChanged()) change.consume()
                                }
                            }
                        }
                    } while (!canceled && event.changes.any { it.pressed })
                }
            },
    ) {
        val stripGapDp = uiState.preferences.stripPageGapDp.coerceIn(0, 24).dp
        LazyColumn(
            state = listState,
            userScrollEnabled = !isZoomed,
            verticalArrangement = Arrangement.spacedBy(stripGapDp),
            modifier = Modifier
                .fillMaxSize()
                // Slow constant auto-scroll runs without touch boost; at the default ARR category
                // (often 60Hz) 20-300dp/s visibly steps. Votes only on frames where pages move.
                .ravenMotionFrameRate(active = stripAutoScrollEnabled, withLayer = false)
                .graphicsLayer {
                    scaleX = zoom
                    scaleY = zoom
                    translationX = pan.x
                    translationY = pan.y
                },
        ) {
            items(
                items = stripEntries,
                key = { entry -> entry.key },
            ) { entry ->
                when (entry) {
                    is StripFeedEntry.PrimaryPage -> {
                        val loaded = uiState.bufferState.pages[entry.pageNumber]
                        StripReaderPageItem(
                            pageNumber = entry.pageNumber,
                            loadedPage = loaded,
                            errorMessage = uiState.bufferState.errors[entry.pageNumber],
                            preservedAspectRatio = uiState.pageAspectRatios[entry.pageNumber],
                            cropPercent = uiState.preferences.cropPercent,
                            colorFilter = colorFilter,
                            autoTrim = uiState.pageTrim(entry.chapterId, entry.pageNumber, loaded?.bitmap),
                            onRetry = { onRetryPage(entry.chapterId, entry.pageNumber) },
                        )
                    }
                    is StripFeedEntry.ChapterDivider -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(colors.canvas)
                                .padding(horizontal = 24.dp, vertical = 22.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            HorizontalDivider(
                                modifier = Modifier.weight(1f),
                                color = colors.hairline,
                            )
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = entry.title,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = colors.inkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "下一话 · 共 ${entry.pageCount} 页",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.inkTertiary,
                                )
                            }
                            HorizontalDivider(
                                modifier = Modifier.weight(1f),
                                color = colors.hairline,
                            )
                        }
                    }
                    is StripFeedEntry.AppendedPage -> {
                        val chapter = appendedChapterMap[entry.chapterId]
                        val loaded = chapter?.bufferState?.pages?.get(entry.pageNumber)
                        StripReaderPageItem(
                            pageNumber = entry.pageNumber,
                            loadedPage = loaded,
                            errorMessage = chapter?.bufferState?.errors?.get(entry.pageNumber),
                            preservedAspectRatio = chapter?.pageAspectRatios?.get(entry.pageNumber),
                            cropPercent = uiState.preferences.cropPercent,
                            colorFilter = colorFilter,
                            autoTrim = uiState.pageTrim(entry.chapterId, entry.pageNumber, loaded?.bitmap),
                            onRetry = { onRetryPage(entry.chapterId, entry.pageNumber) },
                        )
                    }
                }
            }
            if (uiState.isSerialComic) {
                item(key = "strip_serial_footer") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp, horizontal = 20.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        when {
                            uiState.isAppendingNextChapter || uiState.isChapterTransitionLoading -> {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = colors.crimson,
                                    )
                                    Text(
                                        text = "正在加载下一话…",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.inkSecondary,
                                    )
                                }
                            }
                            !uiState.appendNextChapterError.isNullOrBlank() -> {
                                RavenSecondaryButton(
                                    text = "${uiState.appendNextChapterError} · 点此重试",
                                    onClick = onRetryAppendChapter,
                                    maxLines = Int.MAX_VALUE,
                                )
                            }
                            uiState.hasReachedFinalSerialChapter -> {
                                Text(
                                    text = "已阅读至最新一话",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.inkTertiary,
                                )
                            }
                            nextChapter != null -> {
                                Text(
                                    text = "继续上拉进入下一话：${nextChapter.title.ifBlank { "下一话" }}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.inkSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
        val pullHint by chapterPull.hint.collectAsState()
        if (nextChapter != null && pullHint != null) {
            RavenFrostedBox(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 16.dp),
                shape = RavenShapes.PillShape,
                borderColor = colors.rimHighlight,
            ) {
                val prefix = if (pullHint == StripChapterPullHint.RELEASE) "松开进入下一话" else "继续上拉进入下一话"
                Text(
                    text = "$prefix：${nextChapter.title.ifBlank { "下一话" }}",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.inkPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        }
    }
}

@Composable
internal fun PagedHorizontalViewport(
    reverseLayout: Boolean,
    uiState: ReaderUiState,
    events: SharedFlow<ReaderEvent>,
    onLogicalPageChanged: (Int, WidePageHalf) -> Unit,
    onSingleTap: () -> Unit,
    onRetryPage: (Int) -> Unit,
    onZoomedChanged: (Boolean) -> Unit,
    onPreviousPage: () -> Unit,
    onNextPage: () -> Unit,
    keyboardZoomSteps: SharedFlow<Float>,
) {
    val logicalPages = remember(uiState.pageNumbers, uiState.pageAspectRatios, uiState.autoSplitWidePages, uiState.preferences.mode) {
        uiState.logicalPages
    }
    val colorFilter = rememberReaderColorFilter(uiState.preferences)
    key(reverseLayout, uiState.pageNumbers.size) {
        val initialIdx = remember {
            findLogicalPageIndex(logicalPages, uiState.currentPage, uiState.currentWidePageHalf)
                .coerceIn(0, (logicalPages.size - 1).coerceAtLeast(0))
        }
        val pagerState = rememberPagerState(initialPage = initialIdx) { logicalPages.size }
        var isZoomed by remember { mutableStateOf(false) }
        var isRealigning by remember { mutableStateOf(false) }
        val currentLogicalPages by rememberUpdatedState(logicalPages)
        val currentPageState by rememberUpdatedState(uiState.currentPage)
        val currentHalfState by rememberUpdatedState(uiState.currentWidePageHalf)
        val currentOnLogicalPageChanged by rememberUpdatedState(onLogicalPageChanged)

        // When a wide image finishes decoding and splits into two virtual halves, realign the pager
        // to the active page under an alignment lock so the reader never jumps to an adjacent page.
        LaunchedEffect(logicalPages, uiState.currentPage, uiState.currentWidePageHalf) {
            if (logicalPages.isEmpty() || pagerState.isScrollInProgress) return@LaunchedEffect
            val targetIdx = findLogicalPageIndex(logicalPages, uiState.currentPage, uiState.currentWidePageHalf)
                .coerceIn(0, logicalPages.lastIndex)
            if (pagerState.currentPage != targetIdx) {
                isRealigning = true
                try {
                    pagerState.scrollToPage(targetIdx)
                } finally {
                    isRealigning = false
                }
            }
        }

        LaunchedEffect(pagerState) {
            snapshotFlow { pagerState.currentPage }
                .distinctUntilChanged()
                .collectLatest { idx ->
                    if (isRealigning) return@collectLatest
                    val entry = currentLogicalPages.getOrNull(idx) ?: return@collectLatest
                    if (entry.pageNumber != currentPageState || entry.half != currentHalfState) {
                        isZoomed = false
                        onZoomedChanged(false)
                    }
                    currentOnLogicalPageChanged(entry.pageNumber, entry.half)
                }
        }

        LaunchedEffect(events) {
            events.collect { event ->
                if (event is ReaderEvent.ScrollToPage) {
                    val pages = currentLogicalPages
                    val idx = findLogicalPageIndex(pages, event.page, event.wideHalf)
                    if (idx in pages.indices && pagerState.currentPage != idx) {
                        isZoomed = false
                        onZoomedChanged(false)
                        isRealigning = true
                        try {
                            pagerState.scrollToPage(idx)
                        } finally {
                            isRealigning = false
                        }
                    }
                }
            }
        }

        HorizontalPager(
            state = pagerState,
            reverseLayout = reverseLayout,
            userScrollEnabled = !isZoomed,
            beyondViewportPageCount = 1,
            key = { idx -> logicalPages[idx].key },
            modifier = Modifier.fillMaxSize(),
        ) { idx ->
            val entry = logicalPages[idx]
            val pageNumber = entry.pageNumber
            val loaded = uiState.bufferState.pages[pageNumber]
            PagedReaderCanvas(
                pageKey = "${if (reverseLayout) "rtl" else "ltr"}_${entry.key}",
                pageNumber = pageNumber,
                loadedPage = loaded,
                errorMessage = uiState.bufferState.errors[pageNumber],
                fit = uiState.preferences.fit,
                cropPercent = uiState.preferences.cropPercent,
                colorFilter = colorFilter,
                autoTrim = uiState.pageTrim(uiState.mediaId, pageNumber, loaded?.bitmap),
                onSingleTap = onSingleTap,
                onRetry = { onRetryPage(pageNumber) },
                onZoomedChanged = { zoomed ->
                    if (pagerState.currentPage == idx) {
                        isZoomed = zoomed
                        onZoomedChanged(zoomed)
                    }
                },
                tapZoneConfig = uiState.tapZoneConfig,
                isRtl = reverseLayout,
                widePageHalf = entry.half,
                smartEdgeBackground = uiState.preferences.smartEdgeBackground,
                onPreviousPage = onPreviousPage,
                onNextPage = onNextPage,
                keyboardZoomSteps = keyboardZoomSteps.takeIf { pagerState.currentPage == idx },
            )
        }
    }
}

@Composable
internal fun SpreadReaderViewport(
    navigator: ReaderSpreadLayout,
    uiState: ReaderUiState,
    events: SharedFlow<ReaderEvent>,
    onSheetChanged: (List<Int>) -> Unit,
    onSingleTap: () -> Unit,
    onRetryPage: (Int) -> Unit,
    onZoomedChanged: (Boolean) -> Unit,
    onPreviousPage: () -> Unit,
    onNextPage: () -> Unit,
    keyboardZoomSteps: SharedFlow<Float>,
) {
    val sheets = navigator.sheets
    val colorFilter = rememberReaderColorFilter(uiState.preferences)
    val initialSheet = remember {
        navigator.sheetIndex(uiState.currentPage).coerceIn(0, (sheets.size - 1).coerceAtLeast(0))
    }
    val pagerState = rememberPagerState(initialPage = initialSheet) { sheets.size }
    var isZoomed by remember { mutableStateOf(false) }
    var isRealigningSheets by remember { mutableStateOf(false) }
    var viewportWidthPx by remember { mutableStateOf(0) }
    val bookPostureSplit = rememberBookPostureSplit(viewportWidthPx)

    val currentSheets by rememberUpdatedState(sheets)
    val currentPageState by rememberUpdatedState(uiState.currentPage)
    val currentNavigator by rememberUpdatedState(navigator)
    val currentOnSheetChanged by rememberUpdatedState(onSheetChanged)

    LaunchedEffect(sheets, uiState.currentPage) {
        val targetIdx = resolveSpreadRealignmentTarget(
            sheets = sheets,
            currentPage = uiState.currentPage,
            pagerIndex = pagerState.currentPage,
            isUserScrolling = pagerState.isScrollInProgress,
        ) ?: return@LaunchedEffect
        isRealigningSheets = true
        try {
            pagerState.scrollToPage(targetIdx)
        } finally {
            isRealigningSheets = false
        }
    }

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }
            .distinctUntilChanged()
            .collectLatest { idx ->
                if (isRealigningSheets) return@collectLatest
                val sheet = currentSheets.getOrNull(idx) ?: return@collectLatest
                if (currentPageState !in sheet) {
                    isZoomed = false
                    onZoomedChanged(false)
                }
                currentOnSheetChanged(sheet)
            }
    }

    LaunchedEffect(events) {
        events.collect { event ->
            if (event is ReaderEvent.ScrollToPage) {
                val latestSheets = currentSheets
                val idx = currentNavigator.sheetIndex(event.page)
                if (idx in latestSheets.indices && pagerState.currentPage != idx) {
                    isZoomed = false
                    onZoomedChanged(false)
                    isRealigningSheets = true
                    try {
                        pagerState.scrollToPage(idx)
                    } finally {
                        isRealigningSheets = false
                    }
                }
            }
        }
    }

    HorizontalPager(
        state = pagerState,
        userScrollEnabled = !isZoomed,
        beyondViewportPageCount = 1,
        key = { idx -> sheets[idx].joinToString("-") },
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { viewportWidthPx = it.width },
    ) { idx ->
        val sheet = sheets[idx]
        SpreadSheetCanvas(
            sheetKey = "spread_${sheet.joinToString("-")}",
            sheetPages = sheet,
            pagesMap = uiState.bufferState.pages,
            errorsMap = uiState.bufferState.errors,
            cropPercent = uiState.preferences.cropPercent,
            colorFilter = colorFilter,
            autoTrimForPage = { page ->
                uiState.pageTrim(uiState.mediaId, page, uiState.bufferState.pages[page]?.bitmap)
            },
            onSingleTap = onSingleTap,
            onRetryPage = onRetryPage,
            onZoomedChanged = { zoomed ->
                if (pagerState.currentPage == idx) {
                    isZoomed = zoomed
                    onZoomedChanged(zoomed)
                }
            },
            tapZoneConfig = uiState.tapZoneConfig,
            smartEdgeBackground = uiState.preferences.smartEdgeBackground,
            bookPostureSplit = bookPostureSplit,
            onPreviousPage = onPreviousPage,
            onNextPage = onNextPage,
            keyboardZoomSteps = keyboardZoomSteps.takeIf { pagerState.currentPage == idx },
        )
    }
}

internal fun clampReaderViewportPan(
    pan: PanOffset,
    viewport: IntSize,
    fit: ReaderFit,
    zoom: Float,
    cropPercent: Int = 0,
): PanOffset {
    if (viewport.width <= 0 || viewport.height <= 0) return PanOffset.ZERO
    val limit = ReaderGeometry.computePanLimit(
        bitmapWidth = viewport.width,
        bitmapHeight = viewport.height,
        containerWidth = viewport.width,
        containerHeight = viewport.height,
        fit = fit,
        cropPercent = cropPercent,
        zoom = zoom,
    )
    return ReaderGeometry.clampPan(pan, limit)
}

