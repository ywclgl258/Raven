package com.raven.app.feature.player

import com.raven.app.core.media.playback.AudioPlaybackState
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId

/**
 * Shared builders for the audio-work render chain. [AudioWorkUiState] only requires a route, so
 * every other field stays at its production default unless a test overrides it.
 */
internal fun audioWorkRoute(title: String = "测试音声作品"): RavenRoute.AudioWork = RavenRoute.AudioWork(
    siteId = "asmr100",
    mediaId = "RJ000000",
    url = "https://example.invalid/rj",
    title = title,
)

internal fun audioWorkPlayback(title: String = "测试音声作品"): AudioPlaybackState = AudioPlaybackState(
    siteId = SiteId.of("asmr100"),
    mediaId = "RJ000000",
    workUrl = "https://example.invalid/rj",
    title = title,
    coverUrl = "",
    trackLabels = listOf("01 導入", "02 続き"),
    currentTrackIndex = 0,
    isPlaying = true,
    isBuffering = false,
    positionMs = 30_000L,
    durationMs = 120_000L,
    speed = 1.25f,
)

internal fun audioWorkTracks(): List<AudioTrackEntry> = listOf(
    AudioTrackEntry(index = 0, title = "01 導入", folder = "本編", quality = ""),
    AudioTrackEntry(index = 1, title = "02 続き", folder = "本編", quality = ""),
)

internal fun audioWorkState(
    route: RavenRoute.AudioWork = audioWorkRoute(),
    isLoading: Boolean = false,
    loadError: String? = null,
    playback: AudioPlaybackState? = null,
    tracks: List<AudioTrackEntry> = audioWorkTracks(),
): AudioWorkUiState = AudioWorkUiState(
    route = route,
    isLoading = isLoading,
    loadError = loadError,
    playback = playback,
    preferredSpeed = 1.25f,
    tracks = tracks,
    trackFolders = listOf("本編"),
)

/** Action bundle whose callbacks are all no-ops unless a test records them. */
internal fun noopAudioWorkActions(onReload: () -> Unit = {}): AudioWorkActions = AudioWorkActions(
    transport = AudioWorkTransportActions(
        advanceQueue = {},
        playPrimaryAction = {},
        restartFromBeginning = {},
        selectTrack = {},
        reload = onReload,
        seekTo = {},
        seekBy = {},
        skipToPreviousTrack = {},
        skipToNextTrack = {},
        cycleRepeatMode = {},
        toggleShuffle = {},
        openLyrics = {},
    ),
    playback = AudioWorkPlaybackActions(
        retryPlayback = {},
        stopPlayback = {},
        setSleepTimerMinutes = {},
        setSleepAfterCurrentTrack = {},
        cancelSleepTimer = {},
        setSpeed = {},
        setSeekStepSeconds = {},
    ),
    queue = AudioWorkQueueActions(
        movePlaybackTrack = { _, _ -> },
        removePlaybackTrack = {},
        moveQueueItem = { _, _ -> },
        removeQueueItem = {},
    ),
    library = AudioWorkLibraryActions(
        setShelfMembership = { _, _ -> },
        createShelfAndAdd = {},
        toggleFavorite = {},
        downloadToLibrary = {},
        deleteDownload = {},
    ),
    equalizer = AudioWorkEqualizerActions(
        setEqualizerEnabled = {},
        setEqualizerBand = { _, _ -> },
        applyEqualizerPreset = {},
    ),
)
