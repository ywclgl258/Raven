package com.raven.app.feature.reader

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.media.reader.ReaderBuffer
import com.raven.app.core.model.FeatureTutorialIds
import com.raven.app.core.model.ImageUpscaleMode
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.ReaderPreferences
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
internal data class ReaderPreferenceSnapshot(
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
    internal val scope: CoroutineScope,
    internal val dispatchers: AppDispatchers,
    internal val repository: PreferencesRepository,
    internal val siteId: SiteId,
    internal val mediaId: String,
    internal val isInvalidSiteId: Boolean,
    internal val supportsOriginalImages: Boolean,
    internal val state: () -> ReaderUiState,
    internal val update: ((ReaderUiState) -> ReaderUiState) -> Unit,
    internal val pageBuffer: ReaderPageBufferController,
    internal val appendedChapters: ReaderAppendedChapterCache,
    private val resolveConcurrency: (Int) -> Int,
    internal val emitEvent: (ReaderEvent) -> Unit,
    internal val notice: (String) -> Unit,
    private val recommendedOffscreenBudgetBytes: Long = ReaderBuffer.DEFAULT_OFFSCREEN_BUDGET_BYTES,
) {
    internal val writeLock = Mutex()
    internal var writeGeneration = 0L
    internal val observedGeneration = MutableStateFlow<Long?>(0L)
    internal var latestSourceDefault: ReaderPreferences? = null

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
            repository.tutorials.markTutorialSeen(FeatureTutorialIds.READER_SERIAL)
        }
    }

    fun skipAllTutorials() {
        update { it.copy(showReaderTutorial = false) }
        scope.launch(dispatchers.io) {
            repository.tutorials.markTutorialsSeen(FeatureTutorialIds.ALL)
        }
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
        repository.reader.observeBookReaderPreferences(siteId, mediaId),
        repository.reader.observeSiteReaderPreferences(siteId),
        repository.reader.observeGlobalReaderPreferences(),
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
        persistPreferences { repository.reader.saveReaderPreferences(scoped) }
    }

    internal fun persistPreferences(write: suspend () -> Unit) {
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
