package com.raven.app.feature.player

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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/** Loads the online detail; on failure publishes the mapped error state and returns `null`. */
internal suspend fun PlayerMediaLoader.fetchOnlineDetail(videoSource: VideoSource, url: String): VideoDetail? =
    try {
        withContext(session.dispatchers.io) {
            videoSource.loadVideoDetail(url)
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (auth: SiteException.AuthRequired) {
        session.localState.update {
            it.copy(
                ui = it.ui.copy(
                    isLoadingDetail = false,
                    requiresAuth = true,
                    challengeRequired = false,
                    loadError = auth.message.ifBlank { "该视频需要登录后观看" },
                ),
            )
        }
        null
    } catch (forbidden: SiteException.Forbidden) {
        session.localState.update {
            it.copy(
                ui = it.ui.copy(
                    isLoadingDetail = false,
                    requiresAuth = false,
                    challengeRequired = forbidden.isChallenge,
                    loadError = if (forbidden.isChallenge) "站点要求完成人机验证。" else forbidden.message.ifBlank { "站点拒绝访问" },
                ),
            )
        }
        null
    } catch (limited: SiteException.RateLimited) {
        val retry = limited.retryAfterSeconds
        val msg = if (retry != null && retry > 0L) {
            "当前路线已触发站点限流，建议切换代理路线/节点，或 ${retry} 秒后重试"
        } else {
            limited.message.takeIf { it.contains("路线") || it.contains("节点") }
                ?: "当前路线已触发站点限流，建议切换代理路线/节点或稍后重试"
        }
        session.localState.update {
            it.copy(
                ui = it.ui.copy(
                    isLoadingDetail = false,
                    requiresAuth = false,
                    challengeRequired = false,
                    loadError = msg,
                ),
            )
        }
        null
    } catch (error: Throwable) {
        session.localState.update {
            it.copy(
                ui = it.ui.copy(
                    isLoadingDetail = false,
                    requiresAuth = false,
                    challengeRequired = false,
                    loadError = error.message?.takeIf { msg -> msg.isNotBlank() } ?: "加载视频详情失败",
                ),
            )
        }
        null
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
