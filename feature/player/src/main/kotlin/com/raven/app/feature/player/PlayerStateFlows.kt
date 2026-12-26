package com.raven.app.feature.player

import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.media.download.PlaybackQueueStore
import com.raven.app.core.media.playback.PlayerEngineState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.SharingCommand
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn

@OptIn(ExperimentalForInheritanceCoroutinesApi::class)
internal class DerivedStateFlow<T>(
    private val getValue: () -> T,
    private val flow: Flow<T>,
) : StateFlow<T> {
    override val replayCache: List<T> get() = listOf(value)
    override val value: T get() = getValue()
    override suspend fun collect(collector: FlowCollector<T>): Nothing {
        flow.distinctUntilChanged().collect(collector)
        awaitCancellation()
    }
}

private fun mergePlayerUiState(
    structural: PlayerUiState,
    progress: PlayerProgressSnapshot,
    sleepTimer: PlayerSleepTimerState,
): PlayerUiState = structural.copy(
    positionMs = if (structural.isInitialized) progress.positionMs else 0L,
    bufferedPositionMs = if (structural.isInitialized) progress.bufferedPositionMs else 0L,
    sleepTimer = sleepTimer,
)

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

    private val structuralPlaybackState = playback.state
        .map { engine ->
            if (engine.positionMs == 0L && engine.bufferedPositionMs == 0L) {
                engine
            } else {
                engine.copy(positionMs = 0L, bufferedPositionMs = 0L)
            }
        }
        .distinctUntilChanged()

    private val structuralLocalState = session.localState
        .map { local ->
            if (local.sleepTimerRemainingMs == 0L) {
                local
            } else {
                local.copy(sleepTimerRemainingMs = 0L)
            }
        }
        .distinctUntilChanged()

    val structuralUiState: StateFlow<PlayerUiState> = combine(
        session.activeTarget,
        structuralLocalState,
        library.bindings,
        preferences.settings,
        combine(structuralPlaybackState, queueStore.currentSession) { engine, queue -> engine to queue },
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
    }
        .distinctUntilChanged()
        .stateIn(scope, sharing, PlayerUiState())

    private fun progressSnapshot(target: PlayerLaunchArgs?, engine: PlayerEngineState): PlayerProgressSnapshot {
        val matches = engine.isInitialized && target != null &&
            engine.siteId == target.siteId && engine.mediaId == target.mediaId
        return if (matches) {
            PlayerProgressSnapshot(
                positionMs = engine.positionMs,
                bufferedPositionMs = engine.bufferedPositionMs,
                durationMs = engine.durationMs,
            )
        } else {
            PlayerProgressSnapshot()
        }
    }

    private fun sleepTimerSnapshot(local: PlayerLocalState): PlayerSleepTimerState = PlayerSleepTimerState(
        isActive = local.sleepTimerDeadlineElapsedMs != null,
        durationMinutes = local.sleepTimerDurationMinutes ?: 0,
        remainingMs = local.sleepTimerRemainingMs,
    )

    val progressState: StateFlow<PlayerProgressSnapshot> =
        combine(session.activeTarget, playback.state, ::progressSnapshot)
            .distinctUntilChanged()
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000L), PlayerProgressSnapshot())

    val sleepTimerState: StateFlow<PlayerSleepTimerState> = session.localState
        .map(::sleepTimerSnapshot)
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000L), PlayerSleepTimerState())

    val uiState: StateFlow<PlayerUiState> = DerivedStateFlow(
        getValue = {
            mergePlayerUiState(
                structural = structuralUiState.value,
                progress = progressSnapshot(session.activeTarget.value, playback.state.value),
                sleepTimer = sleepTimerSnapshot(session.localState.value),
            )
        },
        flow = combine(
            structuralUiState,
            progressState,
            sleepTimerState,
            ::mergePlayerUiState,
        ),
    )
}
