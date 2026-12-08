package com.raven.app.feature.player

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
    val retryPlayback: () -> Unit,
    val stopPlayback: () -> Unit,
    val setSleepTimerMinutes: (Int) -> Unit,
    val setSleepAfterCurrentTrack: () -> Unit,
    val cancelSleepTimer: () -> Unit,
    val setSpeed: (Float) -> Unit,
    val setShelfMembership: (String, Boolean) -> Unit,
    val createShelfAndAdd: (String) -> Unit,
    val toggleFavorite: () -> Unit,
    val downloadToLibrary: () -> Unit,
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
    retryPlayback = viewModel::retryPlayback,
    stopPlayback = viewModel::stopPlayback,
    setSleepTimerMinutes = viewModel::setSleepTimerMinutes,
    setSleepAfterCurrentTrack = viewModel::setSleepAfterCurrentTrack,
    cancelSleepTimer = viewModel::cancelSleepTimer,
    setSpeed = viewModel::setSpeed,
    setShelfMembership = viewModel::setShelfMembership,
    createShelfAndAdd = viewModel::createShelfAndAdd,
    toggleFavorite = viewModel::toggleFavorite,
    downloadToLibrary = viewModel::downloadToLibrary,
)
