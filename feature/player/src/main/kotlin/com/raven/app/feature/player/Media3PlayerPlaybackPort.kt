package com.raven.app.feature.player

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import com.raven.app.core.media.playback.PlayerSessionController

/**
 * Production [PlayerPlaybackPort] over Media3: every capability interface is satisfied by a
 * dedicated 1-to-1 delegate, so this class only states the composition.
 */
@OptIn(UnstableApi::class)
class Media3PlayerPlaybackPort(
    private val controller: PlayerSessionController,
) : PlayerPlaybackPort,
    PlayerPlaybackSession by Media3PlayerPlaybackSession(controller),
    PlayerPlaybackTransport by Media3PlayerPlaybackTransport(controller),
    PlayerLoopControl by Media3PlayerLoopControl(controller),
    PlayerTrackPlayback by Media3PlayerTrackPlayback(controller)
