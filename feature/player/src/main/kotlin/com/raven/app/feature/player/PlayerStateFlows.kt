package com.raven.app.feature.player

import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.media.download.PlaybackQueueStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingCommand
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn

internal class PlayerStateFlows(
    scope: CoroutineScope,
    session: PlayerSessionState,
    playback: PlayerPlaybackPort,
    queueStore: PlaybackQueueStore,
    library: PlayerLibraryCoordinator,
    preferences: PreferencesRepository,
) {
    // Both replay caches must be dropped for a private launch, even when no player UI is observing.
    @OptIn(ExperimentalCoroutinesApi::class)
    private val sharing = SharingStarted { subscribers ->
        combine(subscribers, session.activeTarget) { count, target ->
            when {
                count > 0 -> SharingCommand.START
                target?.watchLaterEpoch != null -> SharingCommand.STOP_AND_RESET_REPLAY_CACHE
                else -> SharingCommand.STOP
            }
        }.distinctUntilChanged().mapLatest { command ->
            if (command == SharingCommand.STOP) delay(5_000L)
            command
        }
    }

    val uiState = combine(
        session.activeTarget,
        session.localState,
        library.bindings,
        preferences.settings,
        combine(playback.state, queueStore.currentSession) { engine, queue -> engine to queue },
    ) { target, local, personal, appSettings, (engine, queueSession) ->
        buildPlayerUiState(
            target = target,
            local = local,
            personal = personal,
            appSettings = appSettings,
            engine = engine,
            queueSession = queueSession,
            tagDictionary = library.tagDictionary,
        )
    }.stateIn(scope, sharing, PlayerUiState())

    val progressState = combine(session.activeTarget, playback.state) { target, engine ->
        val matches = engine.isInitialized && target != null &&
            engine.siteId == target.siteId && engine.mediaId == target.mediaId
        if (matches) {
            PlayerProgressSnapshot(
                positionMs = engine.positionMs,
                bufferedPositionMs = engine.bufferedPositionMs,
                durationMs = engine.durationMs,
            )
        } else {
            PlayerProgressSnapshot()
        }
    }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000L), PlayerProgressSnapshot())

    val structuralUiState = uiState
        .map { it.copy(positionMs = 0L, bufferedPositionMs = 0L) }
        .distinctUntilChanged()
        .stateIn(scope, sharing, PlayerUiState())
}
