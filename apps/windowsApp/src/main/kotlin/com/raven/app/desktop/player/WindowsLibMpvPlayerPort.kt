package com.raven.app.desktop.player

import com.raven.app.shared.bridge.port.VideoAbLoop
import com.raven.app.shared.bridge.port.VideoMediaRequest
import com.raven.app.shared.bridge.port.VideoPlaybackStatus
import com.raven.app.shared.bridge.port.VideoPlayerPort
import com.raven.app.shared.bridge.port.VideoPlayerSnapshot
import com.raven.app.shared.bridge.port.VideoSubtitleStyle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale

/**
 * Windows Desktop [VideoPlayerPort] backed by `libmpv` (`mpv-2.dll`).
 * Enables D3D11VA hardware decoding, ASS/SRT styling & delay offset, volume boost up to 200%,
 * A-B looping, HWND `wid` attachment, and detached always-on-top mini-window state.
 */
class WindowsLibMpvPlayerPort(
    private val backend: MpvBackend = LibMpvLoader.openOrFallback(),
) : VideoPlayerPort {
    private val _snapshot = MutableStateFlow(VideoPlayerSnapshot(hardwareDecoding = true))
    override val snapshot: StateFlow<VideoPlayerSnapshot> = _snapshot.asStateFlow()

    val isNativeMpvLoaded: Boolean get() = backend.nativeLoaded

    init {
        configureBaselineOptions()
    }

    private fun configureBaselineOptions() {
        backend.setOption("vo", "gpu")
        backend.setOption("hwdec", HWDEC_D3D11VA)
        backend.setOption("sub-ass", "yes")
        backend.setOption("sub-auto", "fuzzy")
        backend.setOption("volume-max", "200")
        backend.setOption("keep-open", "yes")
    }

    fun attachWindowHandle(hwnd: Long) {
        if (hwnd != 0L) {
            backend.setProperty("wid", hwnd.toString())
        }
    }

    override suspend fun load(request: VideoMediaRequest) {
        if (request.headers.isNotEmpty()) {
            val headerFields = request.headers.entries.joinToString(",") { (k, v) -> "$k: $v" }
            backend.setProperty("http-header-fields", headerFields)
        }
        if (request.startPositionMs > 0L) {
            backend.setProperty("start", formatSeconds(request.startPositionMs))
        }
        backend.command("loadfile", request.streamUrl, "replace")
        for (track in request.subtitles) {
            val subUrl = track.url
            if (track.external && !subUrl.isNullOrBlank()) {
                backend.command("sub-add", subUrl, "auto", track.label, track.language)
            }
        }
        backend.setProperty("pause", "no")
        _snapshot.update {
            it.copy(
                status = VideoPlaybackStatus.PLAYING,
                positionMs = request.startPositionMs.coerceAtLeast(0L),
                subtitles = request.subtitles,
                activeSubtitleId = null,
                abLoop = null,
                errorMessage = null,
            )
        }
    }

    override fun play() {
        backend.setProperty("pause", "no")
        _snapshot.update { it.copy(status = VideoPlaybackStatus.PLAYING) }
    }

    override fun pause() {
        backend.setProperty("pause", "yes")
        _snapshot.update { it.copy(status = VideoPlaybackStatus.PAUSED) }
    }

    override fun seekTo(positionMs: Long) {
        val safe = positionMs.coerceAtLeast(0L)
        backend.command("seek", formatSeconds(safe), "absolute")
        _snapshot.update { it.copy(positionMs = safe) }
    }

    override fun seekBy(deltaMs: Long) {
        val deltaSec = deltaMs / 1000.0
        backend.command("seek", String.format(Locale.ROOT, "%.3f", deltaSec), "relative")
        _snapshot.update { it.copy(positionMs = (it.positionMs + deltaMs).coerceAtLeast(0L)) }
    }

    override fun setSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.25f, 4.0f)
        backend.setProperty("speed", String.format(Locale.ROOT, "%.2f", clamped))
        _snapshot.update { it.copy(speed = clamped) }
    }

    override fun setVolume(volumePercent: Int, boostPercent: Int) {
        val base = volumePercent.coerceIn(0, 100)
        val boost = boostPercent.coerceIn(100, 200)
        val effective = ((base * boost) / 100).coerceIn(0, 200)
        backend.setProperty("volume", effective.toString())
        _snapshot.update { it.copy(volumePercent = base, volumeBoostPercent = boost) }
    }

    override fun setMuted(muted: Boolean) {
        backend.setProperty("mute", if (muted) "yes" else "no")
        _snapshot.update { it.copy(muted = muted) }
    }

    override fun selectSubtitle(trackId: String?) {
        backend.setProperty("sid", trackId ?: "no")
        _snapshot.update { it.copy(activeSubtitleId = trackId) }
    }

    override fun setSubtitleStyle(style: VideoSubtitleStyle) {
        val delaySec = style.offsetMs / 1000.0
        backend.setProperty("sub-delay", String.format(Locale.ROOT, "%.3f", delaySec))
        backend.setProperty("sub-scale", String.format(Locale.ROOT, "%.2f", style.fontScale))
        backend.setProperty("sub-pos", (100 - style.bottomMarginPercent.coerceIn(0, 40)).toString())
        backend.setProperty("sub-bold", if (style.bold) "yes" else "no")
        _snapshot.update { it.copy(subtitleStyle = style) }
    }

    override fun setAbLoop(loop: VideoAbLoop?) {
        if (loop == null) {
            backend.setProperty("ab-loop-a", "no")
            backend.setProperty("ab-loop-b", "no")
        } else {
            backend.setProperty("ab-loop-a", formatSeconds(loop.startMs))
            backend.setProperty("ab-loop-b", formatSeconds(loop.endMs))
        }
        _snapshot.update { it.copy(abLoop = loop) }
    }

    override fun setHardwareDecoding(enabled: Boolean) {
        backend.setProperty("hwdec", if (enabled) HWDEC_D3D11VA else "no")
        _snapshot.update { it.copy(hardwareDecoding = enabled) }
    }

    override fun setDetachedWindow(detached: Boolean) {
        _snapshot.update { it.copy(detachedWindow = detached) }
    }

    override fun setAlwaysOnTop(alwaysOnTop: Boolean) {
        _snapshot.update { it.copy(alwaysOnTop = alwaysOnTop) }
    }

    override fun stop() {
        backend.command("stop")
        _snapshot.update {
            it.copy(status = VideoPlaybackStatus.IDLE, positionMs = 0L, abLoop = null)
        }
    }

    override fun close() {
        backend.close()
    }

    companion object {
        internal const val HWDEC_D3D11VA: String = "d3d11va-copy"

        private fun formatSeconds(ms: Long): String =
            String.format(Locale.ROOT, "%.3f", ms.coerceAtLeast(0L) / 1000.0)
    }
}
