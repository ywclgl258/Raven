package com.raven.app.feature.reader

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.model.ReaderMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.random.Random

/**
 * Auto-page / slideshow loop: waits for the current page to be render-ready, advances sequentially
 * or randomly, appends the next serial chapter seamlessly in STRIP mode, and stops at the queue end.
 *
 * Extracted from [ReaderViewModel]; the ViewModel keeps the public setters as delegates and passes
 * the target chapter/jump/notice callbacks in.
 *
 * The loop body only dispatches to one of three strategy methods ([advanceContinuousStrip],
 * [advanceLogicalSplit], random/sequential paging), so no single method carries every rule.
 */
internal class ReaderAutoPageLoop(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val state: StateFlow<ReaderUiState>,
    private val update: ((ReaderUiState) -> ReaderUiState) -> Unit,
    private val random: Random,
    private val isUserInteracting: () -> Boolean,
    private val jumpToPage: (Int) -> Unit,
    private val jumpToChapterPage: (chapterId: String, page: Int) -> Unit = { _, page -> jumpToPage(page) },
    private val jumpToLogicalPage: (page: Int, half: WidePageHalf) -> Unit = { page, _ -> jumpToPage(page) },
    private val preloadNextChapter: () -> Unit,
    private val requestNextChapterAtBoundary: () -> Boolean,
    private val notice: (String) -> Unit,
) {
    private var job: Job? = null
    private var pausedByLifecycle: Boolean = false

    // ---- Auto-Page & Slideshow (Waits for Current Page Render Ready) ----

    fun setInterval(seconds: Int) {
        val sanitized = if (seconds in ReaderViewModel.ALLOWED_AUTO_PAGE_INTERVALS) seconds else 0
        update { it.copy(autoPageIntervalSeconds = sanitized) }
        restart()
    }

    fun setPausedByLifecycle(paused: Boolean) {
        if (pausedByLifecycle == paused) return
        pausedByLifecycle = paused
        if (paused) {
            job?.cancel()
            job = null
        } else if (state.value.autoPageIntervalSeconds > 0) {
            restart()
        }
    }

    fun restart() {
        job?.cancel()
        val intervalSeconds = state.value.autoPageIntervalSeconds
        if (intervalSeconds <= 0 || pausedByLifecycle) return

        job = scope.launch(dispatchers.main) {
            val visitedRandom = LinkedHashSet<Int>()
            while (isActive) {
                val currentInterval = state.value.autoPageIntervalSeconds
                if (currentInterval <= 0) break
                awaitRenderReady()
                delay(currentInterval * 1_000L)

                val latest = state.value
                if (latest.autoPageIntervalSeconds <= 0) break
                if (latest.activeSheet != ReaderSheet.NONE || isUserInteracting() || !latest.isCurrentPageRenderReady) {
                    continue
                }
                if (advance(latest, visitedRandom) == AutoPageStep.STOP) break
            }
        }
    }

    /** Cancels any running loop (dispose / gallery switch). */
    fun cancel() {
        job?.cancel()
        job = null
    }

    /** Strictly waits until the current page is render-ready and no sheet is blocking the view. */
    private suspend fun awaitRenderReady() {
        state.first { current ->
            current.autoPageIntervalSeconds > 0 &&
                !current.isLoading &&
                current.activeSheet == ReaderSheet.NONE &&
                current.isCurrentPageRenderReady
        }
    }

    /** Picks the strategy for the current snapshot; [AutoPageStep.STOP] ends the loop. */
    private suspend fun advance(latest: ReaderUiState, visitedRandom: MutableSet<Int>): AutoPageStep {
        if (isContinuousStripSequential(latest)) return advanceContinuousStrip(latest)
        if (usesLogicalSplit(latest)) return advanceLogicalSplit(latest)
        if (latest.pageNumbers.size <= 1) {
            stopAutoPage(END_OF_QUEUE_NOTICE, showQueueCard = false, attemptNextChapter = true)
            return AutoPageStep.STOP
        }
        val nextPage = nextPage(latest, visitedRandom)
        if (nextPage == null) {
            stopAutoPage(END_OF_QUEUE_NOTICE, showQueueCard = true, attemptNextChapter = true)
            return AutoPageStep.STOP
        }
        jumpToPage(nextPage)
        return AutoPageStep.ADVANCED
    }

    private fun isContinuousStripSequential(latest: ReaderUiState): Boolean =
        latest.isSerialComic &&
            latest.preferences.mode == ReaderMode.STRIP &&
            latest.slideshowOrder == SlideshowOrder.SEQUENTIAL

    private fun usesLogicalSplit(latest: ReaderUiState): Boolean =
        latest.slideshowOrder == SlideshowOrder.SEQUENTIAL &&
            latest.autoSplitWidePages &&
            (latest.preferences.mode == ReaderMode.LTR || latest.preferences.mode == ReaderMode.RTL)

    /** 条漫连读时章末应无缝追加下一话并逐话顺延翻页，避免每轮空转重复触发 preloadNextChapter。 */
    private suspend fun advanceContinuousStrip(latest: ReaderUiState): AutoPageStep {
        val ordered = stripChapters(latest)
        val curIdx = stripChapterIndex(ordered, latest.activeStripChapterId)
        val (curChapId, curPages) = ordered[curIdx]
        val curPage = if (curIdx == 0) latest.currentPage else latest.activeStripChapterPage ?: curPages.firstOrNull() ?: 1
        val nextInCurrent = curPages.firstOrNull { it > curPage }
        if (nextInCurrent != null) {
            jumpToChapterPage(curChapId, nextInCurrent)
            return AutoPageStep.ADVANCED
        }
        val nextAppended = ordered.getOrNull(curIdx + 1)
        val firstOfNext = nextAppended?.second?.firstOrNull()
        if (nextAppended != null && firstOfNext != null) {
            jumpToChapterPage(nextAppended.first, firstOfNext)
            return AutoPageStep.ADVANCED
        }
        if (latest.hasReachedFinalSerialChapter) {
            stopAutoPage(END_OF_QUEUE_NOTICE, showQueueCard = true, attemptNextChapter = false)
            return AutoPageStep.STOP
        }
        if (latest.appendNextChapterError != null && !latest.isAppendingNextChapter) {
            stopAutoPage("下一话加载失败，自动翻页已暂停", showQueueCard = false, attemptNextChapter = false)
            return AutoPageStep.STOP
        }
        awaitAppendedChapter(previousCount = latest.appendedChapters.size)
        return AutoPageStep.ADVANCED
    }

    private fun stripChapters(latest: ReaderUiState): List<Pair<String, List<Int>>> = buildList {
        add(latest.mediaId to latest.pageNumbers)
        latest.appendedChapters.forEach { add(it.mediaId to it.pageNumbers) }
    }

    private fun stripChapterIndex(ordered: List<Pair<String, List<Int>>>, activeId: String?): Int {
        if (activeId == null) return 0
        return ordered.indexOfFirst { it.first == activeId }.takeIf { it >= 0 } ?: 0
    }

    private suspend fun awaitAppendedChapter(previousCount: Int) {
        preloadNextChapter()
        state.first { current ->
            current.autoPageIntervalSeconds <= 0 ||
                current.appendedChapters.size > previousCount ||
                current.hasReachedFinalSerialChapter ||
                (!current.isAppendingNextChapter && current.appendNextChapterError != null)
        }
    }

    private fun advanceLogicalSplit(latest: ReaderUiState): AutoPageStep {
        val nextLogical = adjacentLogicalPage(
            logicalPages = latest.logicalPages,
            currentPage = latest.currentPage,
            currentHalf = latest.currentWidePageHalf,
            forward = true,
        )
        if (nextLogical == null) {
            stopAutoPage(END_OF_QUEUE_NOTICE, showQueueCard = true, attemptNextChapter = true)
            return AutoPageStep.STOP
        }
        jumpToLogicalPage(nextLogical.pageNumber, nextLogical.half)
        return AutoPageStep.ADVANCED
    }

    private fun nextPage(latest: ReaderUiState, visitedRandom: MutableSet<Int>): Int? =
        when (latest.slideshowOrder) {
            SlideshowOrder.SEQUENTIAL -> latest.spreadNavigator?.adjacentPage(latest.currentPage, forward = true)
            SlideshowOrder.RANDOM -> randomPage(latest.pageNumbers, latest.currentPage, visitedRandom)
        }

    private fun randomPage(pages: List<Int>, currentPage: Int, visitedRandom: MutableSet<Int>): Int? {
        visitedRandom.add(currentPage)
        val remaining = pages.filter { it !in visitedRandom }
        val pool = remaining.ifEmpty {
            visitedRandom.clear()
            visitedRandom.add(currentPage)
            pages.filter { it != currentPage }
        }
        return pool.takeIf { it.isNotEmpty() }?.let { list -> list[random.nextInt(list.size)] }
    }

    /**
     * Stops auto-page once. [attemptNextChapter] keeps the legacy behaviour of opening the next
     * serial chapter at the boundary; [showQueueCard] decides whether the queue card is refreshed.
     */
    private fun stopAutoPage(noticeText: String, showQueueCard: Boolean, attemptNextChapter: Boolean) {
        val opensNextChapter = attemptNextChapter &&
            state.value.slideshowOrder == SlideshowOrder.SEQUENTIAL &&
            state.value.queueSession?.hasNext != true &&
            requestNextChapterAtBoundary()
        update {
            it.copy(
                autoPageIntervalSeconds = 0,
                showQueueNextCard = if (showQueueCard) it.queueSession?.hasNext == true else it.showQueueNextCard,
            )
        }
        if (!opensNextChapter) notice(noticeText)
    }

    private enum class AutoPageStep { ADVANCED, STOP }

    private companion object {
        const val END_OF_QUEUE_NOTICE = "自动翻页已到达末尾"
    }
}
