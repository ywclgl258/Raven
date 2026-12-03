@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app

import android.os.SystemClock
import android.util.Log
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener

internal class LockedPlaybackTrace(
    private val player: ExoPlayer,
    private val fixtureRate: Int,
    private val nativeRate: Int?,
) : AutoCloseable {
    private var underruns = 0
    private var longestFeedGapMs = 0L
    private val listener = object : AnalyticsListener {
        override fun onAudioUnderrun(
            eventTime: AnalyticsListener.EventTime,
            bufferSize: Int,
            bufferSizeMs: Long,
            elapsedSinceLastFeedMs: Long,
        ) {
            underruns++
            longestFeedGapMs = maxOf(longestFeedGapMs, elapsedSinceLastFeedMs)
        }
    }

    init {
        onMain { player.addAnalyticsListener(listener) }
    }

    fun sample(): Sample = onMain {
        Sample(
            elapsedMs = SystemClock.elapsedRealtime(),
            uptimeMs = SystemClock.uptimeMillis(),
            positionMs = player.currentPosition,
            bufferedMs = player.bufferedPosition,
            isPlaying = player.isPlaying,
            speed = player.playbackParameters.speed,
            underruns = underruns,
            longestFeedGapMs = longestFeedGapMs,
        )
    }

    fun describe(start: Sample, sample: Sample): String {
        val elapsed = sample.elapsedMs - start.elapsedMs
        val uptime = sample.uptimeMs - start.uptimeMs
        val advanced = sample.positionMs - start.positionMs
        val details = "elapsedMs=$elapsed uptimeMs=$uptime advancedMs=$advanced lagMs=${elapsed - advanced} " +
            "bufferAheadMs=${sample.bufferedMs - sample.positionMs} playing=${sample.isPlaying} speed=${sample.speed} " +
            "underruns=${sample.underruns - start.underruns} maxFeedGapMs=${sample.longestFeedGapMs} " +
            "fixtureRate=$fixtureRate nativeRate=$nativeRate"
        Log.i("RavenPlaybackSoak", details)
        return details
    }

    override fun close() = onMain { player.removeAnalyticsListener(listener) }

    data class Sample(
        val elapsedMs: Long,
        val uptimeMs: Long,
        val positionMs: Long,
        val bufferedMs: Long,
        val isPlaying: Boolean,
        val speed: Float,
        val underruns: Int,
        val longestFeedGapMs: Long,
    )
}
