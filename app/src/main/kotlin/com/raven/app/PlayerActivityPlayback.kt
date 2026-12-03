package com.raven.app

import android.app.PendingIntent
import android.content.Intent
import android.os.Build

internal fun PlayerActivity.tryStartBackgroundAudioHandoff(): Boolean {
    if (backgroundAudioHandedOff) return true
    if (suppressBackgroundAudioOnce || documentPickerOpen || isFinishing || isChangingConfigurations) return false
    if (!hasPlayer || appLockCoordinator.state.value.isLocked) return false
    if (!latestAppSettings.backgroundAudioPlayback) return false
    val inPip = isInPipMode ||
        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isInPictureInPictureMode)
    if (inPip) return false
    val started = startBackgroundPlayback()
    if (started) backgroundAudioHandedOff = true
    return started
}

private fun PlayerActivity.startBackgroundPlayback(): Boolean {
    if (!canExposePlayback()) return false
    val state = playerViewModel.uiState.value
    val activityIntent = Intent(this, PlayerActivity::class.java)
        .setAction(PlayerActivity.ACTION_SHOW_ACTIVE_PLAYBACK)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    val sessionActivity = PendingIntent.getActivity(this, 0, activityIntent, PendingIntent.FLAG_IMMUTABLE)
    return playbackController.beginBackgroundPlayback(
        sessionActivity, state.title, state.coverUrl, playerViewModel.backgroundProgressCheckpoint(),
    )
}

internal fun PlayerActivity.updatePlayerWindowColorMode() {
    val isPlaying = hasPlayer && playerViewModel.structuralUiState.value.isPlaying
    WindowColorModeController.applyWindowColorMode(
        activity = this,
        role = WindowColorRole.VIDEO_PLAYER,
        isVideoPlaying = isPlaying,
        isInPipMode = isInPipMode,
        isPrivacyLocked = appLockCoordinator.state.value.isLocked,
        safeCoverMode = latestSafeCoverMode,
    )
}

internal fun PlayerActivity.updatePlayerRefreshRate() {
    val allowVideoRateMatch = isInPipMode || (hasPlayer &&
        !appLockCoordinator.state.value.isLocked && playerViewModel.structuralUiState.value.isPlaying &&
        !hasInteractiveOverlay)
    DisplayRefreshRateController.applyHighRefreshRate(
        activity = this,
        allowVideoFrameRateMatching = allowVideoRateMatch,
    )
}

internal fun PlayerActivity.canAccessPlayback(): Boolean = playbackAllowed(includeUnlocked = true)

internal fun PlayerActivity.canExposePlayback(): Boolean = playbackAllowed(includeUnlocked = false)

private fun PlayerActivity.playbackAllowed(includeUnlocked: Boolean): Boolean {
    val policy = privateLibrary.snapshot(includeUnlocked) ?: return false
    val args = deferredLaunchArgs ?: activeLaunchArgs ?: initialLaunchArgs ?: return false
    if (!policy.allowsMedia(args.siteId, args.mediaId)) return false
    val state = if (hasPlayer) playerViewModel.uiState.value else return true
    return state.siteId?.let { policy.allowsMedia(it, state.mediaId) } != false
}
