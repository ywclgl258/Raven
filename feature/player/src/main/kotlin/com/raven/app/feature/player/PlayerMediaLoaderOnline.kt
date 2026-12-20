package com.raven.app.feature.player

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.media.playback.PlayerSessionController
import com.raven.app.core.model.PlaybackPreferences
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.sitespi.VideoSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onEmpty
import kotlinx.coroutines.flow.update

internal fun PlayerMediaLoader.onlineDetails(videoSource: VideoSource, url: String): Flow<VideoDetail> =
    flow { emitAll(videoSource.playbackDetails(url)) }
        .onEmpty { throw SiteException.ParseError("加载视频详情失败") }
        // Deliver failures in order: throwing across flowOn can discard an already resolved mirror.
        .map { Result.success(it) }
        .catch { error ->
            if (error is CancellationException) throw error
            if (error !is Exception) throw error
            emit(Result.failure(error))
        }
        .flowOn(session.dispatchers.io)
        .mapNotNull { result ->
            result.onFailure { reportDiscoveryFailure(it) }.getOrNull()
        }

private fun PlayerMediaLoader.reportDiscoveryFailure(error: Throwable) {
    if (!session.localState.value.ui.isLoadingDetail && session.localState.value.ui.detail != null) {
        RavenLog.w("Player", "Additional streams unavailable (${error.javaClass.simpleName})")
        return
    }
    val challenge = error is SiteException.Forbidden && error.isChallenge
    val message = when (error) {
        is SiteException.AuthRequired -> error.message.ifBlank { "该视频需要登录后观看" }
        is SiteException.Forbidden -> if (challenge) "站点要求完成人机验证。" else error.message.ifBlank { "站点拒绝访问" }
        is SiteException.RateLimited -> error.playbackMessage()
        else -> error.message?.takeIf { it.isNotBlank() } ?: "加载视频详情失败"
    }
    session.localState.update {
        it.copy(ui = it.ui.copy(
            isLoadingDetail = false,
            requiresAuth = error is SiteException.AuthRequired,
            challengeRequired = challenge,
            loadError = message,
        ))
    }
}

private fun SiteException.RateLimited.playbackMessage(): String {
    val retry = retryAfterSeconds
    if (retry != null && retry > 0L) return "当前路线已触发站点限流，建议切换代理路线/节点，或 ${retry} 秒后重试"
    return message.takeIf { it.contains("路线") || it.contains("节点") }
        ?: "当前路线已触发站点限流，建议切换代理路线/节点或稍后重试"
}

internal suspend fun PlayerMediaLoader.startOnlinePlayback(
    sourceSiteId: SiteId,
    target: PlayerLaunchArgs,
    detail: VideoDetail,
    preferredQuality: String,
    startPositionMs: Long,
    settings: AppSettings,
) {
    try {
        currentCoroutineContext().ensureActive()
        playback.loadOnline(
            siteId = target.siteId,
            mediaId = target.mediaId,
            sourceUrl = target.url,
            streams = detail.streams,
            preferredQuality = preferredQuality,
            startPositionMs = startPositionMs,
            autoPlay = target.autoplay,
            streamCacheEnabled = settings.streamCacheEnabled,
            seekCacheEnabled = settings.seekCacheEnabled,
        )
        playback.autoAttachSiteSubtitle()
        val vttUrl = detail.seekPreviewVttUrl
        if (!vttUrl.isNullOrBlank()) attachSeekPreview(sourceSiteId, vttUrl)
    } catch (ce: CancellationException) {
        throw ce
    } catch (error: Throwable) {
        session.localState.update {
            it.copy(ui = it.ui.copy(loadError = error.message?.takeIf { it.isNotBlank() } ?: "视频初始化失败"))
        }
    }
}

internal data class PreparedLaunch(
    val args: PlayerLaunchArgs,
    val settings: AppSettings,
    val preferences: PlaybackPreferences,
    val speed: Float,
)

internal suspend fun PlayerMediaLoader.prepareLaunchSettings(args: PlayerLaunchArgs): PreparedLaunch {
    val appSettings = runCatchingCancellable { preferencesRepository.currentSettings() }
        .getOrDefault(AppSettings())
    val prefs = runCatchingCancellable {
        preferencesRepository.playback.observeEffectivePlaybackPreferences(args.siteId).first()
    }.getOrDefault(
        PlaybackPreferences(
            siteId = args.siteId,
            defaultSpeed = appSettings.defaultPlaybackSpeed,
            preferredQuality = appSettings.preferredQuality,
            autoFullscreen = appSettings.autoFullscreen,
        ),
    )
    val speed = (session.localState.value.ui.sessionUserSpeed ?: prefs.defaultSpeed)
        .coerceIn(PlayerSessionController.MIN_SPEED, PlayerSessionController.MAX_SPEED)
    return PreparedLaunch(
        args = args.copy(autoplay = args.autoplay && appSettings.autoplayVideo),
        settings = appSettings,
        preferences = prefs,
        speed = speed,
    )
}
