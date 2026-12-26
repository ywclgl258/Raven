package com.raven.app.shared.reader.state

import com.raven.app.shared.reader.model.ReaderKeyAction
import com.raven.app.shared.reader.model.ReaderMode
import com.raven.app.shared.reader.model.ReaderPreferencesState
import com.raven.app.shared.reader.model.ReaderSpreadEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Unidirectional MVI state holder for `:shared:feature-reader`.
 * Manages work/chapter loading, 4-mode spread slots, zoom/pan clamping, HUD visibility,
 * and direction-aware keyboard shortcuts (`LTR` vs `RTL`).
 */
class ReaderStateHolder(
    private val gateway: ReaderGateway,
    private val scope: CoroutineScope,
    initialPreferences: ReaderPreferencesState = ReaderPreferencesState(),
) {
    private val _uiState = MutableStateFlow(ReaderUiState(preferences = initialPreferences))
    val uiState: StateFlow<ReaderUiState> = _uiState.asStateFlow()

    private var activeLoadJob: Job? = null
    private var lastRequest: LoadTarget? = null

    fun loadWork(siteId: String, workId: String, chapterId: String? = null) {
        lastRequest = LoadTarget(siteId, workId, chapterId)
        activeLoadJob?.cancel()
        activeLoadJob = scope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val detail = gateway.loadWork(siteId = siteId, workId = workId, chapterId = chapterId)
                _uiState.update { current ->
                    val slots = ReaderSpreadEngine.buildSlots(detail.pages, current.preferences)
                    val firstPage = ReaderSpreadEngine.slotToLeadPageIndex(slots, 0)
                    current.copy(
                        work = detail,
                        slots = slots,
                        currentSlotIndex = 0,
                        currentPageIndex = firstPage,
                        zoomScale = ReaderUiState.MIN_ZOOM,
                        panX = 0f,
                        panY = 0f,
                        isLoading = false,
                        errorMessage = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, errorMessage = e.message ?: "章节加载失败")
                }
            }
        }
    }

    fun selectChapter(chapterId: String) {
        val work = _uiState.value.work ?: return
        if (chapterId == work.activeChapterId && _uiState.value.errorMessage == null) {
            _uiState.update { it.copy(chaptersSheetOpen = false) }
            return
        }
        lastRequest = LoadTarget(work.siteId, work.workId, chapterId)
        activeLoadJob?.cancel()
        activeLoadJob = scope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null, chaptersSheetOpen = false) }
            try {
                val pages = gateway.loadChapterPages(
                    siteId = work.siteId,
                    workId = work.workId,
                    chapterId = chapterId,
                )
                val updatedWork = work.copy(activeChapterId = chapterId, pages = pages)
                _uiState.update { current ->
                    val slots = ReaderSpreadEngine.buildSlots(pages, current.preferences)
                    val firstPage = ReaderSpreadEngine.slotToLeadPageIndex(slots, 0)
                    current.copy(
                        work = updatedWork,
                        slots = slots,
                        currentSlotIndex = 0,
                        currentPageIndex = firstPage,
                        zoomScale = ReaderUiState.MIN_ZOOM,
                        panX = 0f,
                        panY = 0f,
                        isLoading = false,
                        errorMessage = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, errorMessage = e.message ?: "切换章节失败")
                }
            }
        }
    }

    fun retry() {
        val target = lastRequest ?: return
        loadWork(target.siteId, target.workId, target.chapterId)
    }

    fun updatePreferences(transform: (ReaderPreferencesState) -> ReaderPreferencesState) {
        _uiState.update { current ->
            val nextPrefs = transform(current.preferences)
            val pages = current.work?.pages.orEmpty()
            val nextSlots = ReaderSpreadEngine.buildSlots(pages, nextPrefs)
            val nextSlotIndex = ReaderSpreadEngine.pageToSlotIndex(nextSlots, current.currentPageIndex)
            val pageChanged = nextSlotIndex != current.currentSlotIndex
            current.copy(
                preferences = nextPrefs,
                slots = nextSlots,
                currentSlotIndex = nextSlotIndex,
                panX = if (pageChanged) 0f else current.panX,
                panY = if (pageChanged) 0f else current.panY,
            )
        }
    }

    fun goToSlot(slotIndex: Int) {
        val current = _uiState.value
        if (current.slots.isEmpty()) return
        val clamped = slotIndex.coerceIn(0, current.slots.lastIndex)
        if (clamped == current.currentSlotIndex) return
        val leadPage = ReaderSpreadEngine.slotToLeadPageIndex(current.slots, clamped)
        _uiState.update {
            it.copy(
                currentSlotIndex = clamped,
                currentPageIndex = leadPage,
                panX = 0f,
                panY = 0f,
            )
        }
        persistProgress(leadPage)
    }

    fun nextSlot() {
        val current = _uiState.value
        goToSlot(ReaderSpreadEngine.nextSlot(current.currentSlotIndex, current.slots.size))
    }

    fun previousSlot() {
        val current = _uiState.value
        goToSlot(ReaderSpreadEngine.previousSlot(current.currentSlotIndex, current.slots.size))
    }

    fun onVisiblePageChanged(pageIndex: Int) {
        val current = _uiState.value
        if (current.currentPageIndex == pageIndex) return
        val slotIndex = ReaderSpreadEngine.pageToSlotIndex(current.slots, pageIndex)
        _uiState.update {
            it.copy(
                currentPageIndex = pageIndex,
                currentSlotIndex = slotIndex,
            )
        }
        persistProgress(pageIndex)
    }

    fun setZoom(scale: Float) {
        val clamped = scale.coerceIn(ReaderUiState.MIN_ZOOM, ReaderUiState.MAX_ZOOM)
        _uiState.update { current ->
            current.copy(
                zoomScale = clamped,
                panX = if (clamped <= ReaderUiState.MIN_ZOOM) 0f else current.panX,
                panY = if (clamped <= ReaderUiState.MIN_ZOOM) 0f else current.panY,
            )
        }
    }

    fun zoomIn() = setZoom(_uiState.value.zoomScale + ReaderUiState.ZOOM_STEP)

    fun zoomOut() = setZoom(_uiState.value.zoomScale - ReaderUiState.ZOOM_STEP)

    fun resetZoom() = setZoom(ReaderUiState.MIN_ZOOM)

    fun panBy(deltaX: Float, deltaY: Float) {
        _uiState.update { current ->
            if (current.zoomScale <= ReaderUiState.MIN_ZOOM) {
                current.copy(panX = 0f, panY = 0f)
            } else {
                current.copy(panX = current.panX + deltaX, panY = current.panY + deltaY)
            }
        }
    }

    fun toggleHud() {
        _uiState.update { it.copy(hudVisible = !it.hudVisible) }
    }

    fun setPreferencesSheetOpen(open: Boolean) {
        _uiState.update { it.copy(preferencesSheetOpen = open, chaptersSheetOpen = if (open) false else it.chaptersSheetOpen) }
    }

    fun setChaptersSheetOpen(open: Boolean) {
        _uiState.update { it.copy(chaptersSheetOpen = open, preferencesSheetOpen = if (open) false else it.preferencesSheetOpen) }
    }

    /** Handles direction-aware keyboard shortcuts, returning `true` when consumed. */
    fun handleReaderKey(action: ReaderKeyAction): Boolean {
        val current = _uiState.value
        val isRtl = current.preferences.mode == ReaderMode.RTL
        when (action) {
            ReaderKeyAction.PREV_OR_LEFT -> if (isRtl) nextSlot() else previousSlot()
            ReaderKeyAction.NEXT_OR_RIGHT -> if (isRtl) previousSlot() else nextSlot()
            ReaderKeyAction.PAGE_UP -> previousSlot()
            ReaderKeyAction.PAGE_DOWN, ReaderKeyAction.SPACE -> nextSlot()
            ReaderKeyAction.ZOOM_IN -> zoomIn()
            ReaderKeyAction.ZOOM_OUT -> zoomOut()
            ReaderKeyAction.RESET_ZOOM -> resetZoom()
            ReaderKeyAction.TOGGLE_HUD -> toggleHud()
            ReaderKeyAction.ESCAPE -> {
                when {
                    current.preferencesSheetOpen -> setPreferencesSheetOpen(false)
                    current.chaptersSheetOpen -> setChaptersSheetOpen(false)
                    else -> _uiState.update { it.copy(hudVisible = true) }
                }
            }
        }
        return true
    }

    private fun persistProgress(pageIndex: Int) {
        val work = _uiState.value.work ?: return
        if (work.activeChapterId.isBlank()) return
        scope.launch {
            try {
                gateway.saveProgress(
                    siteId = work.siteId,
                    workId = work.workId,
                    chapterId = work.activeChapterId,
                    pageIndex = pageIndex,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = e.message ?: "阅读进度保存失败") }
            }
        }
    }

    private data class LoadTarget(
        val siteId: String,
        val workId: String,
        val chapterId: String?,
    )
}
