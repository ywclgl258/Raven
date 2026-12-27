package com.raven.app.core.media.playback

import androidx.media3.common.Player
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoStream

val VideoStream.isLocalAudioFile: Boolean get() = url.startsWith("file:", ignoreCase = true)

/** 一次音声播放请求：作品元信息 + 全部音轨（多文件作品按顺序连播）。 */
data class AudioWorkPlayback(
    val siteId: SiteId,
    val mediaId: String,
    val workUrl: String,
    val title: String,
    val coverUrl: String,
    val streams: List<VideoStream>,
    /** 音轨显示名（与 [streams] 一一对应；空串回退为「音轨 N」）。 */
    val trackLabels: List<String> = emptyList(),
    val startTrackIndex: Int = 0,
    val startPositionMs: Long = 0L,
    val queueToken: String? = null,
)

/** 音声播放循环模式：顺序播放 / 列表循环 / 单轨循环。 */
enum class AudioRepeatMode(val label: String) {
    SEQUENTIAL("顺序播放"),
    REPEAT_ALL("列表循环"),
    REPEAT_ONE("单轨循环");

    fun next(): AudioRepeatMode = when (this) {
        SEQUENTIAL -> REPEAT_ALL
        REPEAT_ALL -> REPEAT_ONE
        REPEAT_ONE -> SEQUENTIAL
    }

    fun toExoRepeatMode(): Int = when (this) {
        SEQUENTIAL -> Player.REPEAT_MODE_OFF
        REPEAT_ALL -> Player.REPEAT_MODE_ALL
        REPEAT_ONE -> Player.REPEAT_MODE_ONE
    }

    companion object {
        fun fromExoRepeatMode(mode: Int): AudioRepeatMode = when (mode) {
            Player.REPEAT_MODE_ONE -> REPEAT_ONE
            Player.REPEAT_MODE_ALL -> REPEAT_ALL
            else -> SEQUENTIAL
        }
    }
}

/** 音声后台睡眠定时状态快照（支持倒计时、末段淡出与“播完本轨暂停”）。 */
data class AudioSleepTimerState(
    val remainingMs: Long = 0L,
    val durationMinutes: Int? = null,
    val stopAfterCurrentTrack: Boolean = false,
    val fadingOut: Boolean = false,
) {
    val isActive: Boolean get() = stopAfterCurrentTrack || remainingMs > 0L

    val formattedRemaining: String
        get() {
            if (stopAfterCurrentTrack) return "本轨后停"
            if (fadingOut) return "淡出中"
            if (remainingMs <= 0L) return ""
            val totalSeconds = ((remainingMs + 999L) / 1_000L).coerceAtLeast(0L)
            val hours = totalSeconds / 3600L
            val minutes = (totalSeconds % 3600L) / 60L
            val seconds = totalSeconds % 60L
            return if (hours > 0L) {
                "%d:%02d:%02d".format(hours, minutes, seconds)
            } else {
                "%02d:%02d".format(minutes, seconds)
            }
        }
}

/** 音声播放状态快照，驱动详情页与底部迷你控制栏。`null` 表示当前没有会话。 */
data class AudioPlaybackState(
    val siteId: SiteId,
    val mediaId: String,
    val workUrl: String,
    val title: String,
    val coverUrl: String,
    val trackLabels: List<String>,
    val currentTrackIndex: Int,
    val isPlaying: Boolean,
    val isBuffering: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val speed: Float,
    val errorMessage: String? = null,
    val repeatMode: AudioRepeatMode = AudioRepeatMode.SEQUENTIAL,
    val isEnded: Boolean = false,
    val queueToken: String? = null,
    /** 与循环模式正交的随机播放开关（保留原始索引，关闭后按原序播放）。 */
    val shuffleMode: Boolean = false,
    val isOffline: Boolean = false,
) {
    val compositeKey: String get() = "${siteId.value}:$mediaId"
    val currentTrackLabel: String
        get() = trackLabels.getOrNull(currentTrackIndex)?.takeIf { it.isNotBlank() }
            ?: if (trackLabels.size > 1) "音轨 ${currentTrackIndex + 1}" else title
}
