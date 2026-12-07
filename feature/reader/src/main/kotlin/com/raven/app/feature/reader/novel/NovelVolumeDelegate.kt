package com.raven.app.feature.reader.novel

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Lazily loads chapter lists for per-volume lazy catalogs (copy-manga style). */
internal class NovelVolumeDelegate(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val siteId: SiteId,
    private val siteRegistry: SiteRegistry,
    private val state: () -> NovelReaderUiState,
    private val update: ((NovelReaderUiState) -> NovelReaderUiState) -> Unit,
) {
    private val volumeLoadJobs = mutableMapOf<String, Job>()

    fun ensureLoaded(volumeIndex: Int) {
        val vol = state().volumes.getOrNull(volumeIndex) ?: return
        if (!vol.lazyChapters || vol.chapters.isNotEmpty() || vol.detailUrl.isBlank()) return
        val key = vol.id.ifBlank { volumeIndex.toString() }
        if (volumeLoadJobs[key]?.isActive == true) return
        update { it.copy(loadingVolumeIds = it.loadingVolumeIds + key, volumeErrors = it.volumeErrors - key) }
        volumeLoadJobs[key] = scope.launch {
            try {
                val chapters = withContext(dispatchers.io) { fetchLazyVolumeChapters(siteRegistry, siteId, vol) }
                update { st ->
                    st.copy(
                        volumes = st.volumes.withLoadedVolumeChapters(volumeIndex, chapters),
                        loadingVolumeIds = st.loadingVolumeIds - key,
                    )
                }
            } catch (ce: CancellationException) {
                update { it.copy(loadingVolumeIds = it.loadingVolumeIds - key) }
                throw ce
            } catch (error: Throwable) {
                val msg = error.message?.takeIf(String::isNotBlank) ?: "分卷目录加载失败"
                update { it.copy(loadingVolumeIds = it.loadingVolumeIds - key, volumeErrors = it.volumeErrors + (key to msg)) }
            }
        }
    }

    fun ensureActiveLoaded(chapterId: String?, route: RavenRoute.NovelReader) {
        val idx = resolveVolumeIndexForChapter(state().volumes, chapterId ?: route.chapterId)
        if (idx >= 0) ensureLoaded(idx)
    }
}
