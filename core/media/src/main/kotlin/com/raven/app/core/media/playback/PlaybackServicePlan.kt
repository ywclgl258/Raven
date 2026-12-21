package com.raven.app.core.media.playback

import androidx.media3.common.Player
import com.raven.app.core.common.RustParsers

internal enum class ServiceAction {
    IGNORE, REJECT, RETAIN, START_LOCAL, START_NETWORK, STOP, ATTACH, PRESENT, POLL, CHECKPOINT,
}

internal data class ServicePlan(val action: ServiceAction, val intervalMs: Long = 0L)

/** Local identity checks keep players, pending intents and media metadata outside the native frame. */
internal sealed interface PlaybackSignal {
    data class Handoff(
        val state: Int, val ready: Boolean, val hasMedia: Boolean, val active: Boolean, val offline: Boolean,
    ) : PlaybackSignal
    data class VideoStart(val pending: Boolean, val same: Boolean, val state: Int) : PlaybackSignal
    data class PlayerState(val state: Int) : PlaybackSignal
    data class Settings(val current: Boolean, val enabled: Boolean) : PlaybackSignal
    data class Progress(val current: Boolean, val playing: Boolean) : PlaybackSignal
    data class Pause(val current: Boolean, val ready: Boolean) : PlaybackSignal
    data class AudioRemoved(val playing: Boolean) : PlaybackSignal
    data class AudioAttach(val present: Boolean, val same: Boolean) : PlaybackSignal

    fun resolve(): ServicePlan = native() ?: local()

    fun native(): ServicePlan? = RustParsers.request(719, {
        when (val input = this@PlaybackSignal) {
            is Handoff -> {
                int(0)
                int(input.state)
                flag(input.ready)
                flag(input.hasMedia)
                flag(input.active)
                flag(input.offline)
            }
            is VideoStart -> {
                int(1)
                flag(input.pending)
                flag(input.same)
                int(input.state)
            }
            is PlayerState -> {
                int(2)
                int(input.state)
            }
            is Settings -> {
                int(3)
                flag(input.current)
                flag(input.enabled)
            }
            is Progress -> {
                int(4)
                flag(input.current)
                flag(input.playing)
            }
            is Pause -> {
                int(5)
                flag(input.current)
                flag(input.ready)
            }
            is AudioRemoved -> {
                int(6)
                flag(input.playing)
            }
            is AudioAttach -> {
                int(7)
                flag(input.present)
                flag(input.same)
            }
        }
    }) {
        val action = ServiceAction.valueOf(text())
        val interval = if (action == ServiceAction.POLL) long().also { require(it > 0) } else 0L
        ServicePlan(action, interval)
    }

    fun local(): ServicePlan {
        val action = when (this) {
            is Handoff -> when {
                !ready || !hasMedia || state !in Player.STATE_BUFFERING..Player.STATE_READY -> ServiceAction.REJECT
                active -> ServiceAction.RETAIN
                offline -> ServiceAction.START_LOCAL
                else -> ServiceAction.START_NETWORK
            }
            is VideoStart -> when {
                !pending || state == Player.STATE_IDLE || state == Player.STATE_ENDED -> ServiceAction.STOP
                same -> ServiceAction.IGNORE
                else -> ServiceAction.ATTACH
            }
            is PlayerState -> if (state == Player.STATE_IDLE || state == Player.STATE_ENDED) ServiceAction.STOP else ServiceAction.IGNORE
            is Settings -> when {
                !current -> ServiceAction.IGNORE
                enabled -> ServiceAction.PRESENT
                else -> ServiceAction.STOP
            }
            is Progress -> if (current && playing) ServiceAction.POLL else ServiceAction.IGNORE
            is Pause -> if (current && !ready) ServiceAction.CHECKPOINT else ServiceAction.IGNORE
            is AudioRemoved -> if (playing) ServiceAction.IGNORE else ServiceAction.STOP
            is AudioAttach -> when {
                !present -> ServiceAction.REJECT
                same -> ServiceAction.RETAIN
                else -> ServiceAction.ATTACH
            }
        }
        return ServicePlan(action, if (action == ServiceAction.POLL) 5_000L else 0L)
    }
}
