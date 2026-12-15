package com.raven.app.feature.reader

import com.raven.app.core.media.reader.AutoWebtoonDetector
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.ReaderSection
import com.raven.app.core.sitespi.WorkCommentPage

/** Active bottom sheet in [ReaderScreen]. */
sealed interface ReaderSheet {
    data object NONE : ReaderSheet
    data object CHAPTERS : ReaderSheet
    data class Settings(val initial: ReaderSection? = null) : ReaderSheet
    data class Comments(
        val url: String? = null,
        val title: String? = null,
        val preview: WorkCommentPage? = null,
    ) : ReaderSheet
}

/** Active lightweight inline frosted panel above the bottom bar in [ReaderScreen]. */
enum class ReaderQuickPanel {
    NONE,
    MODE,
}

internal class ReaderPresentation(
    private val session: ReaderSession,
    private val scrubPreview: ReaderScrubPreviewController,
    private val preferences: ReaderPreferenceController,
) {
    private var isUserZoomedOrDragging = false
    private var isScrubbing = false
    private var autoWebtoonEvaluated = false

    fun isUserInteracting(): Boolean = isUserZoomedOrDragging || isScrubbing

    fun onInteractionStateChanged(isZoomedOrDragging: Boolean) {
        isUserZoomedOrDragging = isZoomedOrDragging
    }

    fun previewScrubPage(pageNumber: Int) {
        isScrubbing = true
        scrubPreview.previewPage(pageNumber)
    }

    fun endScrubPreview() {
        isScrubbing = false
        scrubPreview.end()
    }

    fun resetForGalleryLoad() {
        scrubPreview.cancel()
        isScrubbing = false
        autoWebtoonEvaluated = false
    }

    fun maybeEvaluateAutoWebtoon() {
        if (autoWebtoonEvaluated) return
        val state = session.state
        if (!state.preferences.autoWebtoonDetect ||
            state.isPerBookOverride ||
            state.preferences.mode == ReaderMode.STRIP ||
            state.pageNumbers.isEmpty()
        ) {
            return
        }
        val sampleCount = minOf(AutoWebtoonDetector.DEFAULT_SAMPLE_PAGE_COUNT, state.pageNumbers.size)
        val firstPages = state.pageNumbers.take(sampleCount)
        val sampleRatios = LinkedHashMap<Int, Float>(sampleCount)
        for (page in firstPages) {
            val ratio = state.pageAspectRatios[page] ?: session.sharedAspectRatios[page]
            if (ratio != null && ratio.isFinite() && ratio > 0f) sampleRatios[page] = ratio
        }
        if (sampleRatios.size < sampleCount) return
        autoWebtoonEvaluated = true
        if (AutoWebtoonDetector.isWebtoonFromWidthToHeightRatios(sampleRatios, samplePageCount = sampleCount)) {
            preferences.applyAutoWebtoonSwitch(fromMode = state.preferences.mode)
        }
    }

    fun toggleChrome() = session.update { it.withChromeVisible(!it.chromeVisible) }

    fun setChromeVisible(visible: Boolean) = session.update { it.withChromeVisible(visible) }

    private fun ReaderUiState.withChromeVisible(visible: Boolean) = copy(
        chromeVisible = visible,
        activeQuickPanel = if (!visible) ReaderQuickPanel.NONE else activeQuickPanel,
    )

    fun openSheet(sheet: ReaderSheet) = session.update {
        it.copy(activeSheet = sheet, activeQuickPanel = ReaderQuickPanel.NONE)
    }

    fun dismissSheet() = session.update { it.copy(activeSheet = ReaderSheet.NONE) }

    fun toggleQuickPanel(panel: ReaderQuickPanel) = session.update { state ->
        val next = if (state.activeQuickPanel == panel) ReaderQuickPanel.NONE else panel
        state.copy(chromeVisible = true, activeQuickPanel = next, activeSheet = ReaderSheet.NONE)
    }
}
