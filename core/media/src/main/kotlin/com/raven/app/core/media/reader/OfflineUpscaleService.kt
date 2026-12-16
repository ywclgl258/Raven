package com.raven.app.core.media.reader

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.ImageUpscaleMode
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** A downloaded gallery/photo work queued for offline AI upscaling. */
data class UpscaleTarget(
    val siteId: SiteId,
    val mediaId: String,
    val url: String,
    val title: String,
)

/** Progress of an offline batch upscale pass; drives the downloads-center banner. */
data class OfflineUpscaleProgress(
    val totalItems: Int = 0,
    val completedItems: Int = 0,
    val totalPages: Int = 0,
    val processedPages: Int = 0,
    val failedPages: Int = 0,
    val currentTitle: String = "",
    val isRunning: Boolean = false,
    val message: String? = null,
)

/**
 * Pre-renders downloaded gallery pages through the AI upscaler and writes the results into
 * [SrBitmapCache], so later reading hits the cache and never pays the per-page GPU cost.
 *
 * Reuses [GalleryPageRepository.loadRenderedPage] with the exact reader cache key, so a page that
 * is upscaled here can be reused by the reader during scrolling.
 */
class OfflineUpscaleService(
    private val repository: GalleryPageRepository,
    private val preferencesRepository: PreferencesRepository,
    private val siteRegistryProvider: () -> SiteRegistry,
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
) {
    private val _progress = MutableStateFlow(OfflineUpscaleProgress())
    val progress: StateFlow<OfflineUpscaleProgress> = _progress.asStateFlow()

    private var job: Job? = null

    /**
     * Starts a batch upscale pass. Returns false when the AI model is not ready, so callers can
     * surface a blocking message instead of silently doing nothing.
     */
    fun start(targets: List<UpscaleTarget>): Boolean {
        if (targets.isEmpty()) return false
        job?.cancel()
        if (!repository.aiUpscaleInstalled()) {
            _progress.value = OfflineUpscaleProgress(message = MODEL_NOT_READY_MESSAGE)
            return false
        }
        _progress.value = OfflineUpscaleProgress(totalItems = targets.size, isRunning = true)
        job = scope.launch(dispatchers.io) {
            try {
                val mode = ImageUpscaleMode.fromFactor(preferencesRepository.settings.first().readerImageUpscaleScale)
                // An explicit offline batch is independent of automatic enhancement while reading.
                val selected = mode.takeIf { it.isEnabled } ?: ImageUpscaleMode.X2
                val ready = repository.aiUpscaleReady(selected)
                currentCoroutineContext().ensureActive()
                if (ready) run(targets, selected) else _progress.value = OfflineUpscaleProgress(message = MODEL_NOT_READY_MESSAGE)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                RavenLog.w(TAG, "Unable to process offline batch", error)
                _progress.value = _progress.value.copy(isRunning = false, message = "离线超分失败，请重试")
            }
        }
        return true
    }

    fun cancel() {
        job?.cancel()
        job = null
        _progress.value = _progress.value.copy(isRunning = false, message = "已取消超分")
    }

    private suspend fun run(targets: List<UpscaleTarget>, mode: ImageUpscaleMode) {
        var processed = 0
        var failed = 0
        var totalPages = 0
        targets.forEachIndexed { index, target ->
            currentCoroutineContext().ensureActive()
            val snapshot = repository.loadDetail(
                siteId = target.siteId,
                mediaId = target.mediaId,
                url = target.url,
                offlineOnly = true,
            )
            val detail = snapshot.detail
            val pages = snapshot.downloadedPages.ifEmpty { (1..detail.pageCount).toList() }
            val preferOriginal = resolvePreferOriginal(target.siteId, target.mediaId)
            totalPages += pages.size
            _progress.value = _progress.value.copy(
                totalPages = totalPages,
                currentTitle = target.title,
            )
            for (page in pages) {
                currentCoroutineContext().ensureActive()
                val aiEnhanced = try {
                    repository.loadRenderedPage(
                        detail = detail,
                        pageIndex = page,
                        preferOriginal = preferOriginal,
                        forceReload = false,
                        offlineOnly = true,
                        sourceRoot = snapshot.sourceRoot,
                        upscaleMode = mode,
                        allowAi = true,
                    ).aiEnhanced
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    RavenLog.w(TAG, "Offline upscale failed for ${target.title} page $page", error)
                    false
                }
                if (aiEnhanced) processed++ else failed++
                _progress.value = _progress.value.copy(
                    processedPages = processed,
                    failedPages = failed,
                    completedItems = if (page == pages.last()) index + 1 else index,
                )
            }
        }
        _progress.value = _progress.value.copy(
            isRunning = false,
            completedItems = targets.size,
            processedPages = processed,
            failedPages = failed,
            message = if (failed > 0) "超分完成，${failed} 页未能增强" else "超分完成",
        )
    }

    private suspend fun resolvePreferOriginal(siteId: SiteId, mediaId: String): Boolean {
        val supportsOriginal = siteRegistryProvider().get(siteId)
            ?.descriptor?.hasCapability(SiteCapability.ORIGINAL_IMAGES) == true
        if (!supportsOriginal) return false
        return preferencesRepository.reader.observeEffectiveReaderPreferences(siteId, mediaId)
            .first()
            .preferOriginalImages
    }

    private companion object {
        const val TAG = "OfflineUpscale"
        const val MODEL_NOT_READY_MESSAGE = "QuickSRNet 未就绪，请在设置中下载引擎和模型"
    }
}
