package com.raven.app.feature.reader.novel

import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.media.storage.resolveDetailCacheAccess
import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.model.NovelDetail
import com.raven.app.core.sitespi.NovelSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/** Privacy & freshness policy for [NovelDetailViewModel]'s memory + disk SWR detail snapshots. */
data class NovelDetailCachePolicy(
    val preferencesRepository: PreferencesRepository? = null,
    val sessionStore: SiteSessionStore? = null,
    val privateLibrary: PrivateLibraryAccess? = null,
    val clockMs: () -> Long = System::currentTimeMillis,
)

internal const val NOVEL_DETAIL_FRESH_TTL_MS: Long = 5L * 60L * 1_000L

internal suspend fun NovelDetailViewModel.resolveNovelCacheContext(plugin: SitePlugin?) =
    resolveDetailCacheAccess(
        siteId, route.mediaId, plugin, siteRegistry.version(siteId),
        cachePolicy.preferencesRepository?.currentSettings(), cachePolicy.sessionStore,
        cachePolicy.privateLibrary, dispatchers.io,
    )

internal suspend fun NovelDetailViewModel.persistNovelDetailSnapshot(detail: NovelDetail, plugin: SitePlugin?) {
    if (route.offlineOnly || siteId.isLocal || route.url.isBlank()) return
    val ctx = resolveNovelCacheContext(plugin)
    if (ctx != detailAccess && !ctx.incognito) return
    val snapshot = NovelDetailSnapshot(
        url = route.url,
        authEpoch = ctx.authEpoch,
        pluginVersion = ctx.pluginVersion,
        savedAtMs = cachePolicy.clockMs(),
        detail = detail,
    )
    withContext(dispatchers.io) {
        novelChapterCache.writeDetailSnapshot(
            siteId = siteId,
            novelId = route.mediaId,
            snapshot = snapshot,
            incognito = ctx.incognito,
            allowDisk = ctx.allowDisk,
        )
    }
}

internal fun mergePreservedLazyVolumes(previous: NovelDetail, fresh: NovelDetail): NovelDetail {
    if (previous.volumes.none { it.chapters.isNotEmpty() && it.detailUrl.isNotBlank() }) return fresh
    val loadedByKey = previous.volumes
        .filter { it.chapters.isNotEmpty() && (it.id.isNotBlank() || it.detailUrl.isNotBlank()) }
        .associateBy { it.id.ifBlank { it.detailUrl } }
    if (loadedByKey.isEmpty()) return fresh
    return fresh.copy(
        volumes = fresh.volumes.map { volume ->
            if (volume.lazyChapters && volume.chapters.isEmpty()) {
                val preserved = loadedByKey[volume.id.ifBlank { volume.detailUrl }]
                if (preserved != null) volume.copy(chapters = preserved.chapters) else volume
            } else {
                volume
            }
        },
    )
}

/** Resolves the chapters inside [volumeIndices], loading lazy volume catalogs on demand. */
internal suspend fun NovelDetailViewModel.resolveChaptersForCache(
    source: NovelSource,
    volumeIndices: List<Int>,
): List<NovelChapterRef> {
    val result = mutableListOf<NovelChapterRef>()
    var updatedAnyVolume = false
    for (idx in volumeIndices) {
        val vol = _uiState.value.detail?.volumes?.getOrNull(idx) ?: continue
        if (vol.lazyChapters && vol.chapters.isEmpty() && vol.detailUrl.isNotBlank()) {
            _uiState.update { it.copy(cachingLabel = "正在读取「${vol.title}」目录…") }
            val loaded = withContext(dispatchers.io) { source.loadVolumeChapters(vol.detailUrl) }
            _uiState.update { state ->
                val cur = state.detail ?: return@update state
                state.copy(detail = cur.copy(volumes = cur.volumes.withLoadedVolumeChapters(idx, loaded)))
            }
            updatedAnyVolume = true
            result += loaded
        } else {
            result += vol.chapters
        }
    }
    if (updatedAnyVolume) {
        _uiState.value.detail?.let { persistNovelDetailSnapshot(it, siteRegistry.get(siteId)) }
    }
    return result
}
