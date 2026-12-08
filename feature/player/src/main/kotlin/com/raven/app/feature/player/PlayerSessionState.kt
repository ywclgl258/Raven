package com.raven.app.feature.player

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.media.cast.LanCastDevice
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.PlaybackPreferences
import com.raven.app.core.model.SeriesSkipRule
import com.raven.app.core.model.VideoDetail
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * Per-video transient state owned by a single [PlayerViewModel] session.
 *
 * Shared by the extracted collaborators ([PlayerMediaLoader], [PlayerLibraryCoordinator],
 * [PlayerProgressPolicy]) so they can read/update the same player snapshot without the
 * ViewModel having to forward each field.
 */
internal data class PlayerLocalState(
    val isLoadingDetail: Boolean = false,
    val detail: VideoDetail? = null,
    val loadError: String? = null,
    val isLocalVideoMissing: Boolean = false,
    val requiresAuth: Boolean = false,
    val challengeRequired: Boolean = false,
    val supportsChallengeVerification: Boolean = false,
    val siteDisplayName: String = "",
    val sessionUserSpeed: Float? = null,
    val isTemporarySpeedActive: Boolean = false,
    val isTemporarySpeedLocked: Boolean = false,
    val temporarySpeedValue: Float = 2.0f,
    val isLocked: Boolean = false,
    val isFullscreen: Boolean = false,
    val orientationLock: PlayerOrientationLock = PlayerOrientationLock.AUTO,
    val queueRepeatMode: QueueRepeatMode = QueueRepeatMode.OFF,
    val queueShuffle: Boolean = false,
    val showDiagnosticsHud: Boolean = false,
    val sleepTimerDeadlineElapsedMs: Long? = null,
    val sleepTimerDurationMinutes: Int? = null,
    val sleepTimerRemainingMs: Long = 0L,
    val resumedFromMs: Long? = null,
    val hasSeekPreview: Boolean = false,
    val localNotice: String? = null,
    val isRefreshingExpiredStream: Boolean = false,
    val autoFullscreenTriggeredForKey: String? = null,
    val autoContinueDeadlineElapsedMs: Long? = null,
    val autoContinueRemainingMs: Long = 0L,
    val castDevices: List<LanCastDevice> = emptyList(),
    val isScanningCast: Boolean = false,
    val activeCastDevice: LanCastDevice? = null,
    val castIsPlaying: Boolean = false,
    val castVolumePercent: Int = 100,
    val activeSkipRule: SeriesSkipRule? = null,
    val activeSkipSeriesKey: String = "",
    val activeSkipPrompt: ActiveSkipPrompt? = null,
    val dismissedIntroForKey: String? = null,
    val dismissedOutroForKey: String? = null,
    val autoSkippedIntroForKey: String? = null,
) {
    val hasLoadFailure: Boolean get() = loadError != null || isLocalVideoMissing
}

/**
 * Session-wide state and scheduling primitives shared by the ViewModel and its collaborators.
 *
 * The owner binds [scope] (the ViewModel scope) right after construction; collaborators launch
 * asynchronous work lazily through it so DI can build them before the ViewModel exists.
 */
internal class PlayerSessionState(
    val dispatchers: AppDispatchers = DefaultAppDispatchers(),
    val applicationScope: CoroutineScope? = null,
    val clockMs: () -> Long = System::currentTimeMillis,
    val elapsedRealtimeMs: () -> Long = { android.os.SystemClock.elapsedRealtime() },
) {
    val activeTarget = MutableStateFlow<PlayerLaunchArgs?>(null)
    val localState = MutableStateFlow(PlayerLocalState())
    val effectivePlaybackPrefs = MutableStateFlow(PlaybackPreferences())
    val latestAppSettings = MutableStateFlow(AppSettings())
    /** True while a modal sheet (settings/speed/tracks/etc.) is open; prevents surprise auto-fullscreen. */
    val activeSheetOpen = MutableStateFlow(false)

    val sideEffects = MutableSharedFlow<PlayerSideEffect>(extraBufferCapacity = 16)

    /** Lifecycle scope, bound by [PlayerViewModel] before any collaborator work starts. */
    lateinit var scope: CoroutineScope
        private set

    /**
     * Long-lived scope for fire-and-forget persistence: the process-wide application scope when
     * available, otherwise a private IO-backed supervisor created on first use.
     */
    val backgroundScope: CoroutineScope by lazy {
        applicationScope ?: CoroutineScope(SupervisorJob() + dispatchers.io)
    }

    fun bindScope(scope: CoroutineScope) {
        this.scope = scope
    }

    fun postNotice(message: String) {
        localState.update { it.copy(localNotice = message) }
    }

    fun currentMediaItem(): MediaItem? {
        val target = activeTarget.value ?: return null
        val detailItem = localState.value.detail?.item
        return detailItem ?: MediaItem(
            siteId = target.siteId,
            id = target.mediaId,
            url = target.url,
            kind = MediaKind.VIDEO,
            title = target.title.ifBlank { target.mediaId },
            coverUrl = target.coverUrl,
        )
    }

}
