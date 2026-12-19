package com.raven.app.shared.reader.state

import androidx.compose.runtime.Immutable
import com.raven.app.shared.reader.model.ReaderChapterItem
import com.raven.app.shared.reader.model.ReaderPreferencesState
import com.raven.app.shared.reader.model.ReaderSpreadSlot
import com.raven.app.shared.reader.model.ReaderWorkDetail

/** Immutable UI state emitted by [ReaderStateHolder]. */
@Immutable
data class ReaderUiState(
    val work: ReaderWorkDetail? = null,
    val preferences: ReaderPreferencesState = ReaderPreferencesState(),
    val slots: List<ReaderSpreadSlot> = emptyList(),
    val currentSlotIndex: Int = 0,
    val currentPageIndex: Int = 0,
    val zoomScale: Float = MIN_ZOOM,
    val panX: Float = 0f,
    val panY: Float = 0f,
    val hudVisible: Boolean = true,
    val preferencesSheetOpen: Boolean = false,
    val chaptersSheetOpen: Boolean = false,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
) {
    val activeSlot: ReaderSpreadSlot?
        get() = slots.getOrNull(currentSlotIndex)

    val activeChapter: ReaderChapterItem?
        get() = work?.chapters?.firstOrNull { it.id == work.activeChapterId }

    val totalPages: Int
        get() = work?.pages?.size ?: 0

    val canGoPrevious: Boolean
        get() = currentSlotIndex > 0

    val canGoNext: Boolean
        get() = slots.isNotEmpty() && currentSlotIndex < slots.lastIndex

    companion object {
        const val MIN_ZOOM: Float = 1f
        const val MAX_ZOOM: Float = 4f
        const val ZOOM_STEP: Float = 0.5f
    }
}
