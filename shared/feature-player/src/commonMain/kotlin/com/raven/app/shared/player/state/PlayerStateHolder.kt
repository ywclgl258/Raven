package com.raven.app.shared.player.state

import com.raven.app.shared.bridge.ProxyStreamRequest
import com.raven.app.shared.bridge.port.VideoAbLoop
import com.raven.app.shared.bridge.port.VideoMediaRequest
import com.raven.app.shared.bridge.port.VideoPlaybackStatus
import com.raven.app.shared.bridge.port.VideoPlayerPort
import com.raven.app.shared.bridge.port.VideoSubtitleStyle
import com.raven.app.shared.player.model.IntroOutroSkipRule
import com.raven.app.shared.player.model.PLAYER_DEFAULT_SEEK_STEP_MS
import com.raven.app.shared.player.model.PLAYER_MAX_SPEED
import com.raven.app.shared.player.model.PLAYER_MAX_SUB_OFFSET_MS
import com.raven.app.shared.player.model.PLAYER_MAX_VOLUME_BOOST
import com.raven.app.shared.player.model.PLAYER_MIN_SPEED
import com.raven.app.shared.player.model.PLAYER_MIN_SUB_OFFSET_MS
import com.raven.app.shared.player.model.PLAYER_MIN_VOLUME_BOOST
import com.raven.app.shared.player.model.PlayerKeyAction
import com.raven.app.shared.player.model.SkipSegmentKind
import com.raven.app.shared.player.model.evaluateAbLoopJump
import com.raven.app.shared.player.model.evaluateSkipSegment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Hook allowing [PlayerStateHolder] to register upstream streams with `raven-media-proxy`. */
interface ProxyStreamRegistrar {
    suspend fun register(request: ProxyStreamRequest): String
    suspend fun unregister(streamId: String)
}

/**
 * Unidirectional state holder for `:shared:feature-player`.
 * Enforces the hard invariant that video auto-play NEVER enters fullscreen automatically.
 */
