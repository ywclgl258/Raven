package com.raven.app.feature.player

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.hasEpisodes
import com.raven.app.core.model.sourceId
import com.raven.app.core.sitespi.PlaybackSourceState
import com.raven.app.core.sitespi.playbackSources
import com.raven.app.core.sitespi.withPlaybackSources
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val stateLabels = mapOf(
    PlaybackSourceState.CHECKING to "探测中",
    PlaybackSourceState.READY to "可播放",
    PlaybackSourceState.EXTERNAL to "站外播放",
    PlaybackSourceState.REGION_RESTRICTED to "地区限制",
    PlaybackSourceState.FAILED to "暂时失败",
)

internal val PlaybackSourceState.displayName: String get() = stateLabels.getValue(this)

internal fun VideoDetail.sourceFallbackMessage(): String {
    if (hasEpisodes) return "当前线路暂不可用，请切换线路或在原站播放"
    val states = playbackSources.values
    return when {
        PlaybackSourceState.FAILED in states -> "部分线路暂时失败，可在「线路与清晰度」中单独重试"
        PlaybackSourceState.REGION_RESTRICTED in states -> "线路受地区限制，可查看原站选源"
        else -> "此站使用网页播放器，可通过「站外播放」在原页选源"
    }
}

internal fun PlayerMediaLoader.retryPlaybackSource(id: String) {
    val target = session.activeTarget.value ?: return
    val previous = session.localState.value.ui.detail ?: return
    val states = previous.playbackSources
    if (states[id] != PlaybackSourceState.FAILED || PlaybackSourceState.CHECKING in states.values ||
        target.offlineOnly || sourceRetryJob?.isActive == true || refreshStreamJob?.isActive == true
    ) return
    val source = siteRegistry.record(target.siteId)?.videoSource ?: return
    val pending = previous.withPlaybackSources(mapOf(id to PlaybackSourceState.CHECKING))
    session.localState.update { it.copy(ui = it.ui.copy(detail = pending)) }
    sourceRetryJob = session.scope.launch {
        val result = runCatchingCancellable {
            withContext(session.dispatchers.io) { source.retryPlaybackSource(target.url, id) }
        }
        currentCoroutineContext().ensureActive()
        if (session.activeTarget.value != target || session.localState.value.ui.detail !== pending) return@launch
        val detail = previous.withRetryResult(id, result)
        when {
            detail.streams == previous.streams -> publishRetryDetail(detail)
            previous.streams.isNotEmpty() -> {
                addDiscoveredStreams(detail)
                if (session.localState.value.ui.detail === pending) publishRetryDetail(previous)
            }
            else -> {
                publishRetryDetail(detail)
                startOnlinePlayback(
                    target.siteId, target.copy(autoplay = false), detail,
                    session.effectivePlaybackPrefs.value.preferredQuality,
                    session.localState.value.ui.resumedFromMs ?: 0L, session.latestAppSettings.value,
                )
            }
        }
    }
}

private fun PlayerMediaLoader.publishRetryDetail(detail: VideoDetail) {
    session.localState.update { local ->
        val message = if (detail.streams.isEmpty()) detail.sourceFallbackMessage() else null
        local.copy(ui = local.ui.copy(detail = detail, loadError = message))
    }
}

private fun VideoDetail.withRetryResult(id: String, result: Result<VideoDetail?>): VideoDetail {
    val response = result.onFailure {
        RavenLog.w("Player", "Source retry failed (${it.javaClass.simpleName})")
    }.getOrNull()?.takeIf {
        it.item.siteId == item.siteId && it.item.id == item.id && it.item.url == item.url
    }
    val additions = response?.streams.orEmpty().filter { it.sourceId == id }
    val state = when {
        additions.isNotEmpty() -> PlaybackSourceState.READY
        result.exceptionOrNull() is SiteException.RegionRestricted -> PlaybackSourceState.REGION_RESTRICTED
        else -> response?.playbackSources?.get(id)?.takeIf {
            it == PlaybackSourceState.EXTERNAL || it == PlaybackSourceState.REGION_RESTRICTED
        } ?: PlaybackSourceState.FAILED
    }
    return copy(streams = streams + additions).withPlaybackSources(mapOf(id to state))
}
