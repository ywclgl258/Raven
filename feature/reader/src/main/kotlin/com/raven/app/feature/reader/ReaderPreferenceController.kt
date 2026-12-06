package com.raven.app.feature.reader

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.media.reader.ReaderBuffer
import com.raven.app.core.media.reader.ReaderGeometry
import com.raven.app.core.model.FeatureTutorialIds
import com.raven.app.core.model.ImageUpscaleMode
import com.raven.app.core.model.ReaderColorFilter
import com.raven.app.core.model.ReaderFit
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.ReaderPreferences
import com.raven.app.core.model.ReaderStartPosition
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Effective reader preference plus whether a per-book override currently owns it. */
private data class ReaderPreferenceSnapshot(
    val effective: ReaderPreferences,
    val sourceDefault: ReaderPreferences,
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
    private val recommendedOffscreenBudgetBytes: Long = ReaderBuffer.DEFAULT_OFFSCREEN_BUDGET_BYTES,
) {
    private val writeLock = Mutex()
    private var writeGeneration = 0L
    private val observedGeneration = MutableStateFlow<Long?>(0L)
    private var latestSourceDefault: ReaderPreferences? = null

    private val recommendedBudgetMb: Int = (recommendedOffscreenBudgetBytes / (1024L * 1024L))
        .toInt()
        .coerceIn(READER_MEMORY_BUDGET_MIN_MB, READER_MEMORY_BUDGET_MAX_MB)

    suspend fun initialAppSettings(): AppSettings? = readerResult { repository.currentSettings() }.getOrNull()
        ?.also { settings ->
            val targetPrefetch = settings.readerPrefetchPages.coerceIn(1, ReaderBuffer.MAX_PREFETCH_AHEAD)
            val targetBudgetBytes = resolveEffectiveOffscreenBudgetBytes(
                configuredMb = settings.readerMemoryBudgetMb,
                recommendedBytes = recommendedOffscreenBudgetBytes,
            )
            val targetConcurrency = resolveConcurrency(settings.imageLoadConcurrency)
            val targetUpscale = ImageUpscaleMode.fromFactor(settings.readerImageUpscaleScale)
            pageBuffer.prefetchAhead = targetPrefetch
            pageBuffer.budgetBytes = targetBudgetBytes
            pageBuffer.concurrency = targetConcurrency
            pageBuffer.upscaleMode = targetUpscale
        }

    private fun observeAppSettings() {
        scope.launch(dispatchers.main) {
            repository.settings.collectLatest { appSettings ->
                val targetPrefetch = appSettings.readerPrefetchPages.coerceIn(1, ReaderBuffer.MAX_PREFETCH_AHEAD)
                val targetBudgetBytes = resolveEffectiveOffscreenBudgetBytes(
                    configuredMb = appSettings.readerMemoryBudgetMb,
                    recommendedBytes = recommendedOffscreenBudgetBytes,
                )
                val targetBudgetMb = (targetBudgetBytes / (1024L * 1024L)).toInt()
                val targetConcurrency = resolveConcurrency(appSettings.imageLoadConcurrency)
                val targetUpscale = ImageUpscaleMode.fromFactor(appSettings.readerImageUpscaleScale)
                update { state ->
                    state.copy(
                        showStatusBar = appSettings.readerShowStatusBar, tapZonesEnabled = appSettings.readerTapZonesEnabled,
                        autoSplitWidePages = appSettings.readerAutoSplitWidePages, imageUpscaleMode = targetUpscale,
                        offscreenMemoryBudgetMb = targetBudgetMb, recommendedMemoryBudgetMb = recommendedBudgetMb,
                        showReaderTutorial = !appSettings.hasSeenTutorial(FeatureTutorialIds.READER_SERIAL),
                    )
                }
                val detail = state().detail
                if (detail != null &&
                    pageBuffer.current() != null &&
                    (pageBuffer.prefetchAhead != targetPrefetch ||
                        pageBuffer.budgetBytes != targetBudgetBytes ||
                        pageBuffer.concurrency != targetConcurrency ||
                        pageBuffer.upscaleMode != targetUpscale)
                ) {
                    pageBuffer.rebuild(
                        detail = detail, pageNumbers = state().pageNumbers, sourceRoot = state().sourceRoot,
                        preferOriginal = pageBuffer.preferOriginal, prefetchAhead = targetPrefetch,
                        offscreenBudgetBytes = targetBudgetBytes, maxConcurrency = targetConcurrency, upscaleMode = targetUpscale,
                    )
                    appendedChapters.reattachLiveBuffers(
                        chapters = state().appendedChapters, preferOriginal = pageBuffer.preferOriginal, upscaleMode = targetUpscale,
                    )
                } else {
                    pageBuffer.prefetchAhead = targetPrefetch
                    pageBuffer.budgetBytes = targetBudgetBytes
                    pageBuffer.concurrency = targetConcurrency
                    pageBuffer.upscaleMode = targetUpscale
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
        scope.launch(dispatchers.io) { repository.setReaderAutoSplitWidePages(enabled) }
    }
    fun setImageUpscaleMode(mode: ImageUpscaleMode) {
        update { it.copy(imageUpscaleMode = mode) }
        scope.launch(dispatchers.io) { repository.setReaderImageUpscaleScale(mode.factor) }
    }

    fun observe() {
        observeAppSettings()
        if (isInvalidSiteId) return
        scope.launch(dispatchers.main) {
            observedGeneration.collectLatest { generation ->
                if (generation == null) return@collectLatest
                observeSnapshots().collect { snapshot ->
                    if (observedGeneration.value == generation) apply(snapshot)
                }
            }
        }
    }

    suspend fun currentEffective(): ReaderPreferences = observeSnapshots().first().effective

    private fun observeSnapshots() = combine(
        repository.observeBookReaderPreferences(siteId, mediaId),
        repository.observeSiteReaderPreferences(siteId),
        repository.observeGlobalReaderPreferences(),
    ) { bookOverride, siteOverride, globalDefault ->
        val source = (siteOverride ?: globalDefault).copy(siteId = siteId, mediaId = mediaId)
        ReaderPreferenceSnapshot(
            effective = bookOverride ?: source,
            sourceDefault = source,
            isPerBookOverride = bookOverride != null,
        )
    }

    private fun apply(snapshot: ReaderPreferenceSnapshot) {
        latestSourceDefault = snapshot.sourceDefault
        val nextPreferOriginal = supportsOriginalImages && snapshot.effective.preferOriginalImages
        val detail = state().detail

        update { state ->
            state.copy(
                preferences = snapshot.effective,
                isPerBookOverride = snapshot.isPerBookOverride,
            )
        }

        // Rebuild buffer cleanly when preferOriginal differs from the active buffer while keeping
        // the shared aspect-ratio cache, and keep live appended chapters in sync too.
        if (detail != null && pageBuffer.current() != null && pageBuffer.preferOriginal != nextPreferOriginal) {
            val updated = state()
            pageBuffer.rebuild(
                detail = detail, pageNumbers = updated.pageNumbers,
                sourceRoot = updated.sourceRoot, preferOriginal = nextPreferOriginal,
            )
            appendedChapters.reattachLiveBuffers(chapters = updated.appendedChapters, preferOriginal = nextPreferOriginal)
        }
    }

    fun setPerBookOverride(enabled: Boolean) {
        val current = state().preferences
        update { it.copy(isPerBookOverride = enabled, preferences = if (enabled) current else latestSourceDefault ?: current) }
        persistPreferences {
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
        update { it.copy(isPerBookOverride = false, preferences = latestSourceDefault ?: it.preferences) }
        persistPreferences {
            repository.resetBookReaderPreferences(siteId, mediaId)
            notice("已恢复来源默认设置")
        }
    }

    fun setReadingMode(mode: ReaderMode) {
        val currentState = state()
        val previousMode = currentState.preferences.mode
        val preservedPage = currentState.currentPage
        val preservedOffset = if (mode == ReaderMode.STRIP) currentState.stripScrollOffsetPx else 0
        updatePreferences { it.copy(mode = mode) }
        update { s ->
            val leavingStrip = previousMode == ReaderMode.STRIP && mode != ReaderMode.STRIP
            s.copy(
                autoWebtoonUndoFromMode = null,
                currentWidePageHalf = WidePageHalf.FULL,
                activeStripChapterId = if (leavingStrip) null else s.activeStripChapterId,
                activeStripChapterTitle = if (leavingStrip) null else s.activeStripChapterTitle,
                activeStripChapterPage = if (leavingStrip) null else s.activeStripChapterPage,
                activeStripChapterOffsetPx = if (leavingStrip) 0 else s.activeStripChapterOffsetPx,
                activeStripChapterTotalPages = if (leavingStrip) null else s.activeStripChapterTotalPages,
                pendingStripRestoreOffsetPx = if (previousMode != mode && mode == ReaderMode.STRIP && preservedOffset > 0) {
                    preservedOffset
                } else {
                    null
                },
            )
        }
        if (previousMode != mode && state().pageNumbers.isNotEmpty()) {
            val visible = state().currentSheetPages.toSet()
            pageBuffer.current()?.updateWindow(page = preservedPage, visible = visible)
            emitEvent(ReaderEvent.ScrollToPage(page = preservedPage, scrollOffsetPx = preservedOffset))
        }
    }

    /**
     * Switches the active session into [ReaderMode.STRIP] after [com.raven.app.core.media.reader.AutoWebtoonDetector]
     * identifies a webtoon, without mutating site defaults, and exposes a 3-second undo affordance.
     */
    fun applyAutoWebtoonSwitch(fromMode: ReaderMode) {
        val currentState = state()
        if (currentState.preferences.mode == ReaderMode.STRIP || currentState.isPerBookOverride) return
        val preservedPage = currentState.currentPage
        val preservedOffset = currentState.stripScrollOffsetPx
        update { s ->
            s.copy(
                preferences = s.preferences.copy(mode = ReaderMode.STRIP),
                autoWebtoonUndoFromMode = fromMode,
                currentWidePageHalf = WidePageHalf.FULL,
                pendingStripRestoreOffsetPx = preservedOffset.takeIf { it > 0 },
            )
        }
        if (state().pageNumbers.isNotEmpty()) {
            val visible = state().currentSheetPages.toSet()
            pageBuffer.current()?.updateWindow(page = preservedPage, visible = visible)
            emitEvent(ReaderEvent.ScrollToPage(page = preservedPage, scrollOffsetPx = preservedOffset))
        }
    }

    fun undoAutoWebtoonSwitch() {
        val fromMode = state().autoWebtoonUndoFromMode ?: return
        val preservedPage = state().currentPage
        update { s ->
            s.copy(
                preferences = s.preferences.copy(mode = fromMode),
                autoWebtoonUndoFromMode = null,
                currentWidePageHalf = WidePageHalf.FULL,
                pendingStripRestoreOffsetPx = null,
            )
        }
        if (state().pageNumbers.isNotEmpty()) {
            val visible = state().currentSheetPages.toSet()
            pageBuffer.current()?.updateWindow(page = preservedPage, visible = visible)
            emitEvent(ReaderEvent.ScrollToPage(page = preservedPage, scrollOffsetPx = 0))
        }
    }

    fun dismissAutoWebtoonBanner() {
        if (state().autoWebtoonUndoFromMode != null) {
            update { it.copy(autoWebtoonUndoFromMode = null) }
        }
    }

    fun setTapZonePreset(preset: TapZonePreset) {
        val currentConfig = state().tapZoneConfig
        val nextConfig = TapZoneConfig(
            preset = preset,
            reversed = if (preset == TapZonePreset.OFF) false else currentConfig.reversed,
        )
        val enabled = preset != TapZonePreset.OFF
        update { it.copy(tapZonesEnabled = enabled) }
        updatePreferences { it.copy(tapZonePreset = nextConfig.encode()) }
        scope.launch(dispatchers.io) {
            repository.setReaderTapZonesEnabled(enabled)
        }
    }

    fun setTapZonesReversed(reversed: Boolean) {
        val currentConfig = state().tapZoneConfig
        if (currentConfig.preset == TapZonePreset.OFF) return
        val nextConfig = currentConfig.copy(reversed = reversed)
        updatePreferences { it.copy(tapZonePreset = nextConfig.encode()) }
    }

    fun setStripPageGapDp(gapDp: Int) {
        val clamped = gapDp.coerceIn(0, 24)
        updatePreferences { it.copy(stripPageGapDp = clamped) }
    }

    fun setSmartEdgeBackground(enabled: Boolean) =
        updatePreferences { it.copy(smartEdgeBackground = enabled) }

    fun setAutoWebtoonDetect(enabled: Boolean) =
        updatePreferences { it.copy(autoWebtoonDetect = enabled) }

    fun setMemoryBudgetMb(budgetMb: Int) {
        val clamped = budgetMb.coerceIn(READER_MEMORY_BUDGET_MIN_MB, READER_MEMORY_BUDGET_MAX_MB)
        update { it.copy(offscreenMemoryBudgetMb = clamped) }
        scope.launch(dispatchers.io) {
            repository.setReaderMemoryBudgetMb(clamped)
        }
    }

    fun setReaderFit(fit: ReaderFit) = updatePreferences { it.copy(fit = fit) }

    fun setCropPercent(cropPercent: Int) =
        updatePreferences { it.copy(cropPercent = ReaderGeometry.clampCropPercent(cropPercent)) }

    fun setColorFilter(filter: ReaderColorFilter) = updatePreferences { it.copy(colorFilter = filter) }

    fun setColorFilterIntensity(percent: Int) =
        updatePreferences { it.copy(colorFilterIntensity = ReaderColorFilterMath.clampIntensity(percent)) }

    fun setAutoTrimMargins(enabled: Boolean) = updatePreferences { it.copy(autoTrimMargins = enabled) }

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

    fun updatePreferences(transform: (ReaderPreferences) -> ReaderPreferences) {
        val currentState = state()
        val updated = transform(currentState.preferences)
        if (updated == currentState.preferences) return
        val scoped = if (currentState.isPerBookOverride) {
            updated.copy(siteId = siteId, mediaId = mediaId)
        } else {
            updated.copy(siteId = siteId, mediaId = null)
        }
        if (!currentState.isPerBookOverride) latestSourceDefault = updated
        // Optimistic state update keeps sliders/switches instantaneous with zero lag.
        update { it.copy(preferences = updated) }
        persistPreferences { repository.saveReaderPreferences(scoped) }
    }

    private fun persistPreferences(write: suspend () -> Unit) {
        // Whole-row writes must stay in input order. Suspend observation while an optimistic
        // edit is pending so an earlier Room emission cannot move a running slider backwards.
        val generation = ++writeGeneration
        observedGeneration.value = null
        scope.launch(dispatchers.main, start = CoroutineStart.UNDISPATCHED) {
            writeLock.withLock {
                try {
                    withContext(dispatchers.io) { write() }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    notice("保存阅读设置失败")
                } finally {
                    if (writeGeneration == generation) observedGeneration.value = generation
                }
            }
        }
    }
}
