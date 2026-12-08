package com.raven.app.feature.reader.novel

import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.sitespi.NovelSource
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/** Resolves the chapters inside [volumeIndices], loading lazy volume catalogs on demand. */
internal suspend fun NovelDetailViewModel.resolveChaptersForCache(
    source: NovelSource,
    volumeIndices: List<Int>,
): List<NovelChapterRef> {
    val result = mutableListOf<NovelChapterRef>()
    for (idx in volumeIndices) {
        val vol = _uiState.value.detail?.volumes?.getOrNull(idx) ?: continue
        if (vol.lazyChapters && vol.chapters.isEmpty() && vol.detailUrl.isNotBlank()) {
            _uiState.update { it.copy(cachingLabel = "正在读取「${vol.title}」目录…") }
            val loaded = withContext(dispatchers.io) { source.loadVolumeChapters(vol.detailUrl) }
            _uiState.update { state ->
                val cur = state.detail ?: return@update state
                state.copy(detail = cur.copy(volumes = cur.volumes.withLoadedVolumeChapters(idx, loaded)))
            }
            result += loaded
        } else {
            result += vol.chapters
        }
    }
    return result
}
