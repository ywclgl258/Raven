package com.raven.app.feature.reader

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.media.reader.ReaderGeometry
import com.raven.app.core.model.FeatureTutorialIds
import com.raven.app.core.model.ReaderFit
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.ReaderPreferences
import com.raven.app.core.model.ReaderStartPosition
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Effective reader preference plus whether a per-book override currently owns it. */
private data class ReaderPreferenceSnapshot(
    val effective: ReaderPreferences,
    val isPerBookOverride: Boolean,
)

/**
 * Resolves and edits the reader's three-level preference cascade
 * (global `*` -> per-site -> per-book) and exposes the effective snapshot to the ViewModel.
 *
 * Also applies app-wide display settings and coordinates decoder buffer tuning.
 */
internal class ReaderPreferenceController(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val repository: PreferencesRepository,
    private val siteId: SiteId,
    private val mediaId: String,
    private val isInvalidSiteId: Boolean,
    private val supportsOriginalImages: Boolean,
    private val state: () -> ReaderUiState,
    private val update: ((ReaderUiState) -> ReaderUiState) -> Unit,
    private val pageBuffer: ReaderPageBufferController,
    private val appendedChapters: ReaderAppendedChapterCache,
    private val resolveConcurrency: (Int) -> Int,
    private val emitEvent: (ReaderEvent) -> Unit,
    private val notice: (String) -> Unit,
) {
    private var latestIncognitoMode = false

    suspend fun persistedIncognito(): Boolean = latestIncognitoMode ||
        runCatching { repository.currentSettings().incognitoMode }.getOrDefault(false)

    suspend fun initialAppSettings(): AppSettings? = runCatching { repository.currentSettings() }.getOrNull()
        ?.also { settings ->
            pageBuffer.prefetchAhead = settings.readerPrefetchPages.coerceIn(1, 12)
            pageBuffer.budgetBytes = settings.readerMemoryBudgetMb.coerceIn(16, 512).toLong() * 1024L * 1024L
            latestIncognitoMode = settings.incognitoMode
        }

    private fun observeAppSettings() {
        scope.launch(dispatchers.main) {
            repository.settings.collectLatest { appSettings ->
                val targetPrefetch = appSettings.readerPrefetchPages.coerceIn(1, 12)
                val targetBudgetBytes = appSettings.readerMemoryBudgetMb.coerceIn(16, 512).toLong() * 1024L * 1024L
                val targetConcurrency = resolveConcurrency(appSettings.imageLoadConcurrency)
                latestIncognitoMode = appSettings.incognitoMode
                update { state ->
                    state.copy(
                        showStatusBar = appSettings.readerShowStatusBar,
                        tapZonesEnabled = appSettings.readerTapZonesEnabled,
                        autoSplitWidePages = appSettings.readerAutoSplitWidePages,
                        showReaderTutorial = !appSettings.hasSeenTutorial(FeatureTutorialIds.READER_SERIAL),
                    )
                }
                val detail = state().detail
                if (detail != null &&
                    pageBuffer.current() != null &&
                    (pageBuffer.prefetchAhead != targetPrefetch ||
                        pageBuffer.budgetBytes != targetBudgetBytes ||
                        pageBuffer.concurrency != targetConcurrency)
                ) {
                    pageBuffer.rebuild(
                        detail = detail,
                        pageNumbers = state().pageNumbers,
                        sourceRoot = state().sourceRoot,
                        preferOriginal = pageBuffer.preferOriginal,
                        prefetchAhead = targetPrefetch,
                        offscreenBudgetBytes = targetBudgetBytes,
                        maxConcurrency = targetConcurrency,
                    )
                    appendedChapters.reattachLiveBuffers(
                        chapters = state().appendedChapters,
                        preferOriginal = pageBuffer.preferOriginal,
                    )
                } else {
                    pageBuffer.prefetchAhead = targetPrefetch
                    pageBuffer.budgetBytes = targetBudgetBytes
                    pageBuffer.concurrency = targetConcurrency
                }
            }
        }
    }

    fun completeReaderTutorial() {
        update { it.copy(showReaderTutorial = false) }
        scope.launch(dispatchers.io) {
            repository.markTutorialSeen(FeatureTutorialIds.READER_SERIAL)
        }
    }

    fun skipAllTutorials() {
        update { it.copy(showReaderTutorial = false) }
        scope.launch(dispatchers.io) {
            repository.markTutorialsSeen(FeatureTutorialIds.ALL)
        }
    }

    fun setShowStatusBar(show: Boolean) {
        update { it.copy(showStatusBar = show) }
        scope.launch(dispatchers.io) {
            repository.setReaderShowStatusBar(show)
        }
    }

    fun setTapZonesEnabled(enabled: Boolean) {
        update { it.copy(tapZonesEnabled = enabled) }
        scope.launch(dispatchers.io) {
            repository.setReaderTapZonesEnabled(enabled)
        }
    }

    fun setAutoSplitWidePages(enabled: Boolean) {
        update { it.copy(autoSplitWidePages = enabled) }
        scope.launch(dispatchers.io) {
            repository.setReaderAutoSplitWidePages(enabled)
        }
    }

    fun observe() {
        observeAppSettings()
        if (isInvalidSiteId) return
        scope.launch(dispatchers.main) {
            observeSnapshots().collectLatest(::apply)
        }
    }

    suspend fun currentEffective(): ReaderPreferences = observeSnapshots().first().effective

    private fun observeSnapshots() = combine(
        repository.observeBookReaderPreferences(siteId, mediaId),
        repository.observeSiteReaderPreferences(siteId),
        repository.observeGlobalReaderPreferences(),
    ) { bookOverride, siteOverride, globalDefault ->
        ReaderPreferenceSnapshot(
            effective = bookOverride
                ?: siteOverride?.copy(mediaId = mediaId)
                ?: globalDefault.copy(siteId = siteId, mediaId = mediaId),
            isPerBookOverride = bookOverride != null,
        )
    }

    private fun apply(snapshot: ReaderPreferenceSnapshot) {
        val nextPreferOriginal = supportsOriginalImages && snapshot.effective.preferOriginalImages
        val detail = state().detail

        update { state ->
            state.copy(
                preferences = snapshot.effective,
                isPerBookOverride = snapshot.isPerBookOverride,
            )
        }

        // Rebuild buffer cleanly when preferOriginal differs from the active buffer while keeping
        // the shared aspect-ratio cache.
        if (detail != null && pageBuffer.current() != null && pageBuffer.preferOriginal != nextPreferOriginal) {
            val updated = state()
            pageBuffer.rebuild(
                detail = detail,
                pageNumbers = updated.pageNumbers,
                sourceRoot = updated.sourceRoot,
                preferOriginal = nextPreferOriginal,
            )
        }
    }

    fun setPerBookOverride(enabled: Boolean) {
        val current = state().preferences
        update { it.copy(isPerBookOverride = enabled) }
        scope.launch(dispatchers.io) {
            if (enabled) {
                repository.saveReaderPreferences(current.copy(siteId = siteId, mediaId = mediaId))
                notice("已启用本书独立阅读设置")
            } else {
                repository.resetBookReaderPreferences(siteId, mediaId)
                notice("已切换为跟随来源默认设置")
            }
        }
    }

    fun resetToSiteDefault() {
        update { it.copy(isPerBookOverride = false) }
        scope.launch(dispatchers.io) {
            repository.resetBookReaderPreferences(siteId, mediaId)
            notice("已恢复来源默认设置")
        }
    }

    fun setReadingMode(mode: ReaderMode) {
        val previousMode = state().preferences.mode
        val preservedPage = state().currentPage
        val preservedOffset = if (mode == ReaderMode.STRIP) state().stripScrollOffsetPx else 0
        updatePreferences { it.copy(mode = mode) }
        if (previousMode != mode && state().pageNumbers.isNotEmpty()) {
            update { state ->
                state.copy(
                    pendingStripRestoreOffsetPx = if (mode == ReaderMode.STRIP && preservedOffset > 0) {
                        preservedOffset
                    } else {
                        null
                    },
                )
            }
            val visible = state().currentSheetPages.toSet()
            pageBuffer.current()?.updateWindow(page = preservedPage, visible = visible)
            emitEvent(ReaderEvent.ScrollToPage(page = preservedPage, scrollOffsetPx = preservedOffset))
        }
    }

    fun setReaderFit(fit: ReaderFit) = updatePreferences { it.copy(fit = fit) }

    fun setCropPercent(cropPercent: Int) =
        updatePreferences { it.copy(cropPercent = ReaderGeometry.clampCropPercent(cropPercent)) }

    fun setCombineCover(combineCover: Boolean) {
        updatePreferences { it.copy(combineCover = combineCover) }
        val updated = state()
        if (updated.pageNumbers.isNotEmpty()) {
            pageBuffer.current()?.updateWindow(page = updated.currentPage, visible = updated.currentSheetPages.toSet())
        }
    }

    fun setPreferOriginalImages(preferOriginal: Boolean) {
        if (!supportsOriginalImages) return
        updatePreferences { it.copy(preferOriginalImages = preferOriginal) }
    }

    fun setVolumeKeyPaging(enabled: Boolean) = updatePreferences { it.copy(volumeKeyPaging = enabled) }

    fun setReverseVolumeKeys(reversed: Boolean) = updatePreferences { it.copy(reverseVolumeKeys = reversed) }

    fun setKeepScreenOn(enabled: Boolean) = updatePreferences { it.copy(keepScreenOn = enabled) }

    /** `-1` = follow system brightness, `0..100` = explicit percent. */
    fun setBrightnessPercent(percent: Int) {
        val clamped = if (percent < 0) -1 else percent.coerceIn(0, 100)
        updatePreferences { it.copy(brightnessPercent = clamped) }
    }

    fun setStartPosition(position: ReaderStartPosition) =
        updatePreferences { it.copy(startPosition = position) }

    private fun updatePreferences(transform: (ReaderPreferences) -> ReaderPreferences) {
        val currentState = state()
        val updated = transform(currentState.preferences)
        val scoped = if (currentState.isPerBookOverride) {
            updated.copy(siteId = siteId, mediaId = mediaId)
        } else {
            updated.copy(siteId = siteId, mediaId = null)
        }
        // Optimistic state update keeps sliders/switches instantaneous with zero lag.
        update { it.copy(preferences = updated) }
        scope.launch(dispatchers.io) {
            repository.saveReaderPreferences(scoped)
        }
    }
}
