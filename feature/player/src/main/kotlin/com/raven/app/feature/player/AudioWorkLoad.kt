package com.raven.app.feature.player

import androidx.lifecycle.viewModelScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.VideoDetail
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun AudioWorkViewModel.loadContent() {
    loadJob?.cancel()
    loadJob = viewModelScope.launch {
        try {
            if (privateLibrary?.snapshot()?.allowsMedia(siteId, route.mediaId) == false) {
                contentState.update {
                    it.copy(isLoading = false, loadError = "请先解锁私密空间后查看该音声作品")
                }
                return@launch
            }
            val remoteDetail = withContext(dispatchers.io) {
                loadAudioWorkDetail(siteRegistry, siteId, route)
            }
            val detail = withContext(dispatchers.io) { libraryDownload.offlineDetail(remoteDetail, siteId) }
            val resolvedMediaId = detail.item.id.ifBlank { route.mediaId }
            val emptyStreamError = if (detail.streams.isEmpty()) "该作品暂无可播放的音频轨" else null
            // 音声详情默认保持待播/浏览态（绝不自动起播），仅预读历史听音进度供用户显式点击播放时续播。
            val saved = if (detail.streams.isNotEmpty()) {
                loadSavedAudioProgress(historyRepository, dispatchers, siteId, resolvedMediaId, route.mediaId)
            } else {
                null
            }
            val (resumeTrack, resumePosMs) = AudioWorkViewModel.resolveAudioResumeTarget(saved, detail.streams.size)
            val resumeTarget = if (detail.streams.isNotEmpty() && (resumeTrack > 0 || resumePosMs > 0L)) {
                AudioResumeTarget(
                    trackIndex = resumeTrack,
                    positionMs = resumePosMs,
                )
            } else {
                null
            }
            contentState.update {
                it.copy(
                    isLoading = false,
                    detail = detail,
                    loadError = emptyStreamError,
                    savedResume = resumeTarget,
                )
            }
            cacheDetailTagsIfAllowed(resolvedMediaId, detail)
            historyRepository?.observeWatchProgress(siteId, resolvedMediaId)?.collect { progress ->
                val (track, position) = AudioWorkViewModel.resolveAudioResumeTarget(progress, detail.streams.size)
                val resume = AudioResumeTarget(track, position).takeIf { track > 0 || position > 0L }
                contentState.update { it.copy(savedResume = resume) }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: SiteException) {
            contentState.update {
                it.copy(isLoading = false, loadError = error.message.ifBlank { "加载失败" })
            }
        } catch (error: Throwable) {
            contentState.update {
                it.copy(isLoading = false, loadError = error.message ?: "加载失败")
            }
        }
    }
}

private suspend fun AudioWorkViewModel.isIncognitoNow(): Boolean {
    if (latestAppSettings.value.isIncognitoForSite(siteId)) return true
    val repo = preferencesRepository ?: return false
    return runCatching { repo.currentSettings().isIncognitoForSite(siteId) }.getOrDefault(false)
}

private fun AudioWorkViewModel.cacheDetailTagsIfAllowed(resolvedMediaId: String, detail: VideoDetail) {
    val repo = mediaTagCacheRepository ?: return
    if (siteId.isLocal || resolvedMediaId.isBlank()) return
    val allTags = detail.tags + detail.characters + detail.categories + detail.item.tags
    if (allTags.isEmpty()) return
    viewModelScope.launch(dispatchers.io) {
        if (!isIncognitoNow()) {
            runCatching { repo.upsertTags(siteId, resolvedMediaId, allTags) }
        }
    }
}