class PlayerStateHolder(
    private val port: VideoPlayerPort,
    private val scope: CoroutineScope,
    private val proxyRegistrar: ProxyStreamRegistrar? = null,
) {
    private val _state = MutableStateFlow(PlayerUiState(playback = port.snapshot.value))
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    init {
        observePortSnapshot()
    }

    private fun observePortSnapshot() {
        scope.launch {
            port.snapshot.collect { snap ->
                val rule = _state.value.skipRule
                val skipSegment = evaluateSkipSegment(snap.positionMs, snap.durationMs, rule)
                _state.update {
                    it.copy(
                        playback = snap,
                        activeSkipSegment = skipSegment,
                        errorMessage = snap.errorMessage ?: it.errorMessage,
                    )
                }
                evaluateAbLoopJump(snap.positionMs, snap.abLoop)?.let { jumpTo ->
                    port.seekTo(jumpTo)
                }
                if (skipSegment == SkipSegmentKind.INTRO && rule.autoSkipIntro) {
                    rule.introEndMs?.let(port::seekTo)
                } else if (skipSegment == SkipSegmentKind.OUTRO && rule.autoSkipOutro) {
                    if (snap.durationMs > 0L) port.seekTo(snap.durationMs)
                }
            }
        }
    }

    fun openMedia(request: VideoMediaRequest) {
        scope.launch {
            try {
                releaseActiveStream()
                val streamId = request.streamId.ifBlank { "vid-${request.title.hashCode().toUInt()}" }
                val resolvedUrl = if (proxyRegistrar != null && request.streamUrl.startsWith("http")) {
                    proxyRegistrar.register(
                        ProxyStreamRequest(
                            streamId = streamId,
                            targetUrl = request.streamUrl,
                            headersJson = encodeHeadersJson(request.headers),
                        ),
                    )
                } else {
                    request.streamUrl
                }
                val rule = IntroOutroSkipRule(
                    introEndMs = request.introEndMs,
                    outroStartMs = request.outroStartMs,
                )
                _state.update {
                    it.copy(
                        title = request.title,
                        proxyStreamUrl = resolvedUrl,
                        activeStreamId = streamId.takeIf { proxyRegistrar != null },
                        skipRule = rule,
                        pendingAbStartMs = null,
                        errorMessage = null,
                    )
                }
                port.load(request.copy(streamUrl = resolvedUrl, streamId = streamId))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(errorMessage = e.message ?: "视频加载失败") }
            }
        }
    }

    fun togglePlayPause() {
        if (port.snapshot.value.status == VideoPlaybackStatus.PLAYING) port.pause() else port.play()
    }

    fun seekTo(positionMs: Long) = port.seekTo(positionMs.coerceAtLeast(0L))

    fun seekBy(deltaMs: Long) = port.seekBy(deltaMs)

    fun setSpeed(speed: Float) = port.setSpeed(speed.coerceIn(PLAYER_MIN_SPEED, PLAYER_MAX_SPEED))

    fun setVolume(volumePercent: Int, boostPercent: Int = port.snapshot.value.volumeBoostPercent) {
        port.setVolume(
            volumePercent = volumePercent.coerceIn(0, 100),
            boostPercent = boostPercent.coerceIn(PLAYER_MIN_VOLUME_BOOST, PLAYER_MAX_VOLUME_BOOST),
        )
    }

    fun toggleMute() = port.setMuted(!port.snapshot.value.muted)

    fun selectSubtitle(trackId: String?) = port.selectSubtitle(trackId)

    fun updateSubtitleStyle(transform: (VideoSubtitleStyle) -> VideoSubtitleStyle) {
        val next = transform(port.snapshot.value.subtitleStyle)
        port.setSubtitleStyle(
            next.copy(
                fontScale = next.fontScale.coerceIn(0.6f, 2.0f),
                offsetMs = next.offsetMs.coerceIn(PLAYER_MIN_SUB_OFFSET_MS, PLAYER_MAX_SUB_OFFSET_MS),
                bottomMarginPercent = next.bottomMarginPercent.coerceIn(0, 25),
            ),
        )
    }

    fun setHardwareDecoding(enabled: Boolean) = port.setHardwareDecoding(enabled)

    fun setDetachedWindow(detached: Boolean) = port.setDetachedWindow(detached)

    fun setAlwaysOnTop(alwaysOnTop: Boolean) = port.setAlwaysOnTop(alwaysOnTop)

    fun updateSkipRule(transform: (IntroOutroSkipRule) -> IntroOutroSkipRule) {
        _state.update { it.copy(skipRule = transform(it.skipRule)) }
    }

    /** 3-step A-B loop cycle: mark A -> mark B and activate -> clear loop. */
    fun markAbPoint() {
        val current = _state.value
        val pos = current.playback.positionMs
        when {
            current.playback.abLoop != null -> clearAbLoop()
            current.pendingAbStartMs == null -> _state.update { it.copy(pendingAbStartMs = pos) }
            pos > current.pendingAbStartMs -> {
                port.setAbLoop(VideoAbLoop(current.pendingAbStartMs, pos))
                _state.update { it.copy(pendingAbStartMs = null) }
            }
            else -> _state.update { it.copy(pendingAbStartMs = pos) }
        }
    }

    fun clearAbLoop() {
        port.setAbLoop(null)
        _state.update { it.copy(pendingAbStartMs = null) }
    }

    fun skipActiveSegment() {
        val current = _state.value
        when (current.activeSkipSegment) {
            SkipSegmentKind.INTRO -> current.skipRule.introEndMs?.let(port::seekTo)
            SkipSegmentKind.OUTRO -> if (current.playback.durationMs > 0L) port.seekTo(current.playback.durationMs)
            null -> Unit
        }
    }

    fun toggleHud() = _state.update { it.copy(hudVisible = !it.hudVisible) }

    fun setOptionsSheetOpen(open: Boolean) {
        _state.update { it.copy(optionsSheetOpen = open, subtitleSheetOpen = if (open) false else it.subtitleSheetOpen) }
    }

    fun setSubtitleSheetOpen(open: Boolean) {
        _state.update { it.copy(subtitleSheetOpen = open, optionsSheetOpen = if (open) false else it.optionsSheetOpen) }
    }

    fun handleKey(action: PlayerKeyAction): Boolean {
        val snap = port.snapshot.value
        when (action) {
            PlayerKeyAction.TOGGLE_PLAY_PAUSE -> togglePlayPause()
            PlayerKeyAction.SEEK_BACK -> seekBy(-PLAYER_DEFAULT_SEEK_STEP_MS)
            PlayerKeyAction.SEEK_FORWARD -> seekBy(PLAYER_DEFAULT_SEEK_STEP_MS)
            PlayerKeyAction.SPEED_UP -> setSpeed(snap.speed + 0.25f)
            PlayerKeyAction.SPEED_DOWN -> setSpeed(snap.speed - 0.25f)
            PlayerKeyAction.VOLUME_UP -> setVolume(snap.volumePercent + 5)
            PlayerKeyAction.VOLUME_DOWN -> setVolume(snap.volumePercent - 5)
            PlayerKeyAction.TOGGLE_MUTE -> toggleMute()
            PlayerKeyAction.MARK_AB_POINT -> markAbPoint()
            PlayerKeyAction.CLEAR_AB_LOOP -> clearAbLoop()
            PlayerKeyAction.TOGGLE_HUD -> toggleHud()
            PlayerKeyAction.SKIP_ACTIVE_SEGMENT -> skipActiveSegment()
        }
        return true
    }

    fun stop() {
        port.stop()
        scope.launch { releaseActiveStream() }
    }

    private suspend fun releaseActiveStream() {
        val oldId = _state.value.activeStreamId ?: return
        _state.update { it.copy(activeStreamId = null, proxyStreamUrl = null) }
        proxyRegistrar?.unregister(oldId)
    }

    private fun encodeHeadersJson(headers: Map<String, String>): String {
        if (headers.isEmpty()) return "{}"
        return headers.entries.joinToString(prefix = "{", postfix = "}") { (k, v) ->
            val ek = k.replace("\\", "\\\\").replace("\"", "\\\"")
            val ev = v.replace("\\", "\\\\").replace("\"", "\\\"")
            "\"$ek\":\"$ev\""
        }
    }
}
