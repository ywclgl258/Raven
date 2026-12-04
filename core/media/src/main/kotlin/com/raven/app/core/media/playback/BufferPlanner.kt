@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import androidx.media3.exoplayer.DefaultLoadControl
import com.raven.app.core.model.VideoStream

/**
 * Media3 [DefaultLoadControl] buffer durations tailored to stream bitrate and link pressure.
 */
data class BufferPlan(
    val minMs: Int,
    val maxMs: Int,
    val forPlaybackMs: Int,
    val afterRebufferMs: Int,
    val backBufferMs: Int = DEFAULT_BACK_BUFFER_MS,
) {
    /** Stable signature used to decide whether an active ExoPlayer instance needs rebuild. */
    val signature: String
        get() = if (backBufferMs == DEFAULT_BACK_BUFFER_MS) {
            "$minMs/$maxMs/$forPlaybackMs/$afterRebufferMs"
        } else {
            "$minMs/$maxMs/$forPlaybackMs/$afterRebufferMs/$backBufferMs"
        }

    companion object {
        const val DEFAULT_BACK_BUFFER_MS: Int = 25_000
    }
}

/**
 * Dynamic [DefaultLoadControl] planner for high-bitrate, 720p, and strained/low-bitrate streams,
 * including a 25s keyframe back-buffer and memory-class-aware target buffer byte cap inspired by
 * Han1meViewer for smoother back/forward scrubbing.
 */
object BufferPlanner {
    val HIGH_BITRATE_PLAN: BufferPlan = BufferPlan(
        minMs = 8_000,
        maxMs = 40_000,
        forPlaybackMs = 500,
        afterRebufferMs = 800,
    )

    val STANDARD_720P_PLAN: BufferPlan = BufferPlan(
        minMs = 4_000,
        maxMs = 15_000,
        forPlaybackMs = 500,
        afterRebufferMs = 1_000,
    )

    val LOW_NET_PLAN: BufferPlan = BufferPlan(
        minMs = 2_500,
        maxMs = 12_000,
        forPlaybackMs = 500,
        afterRebufferMs = 1_000,
    )

    private const val HIGH_BITRATE_THRESHOLD_KBPS = 4_200
    private const val STANDARD_BITRATE_THRESHOLD_KBPS = 2_000

    fun targetBufferBytesForMemoryClass(memoryClassMb: Int): Int = when {
        memoryClassMb <= 192 -> 32 * 1024 * 1024
        memoryClassMb <= 384 -> 48 * 1024 * 1024
        else -> 64 * 1024 * 1024
    }

    fun plan(streamKbps: Int, linkKbps: Int = 0): BufferPlan {
        val strained = linkKbps > 0 && StreamSelector.bandwidthBudget(linkKbps) < streamKbps
        return when {
            streamKbps >= HIGH_BITRATE_THRESHOLD_KBPS -> HIGH_BITRATE_PLAN
            streamKbps >= STANDARD_BITRATE_THRESHOLD_KBPS -> if (strained) LOW_NET_PLAN else STANDARD_720P_PLAN
            else -> LOW_NET_PLAN
        }
    }

    fun planFor(stream: VideoStream, linkKbps: Int = 0): BufferPlan =
        plan(StreamSelector.requiredKbps(stream), linkKbps)

    /**
     * One buffer envelope that covers 480p through 4K. Switching resolution no longer needs a new
     * ExoPlayer (which detaches the video surface and shows a black frame on Hanime1 2K streams).
     */
    val UNIFIED_PLAN: BufferPlan = BufferPlan(
        minMs = 4_000,
        maxMs = 40_000,
        forPlaybackMs = 500,
        afterRebufferMs = 800,
    )

    fun createLoadControl(
        plan: BufferPlan,
        memoryClassMb: Int = 256,
    ): DefaultLoadControl =
        buildLoadControl(
            minMs = plan.minMs,
            maxMs = plan.maxMs,
            forPlaybackMs = plan.forPlaybackMs,
            afterRebufferMs = plan.afterRebufferMs,
            backBufferMs = plan.backBufferMs,
            memoryClassMb = memoryClassMb,
        )

    /** Load control for the single long-lived player instance. */
    fun createUnifiedLoadControl(memoryClassMb: Int = 256): DefaultLoadControl =
        buildLoadControl(
            minMs = UNIFIED_PLAN.minMs,
            maxMs = UNIFIED_PLAN.maxMs,
            forPlaybackMs = UNIFIED_PLAN.forPlaybackMs,
            afterRebufferMs = UNIFIED_PLAN.afterRebufferMs,
            backBufferMs = UNIFIED_PLAN.backBufferMs,
            memoryClassMb = memoryClassMb,
        )

    private fun buildLoadControl(
        minMs: Int,
        maxMs: Int,
        forPlaybackMs: Int,
        afterRebufferMs: Int,
        backBufferMs: Int,
        memoryClassMb: Int,
    ): DefaultLoadControl =
        DefaultLoadControl.Builder()
            .setBufferDurationsMs(minMs, maxMs, forPlaybackMs, afterRebufferMs)
            .setBackBuffer(backBufferMs, true)
            .setTargetBufferBytes(targetBufferBytesForMemoryClass(memoryClassMb))
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
}
