@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import androidx.media3.common.PlaybackException
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.source.MergingMediaSource
import com.raven.app.core.common.RustParsers
import java.util.Collections
import java.util.IdentityHashMap

internal enum class PlaybackStep { REMOVE_SUBTITLE, LOG, SAME_TIER, PAUSE }

internal enum class PlaybackProblem {
    LOGIN, FORBIDDEN, EXPIRED, RATE_LIMIT, HTTP, NETWORK, BAD_STATUS, FORMAT, DECODER, UNSELECTED, OTHER,
}

internal data class PlaybackFailurePlan(
    val steps: List<PlaybackStep>,
    val problem: PlaybackProblem,
    val status: Int?,
) {
    fun message(error: PlaybackException?): String = when (problem) {
        PlaybackProblem.RATE_LIMIT -> "视频请求触发站点限流 (HTTP 429)，建议切换代理路线/节点或稍后重试"
        PlaybackProblem.LOGIN -> "视频需要登录验证，请登录后重试"
        PlaybackProblem.FORBIDDEN -> "视频访问被拒绝或触发限流风控 (HTTP 403)，建议切换代理路线/节点或刷新后重试"
        PlaybackProblem.EXPIRED -> "视频地址已失效或不存在，请刷新后重试"
        PlaybackProblem.HTTP -> "视频加载失败（HTTP $status），建议切换代理路线/节点或刷新后重试"
        PlaybackProblem.NETWORK -> "网络连接中断，请检查网络后重试"
        PlaybackProblem.BAD_STATUS -> "视频请求异常，可能触发限流或地址失效，建议切换代理路线/节点或刷新后重试"
        PlaybackProblem.FORMAT -> "视频格式不支持，可换一个清晰度"
        PlaybackProblem.DECODER -> "当前设备无法解码该清晰度，试试较低画质"
        PlaybackProblem.UNSELECTED -> "当前设备无法解码该视频画面，请换一个清晰度或使用外部播放器"
        PlaybackProblem.OTHER -> error?.localizedMessage ?: "播放失败（${error?.errorCodeName}）"
    }
}

// A missing exception denotes an unsupported, unselected video track.
internal fun PlayerEngineState.failurePlan(error: PlaybackException?): PlaybackFailurePlan {
    val seen = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
    val causes = generateSequence(error?.cause) { it.cause }.take(64).takeWhile(seen::add).toList()
    val status = causes.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode
    return playbackFailurePlan(
        error?.errorCode,
        status,
        causes.any { it is MergingMediaSource.IllegalMergeException },
        isOffline,
        isLocal,
    )
}

internal fun playbackFailurePlan(
    code: Int?,
    status: Int? = null,
    mergeFailure: Boolean = false,
    offline: Boolean = false,
    local: Boolean = false,
): PlaybackFailurePlan = checkNotNull(RustParsers.request(728, {
    text(if (code == null) "UNSELECTED" else "ERROR")
    flag(offline)
    flag(local)
    if (code != null) {
        int(code)
        flag(status != null)
        if (status != null) int(status)
        flag(mergeFailure)
    }
}) {
    val problem = PlaybackProblem.valueOf(text())
    val steps = List(count(Int.SIZE_BYTES)) { PlaybackStep.valueOf(text()) }
    PlaybackFailurePlan(steps, problem, status)
}) { "Rust op 728 unavailable for playback recovery" }

internal enum class FramePhase { INITIAL, REBOUND, SPENT }
internal enum class FrameAction { WAIT, REBIND, TRY_SAME_THEN_SUGGEST }

internal data class FrameWatchdog(val sinceMs: Long = -1L, val phase: FramePhase = FramePhase.INITIAL) {
    fun tick(nowMs: Long, state: PlayerEngineState): Pair<FrameWatchdog, FrameAction> =
        checkNotNull(RustParsers.request(728, {
            text("NO_FRAME")
            flag(state.isOffline)
            flag(state.isLocal)
            long(nowMs)
            long(sinceMs)
            text(phase.name)
            long(PlayerSessionController.NO_VIDEO_FRAME_WATCHDOG_MS)
        }) {
            FrameWatchdog(long(), FramePhase.valueOf(text())) to FrameAction.valueOf(text())
        }) { "Rust op 728 unavailable for first-frame recovery" }
}
