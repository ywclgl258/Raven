package com.raven.app.feature.player

import com.raven.app.core.media.cast.LanCastManager
import kotlinx.coroutines.CoroutineScope

internal fun bindPlayerCast(
    manager: LanCastManager?,
    scope: CoroutineScope,
    session: PlayerSessionState,
    playback: PlayerPlaybackPort,
    state: () -> PlayerUiState,
): PlayerCastController = PlayerCastController(
    castManager = manager,
    scope = scope,
    localState = session.localState,
    state = state,
    currentStreamUrl = {
        playback.state.value.currentStream?.url?.takeIf { it.startsWith("http", ignoreCase = true) }
    },
    fallbackUrl = { session.activeTarget.value?.url?.takeIf { it.startsWith("http", ignoreCase = true) } },
    pausePlayback = { playback.pause() },
    message = { text -> session.sideEffects.tryEmit(PlayerSideEffect.ShowMessage(text)) },
    currentSource = {
        val current = state()
        playback.currentLanCastSource(current.siteId, current.mediaId)
    },
    onBeforeExternalLaunch = { session.sideEffects.tryEmit(PlayerSideEffect.SuppressAutoPipOnce) },
)
