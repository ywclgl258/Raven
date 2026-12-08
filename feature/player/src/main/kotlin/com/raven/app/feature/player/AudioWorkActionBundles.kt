package com.raven.app.feature.player

import com.raven.app.core.media.playback.AudioEqualizerPreset
import com.raven.app.core.model.MediaItem

/**
 * Action bundle for the audio-work cluster, built at [AudioWorkScreen] so the viewport/body/sheet
 * composables never receive [AudioWorkViewModel] directly.
 */
internal class AudioWorkActions(
    val advanceQueue: ((MediaItem, String) -> Unit) -> Unit,
    val playPrimaryAction: () -> Unit,
    val restartFromBeginning: () -> Unit,
    val selectTrack: (Int) -> Unit,
    val reload: () -> Unit,
    val seekTo: (Long) -> Unit,
    val seekBy: (Long) -> Unit,
    val skipToPreviousTrack: () -> Unit,
    val skipToNextTrack: () -> Unit,
    val cycleRepeatMode: () -> Unit,
    val toggleShuffle: () -> Unit,
    val retryPlayback: () -> Unit,
    val stopPlayback: () -> Unit,
    val setSleepTimerMinutes: (Int) -> Unit,
    val setSleepAfterCurrentTrack: () -> Unit,
    val cancelSleepTimer: () -> Unit,
    val setSpeed: (Float) -> Unit,
    val setSeekStepSeconds: (Int) -> Unit,
    val setShelfMembership: (String, Boolean) -> Unit,
    val createShelfAndAdd: (String) -> Unit,
    val toggleFavorite: () -> Unit,
    val downloadToLibrary: () -> Unit,
    val movePlaybackTrack: (Int, Int) -> Unit,
    val removePlaybackTrack: (Int) -> Unit,
    val moveQueueItem: (Int, Int) -> Unit,
    val removeQueueItem: (Int) -> Unit,
    val setEqualizerEnabled: (Boolean) -> Unit,
    val setEqualizerBand: (Int, Int) -> Unit,
    val applyEqualizerPreset: (AudioEqualizerPreset) -> Unit,
    val openLyrics: () -> Unit,
)

internal fun audioWorkActions(viewModel: AudioWorkViewModel) = AudioWorkActions(
    advanceQueue = viewModel::advanceQueue,
    playPrimaryAction = viewModel::playPrimaryAction,
    restartFromBeginning = viewModel::restartFromBeginning,
    selectTrack = viewModel::selectTrack,
    reload = viewModel::reload,
    seekTo = viewModel::seekTo,
    seekBy = viewModel::seekBy,
    skipToPreviousTrack = viewModel::skipToPreviousTrack,
    skipToNextTrack = viewModel::skipToNextTrack,
    cycleRepeatMode = viewModel::cycleRepeatMode,
    toggleShuffle = viewModel::toggleShuffle,
    retryPlayback = viewModel::retryPlayback,
    stopPlayback = viewModel::stopPlayback,
    setSleepTimerMinutes = viewModel::setSleepTimerMinutes,
    setSleepAfterCurrentTrack = viewModel::setSleepAfterCurrentTrack,
    cancelSleepTimer = viewModel::cancelSleepTimer,
    setSpeed = viewModel::setSpeed,
    setSeekStepSeconds = viewModel::setSeekStepSeconds,
    setShelfMembership = viewModel::setShelfMembership,
    createShelfAndAdd = viewModel::createShelfAndAdd,
    toggleFavorite = viewModel::toggleFavorite,
    downloadToLibrary = viewModel::downloadToLibrary,
    movePlaybackTrack = viewModel::movePlaybackTrack,
    removePlaybackTrack = viewModel::removePlaybackTrack,
    moveQueueItem = viewModel::moveQueueItem,
    removeQueueItem = viewModel::removeQueueItem,
    setEqualizerEnabled = viewModel::setEqualizerEnabled,
    setEqualizerBand = viewModel::setEqualizerBand,
    applyEqualizerPreset = viewModel::applyEqualizerPreset,
    openLyrics = viewModel::openLyrics,
)
