package com.raven.app.feature.player

import android.net.Uri
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.VideoStream
import kotlinx.coroutines.flow.update

/**
 * PlayerViewModel actions as same-package extensions; call sites are unchanged.
 */

internal fun PlayerViewModel.updateSeekStepSecondsPreference(seconds: Int) = settings.updateSeekStepSecondsPreference(seconds)

internal fun PlayerViewModel.updateGestureSensitivitySecondsPreference(seconds: Int) = settings.updateGestureSensitivitySecondsPreference(seconds)

internal fun PlayerViewModel.updateAutoFullscreenPreference(enabled: Boolean) = settings.updateAutoFullscreenPreference(enabled)

internal fun PlayerViewModel.updateAutoDownloadPreference(enabled: Boolean) = settings.updateAutoDownloadPreference(enabled)

internal fun PlayerViewModel.resetSitePlaybackPreferences() = settings.resetSitePlaybackPreferences()

internal fun PlayerViewModel.selectAudioTrack(groupIndex: Int, trackIndex: Int) = subtitles.selectAudioTrack(groupIndex, trackIndex)

internal fun PlayerViewModel.selectSubtitleTrack(groupIndex: Int, trackIndex: Int) = subtitles.selectSubtitleTrack(groupIndex, trackIndex)

internal fun PlayerViewModel.disableSubtitles() = subtitles.disableSubtitles()

internal fun PlayerViewModel.selectExternalSubtitle() = playback.selectExternalSubtitle()

internal fun PlayerViewModel.setSubtitleOffsetSeconds(seconds: Float) = subtitles.setSubtitleOffsetSeconds(seconds)

internal fun PlayerViewModel.adjustSubtitleOffsetMs(deltaMs: Int) = subtitles.adjustSubtitleOffsetMs(deltaMs)

internal fun PlayerViewModel.loadPickedSubtitle(targetKey: String, uri: Uri) = subtitles.loadPickedSubtitle(targetKey, uri)

internal fun PlayerViewModel.removeExternalSubtitle() = subtitles.removeExternalSubtitle()

internal fun PlayerViewModel.setActiveSheetOpen(open: Boolean) { session.activeSheetOpen.value = open }

internal fun PlayerViewModel.setLocked(locked: Boolean) = localState.update { it.copy(ui = it.ui.copy(isLocked = locked)) }

internal fun PlayerViewModel.toggleLock() = localState.update { it.copy(ui = it.ui.copy(isLocked = !it.ui.isLocked)) }

internal fun PlayerViewModel.setFullscreenState(fullscreen: Boolean) = localState.update { it.copy(ui = it.ui.copy(isFullscreen = fullscreen)) }

internal fun PlayerViewModel.setSleepTimerMinutes(minutes: Int): Boolean = sleepTimer.setMinutes(minutes)

internal fun PlayerViewModel.cancelSleepTimer() = sleepTimer.cancel()

internal fun PlayerViewModel.evaluateSleepTimerTick(nowElapsedMs: Long = session.elapsedRealtimeMs()): Boolean = sleepTimer.evaluateTick(nowElapsedMs)

internal fun PlayerViewModel.launchSystemExternalPlayer(): Boolean = cast.launchExternalPlayer()

internal fun PlayerViewModel.toggleWatchLater() = library.toggleWatchLater()

internal fun PlayerViewModel.setShelfMembership(shelfId: String, add: Boolean) = library.setShelfMembership(shelfId, add)

internal fun PlayerViewModel.createShelfAndAdd(name: String) = library.createShelfAndAdd(name)

internal fun PlayerViewModel.toggleFavorite() = library.toggleFavorite()

internal fun PlayerViewModel.hasVideoDownloadSource(siteId: SiteId?): Boolean = mediaLoader.hasVideoDownloadSource(siteId)

internal fun PlayerViewModel.enqueueDownload(stream: VideoStream? = null, groupName: String = "") = library.enqueueDownload(stream, groupName)

internal fun PlayerViewModel.toggleLike() = library.toggleLike()

internal fun PlayerViewModel.toggleTagSubscription(tag: TagRef) = library.toggleTagSubscription(tag)

internal fun PlayerViewModel.toggleTagFavorite(tag: TagRef) = library.toggleTagFavorite(tag)
