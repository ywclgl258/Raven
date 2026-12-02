package com.raven.app

import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import com.raven.app.core.media.download.VideoDownloadService
import com.raven.app.core.media.playback.AudioPlaybackController
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.feature.player.PlayerLaunchArgs
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first

internal class MainLaunchRequests {
    var pendingNavigationRoute by mutableStateOf<RavenRoute?>(null)
    var pendingSharedLink by mutableStateOf<SharedLinkPrompt?>(null)
    var pendingLauncherShortcut by mutableStateOf<LauncherShortcut?>(null)
    var pendingOpenActiveAudioWork by mutableStateOf(false)

    fun handleIncomingIntent(intent: Intent?, siteRegistry: SiteRegistry) {
        if (intent == null) return
        LauncherShortcut.fromIntent(intent)?.let { shortcut ->
            pendingLauncherShortcut = shortcut
            return
        }
        if (intent.getBooleanExtra(VideoDownloadService.EXTRA_OPEN_DOWNLOADS, false)) {
            intent.removeExtra(VideoDownloadService.EXTRA_OPEN_DOWNLOADS)
            pendingNavigationRoute = RavenRoute.Downloads()
            return
        }
        if (intent.getBooleanExtra(AudioPlaybackController.EXTRA_OPEN_ACTIVE_AUDIO_WORK, false)) {
            intent.removeExtra(AudioPlaybackController.EXTRA_OPEN_ACTIVE_AUDIO_WORK)
            pendingOpenActiveAudioWork = true
            return
        }
        if (intent.action == RavenUpdateNotifications.ACTION_OPEN_INBOX) {
            intent.action = null
            pendingNavigationRoute = RavenRoute.GlobalInbox
            return
        }

        // 1. Return-from-PlayerActivity route handoff (tag / author / gallery / site account)
        val targetRoute = MainActivityIntentContract.parseNavigateRoute(intent)
        if (targetRoute != null) {
            intent.removeExtra(MainActivityIntentContract.EXTRA_NAVIGATE_ROUTE)
            pendingNavigationRoute = targetRoute
            return
        }

        // 2. External ACTION_SEND text/plain URL sharing
        val sharedText = MainActivityIntentContract.extractSharedText(intent)
        if (!sharedText.isNullOrBlank()) {
            pendingSharedLink = siteRegistry.sharedLinkPrompt(sharedText)
        }
    }
}

internal fun SiteRegistry.sharedLinkPrompt(text: String): SharedLinkPrompt {
    val matched = resolveLinkFromText(text)
    return SharedLinkPrompt(rawText = text, plugin = matched?.first, resolved = matched?.second)
}

internal suspend fun MainActivity.deliverMediaWhenResumed(
    siteId: SiteId,
    mediaId: String,
    open: () -> Unit,
): Boolean {
    val visible = privateLibrary.current().allowsMedia(siteId, mediaId)
    currentCoroutineContext().ensureActive()
    if (!visible || isFinishing || isDestroyed || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return false
    val lock = appLockCoordinator.state.value
    if (!lock.lockInitialized || lock.isLocked) return false
    open()
    return true
}

internal suspend fun MainActivity.openLauncherShortcut(shortcut: LauncherShortcut) {
    when (shortcut) {
        LauncherShortcut.SEARCH -> requests.pendingNavigationRoute = RavenRoute.Search(crossSite = true)
        LauncherShortcut.DOWNLOADS -> requests.pendingNavigationRoute = RavenRoute.Downloads()
        LauncherShortcut.INCOGNITO -> {
            val enabled = !preferencesRepository.settings.first().incognitoMode
            preferencesRepository.setIncognitoMode(enabled)
            if (!enabled) {
                galleryPageRepository.clearIncognitoCache()
            }
            val message = if (enabled) R.string.shortcut_incognito_on else R.string.shortcut_incognito_off
            postHostNotice(getString(message))
        }
        LauncherShortcut.CONTINUE_LATEST -> {
            when (val target = historyRepository.observeShortcutHistory(siteRegistry).first()) {
                is ShortcutHistoryTarget.Audio -> {
                    val progress = target.progress
                    requests.pendingNavigationRoute = RavenRoute.AudioWork(
                        progress.siteId.value, progress.mediaId, progress.url, progress.title, progress.coverUrl,
                    )
                }
                is ShortcutHistoryTarget.Video -> {
                    val progress = target.progress
                    launchPlayer(
                        PlayerLaunchArgs(
                            siteId = progress.siteId,
                            mediaId = progress.mediaId,
                            url = progress.url,
                            title = progress.title,
                            coverUrl = progress.coverUrl,
                            offlineOnly = progress.siteId.isLocal,
                        ),
                    )
                }
                is ShortcutHistoryTarget.Gallery -> {
                    val progress = target.progress
                    requests.pendingNavigationRoute = RavenRoute.Reader(
                        siteId = progress.siteId.value,
                        mediaId = progress.mediaId,
                        url = progress.url,
                        startPage = progress.currentPage.coerceAtLeast(1),
                        offlineOnly = progress.siteId.isLocal,
                        parent = progress.seriesId?.let { seriesId ->
                            RavenRoute.ReaderParent(seriesId, progress.seriesTitle.orEmpty(), progress.seriesUrl.orEmpty())
                        },
                    )
                }
                null -> requests.pendingNavigationRoute = RavenRoute.History
            }
        }
    }
}
