package com.raven.app

import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal fun PlayerActivity.leavePlayback() {
    if (suppressAutoPipOnce) {
        suppressAutoPipOnce = false
        return
    }
    if (documentPickerOpen || !hasPlayer || appLockCoordinator.state.value.isLocked ||
        !canExposePlayback()
    ) return
    if (latestAppSettings.backgroundAudioPlayback) {
        // Android 12–16 (API 31+) may revoke foreground-service start eligibility by onStop().
        // Hand off to RavenPlaybackService while the Activity is still leaving the foreground.
        tryStartBackgroundAudioHandoff()
        return
    }
    if (initialLaunchArgs != null &&
        Build.VERSION.SDK_INT in Build.VERSION_CODES.O until Build.VERSION_CODES.S &&
        !isInPictureInPictureMode
    ) {
        val state = playerViewModel.uiState.value
        if (state.isPlaying) {
            val ratio = if (state.videoWidth > 0 && state.videoHeight > 0) {
                state.videoWidth to state.videoHeight
            } else {
                16 to 9
            }
            enterPipMode(ratio)
        }
    }
}

@RequiresApi(Build.VERSION_CODES.O)
internal fun PlayerActivity.handlePipChange(isInPictureInPictureMode: Boolean) {
    isInPipMode = isInPictureInPictureMode
    if (isInPictureInPictureMode && (appLockCoordinator.state.value.isLocked || !canExposePlayback())) {
        finish()
        return
    }
    if (isInPictureInPictureMode) {
        privateSpace.lock()
        playbackController.setPlaybackHostVisible(true)
        // PiP activities stay started, so the process-wide lifecycle callback never sees a
        // background transition. Arm the lock timeout explicitly while the video is floating.
        privateSpace.onForegroundChanged(false)
        appLockCoordinator.onAppBackgrounded()
        armPipLockTimer()
    } else {
        pipLockTimerJob?.cancel()
        pipLockTimerJob = null
        privateSpace.onForegroundChanged(true)
        appLockCoordinator.onAppForegrounded()
    }
    updatePlayerRefreshRate()
    updatePlayerWindowColorMode()
    if (!isInPictureInPictureMode && isFullscreen) {
        window.showSystemBars(false)
    }
}

private fun PlayerActivity.armPipLockTimer() {
    pipLockTimerJob?.cancel()
    val timeoutMs = appLockCoordinator.backgroundLockTimeoutMillis()
    pipLockTimerJob = timeoutMs?.let { delayMillis ->
        lifecycleScope.launch {
            delay(delayMillis)
            appLockCoordinator.onAppForegrounded()
        }
    }
}

internal fun PlayerActivity.updatePipParams(sourceRectHint: android.graphics.Rect? = latestVideoBounds) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) || !hasPlayer) return
    val state = playerViewModel.uiState.value
    val ratio = if (state.videoWidth > 0 && state.videoHeight > 0) {
        state.videoWidth to state.videoHeight
    } else {
        16 to 9
    }
    val policy = WindowExperienceController.resolvePipParamsPolicy(
        PipPolicyInput(
            sdkInt = Build.VERSION.SDK_INT,
            isPlaying = state.isPlaying,
            isLocked = appLockCoordinator.state.value.isLocked,
            canExposePlayback = canExposePlayback(),
            documentPickerOpen = documentPickerOpen,
            suppressAutoPipOnce = suppressAutoPipOnce,
            backgroundAudioPlayback = latestAppSettings.backgroundAudioPlayback,
            autoPipEnabled = latestAppSettings.autoPipEnabled,
            isInPipMode = isInPipMode,
            rawSourceRect = sourceRectHint?.toPipRectBounds(),
            viewportWidth = window.decorView.width,
            viewportHeight = window.decorView.height,
        ),
    )
    if (!policy.supported) return
    val builder = PictureInPictureParams.Builder()
        .setAspectRatio(PlayerActivity.toSafePipRational(ratio))
    policy.sourceRectHint?.let { builder.setSourceRectHint(it.toAndroidRect()) }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        builder.setActions(buildPipActions(state.isPlaying))
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        builder.setSeamlessResizeEnabled(policy.seamlessResizeEnabled)
        builder.setAutoEnterEnabled(policy.autoEnterEnabled)
    }
    runCatching {
        setPictureInPictureParams(builder.build())
    }
}

internal fun PlayerActivity.enterPipMode(aspectRatio: Pair<Int, Int>?) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !canExposePlayback()) return
    if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return

    val builder = PictureInPictureParams.Builder()
        .setAspectRatio(PlayerActivity.toSafePipRational(aspectRatio))
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        builder.setActions(buildPipActions(playerViewModel.uiState.value.isPlaying))
    }
    val normalizedHint = WindowExperienceController.normalizeSourceRectHint(
        raw = latestVideoBounds?.toPipRectBounds(),
        viewportWidth = window.decorView.width,
        viewportHeight = window.decorView.height,
    )
    normalizedHint?.let { builder.setSourceRectHint(it.toAndroidRect()) }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        builder.setSeamlessResizeEnabled(true)
    }
    runCatching {
        if (enterPictureInPictureMode(builder.build())) isInPipMode = true
    }
}
