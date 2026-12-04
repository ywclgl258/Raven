@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.content.Context
import android.os.SystemClock
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.upstream.BandwidthMeter
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import com.raven.app.core.network.NetworkMonitor
import java.util.Locale
import java.util.WeakHashMap

/**
 * Process-local media link bandwidth estimator (in kbps).
 *
 * Invalidates automatically whenever [NetworkMonitor.routeEpoch] advances or samples exceed [ESTIMATE_TTL_MS].
 * Never persists estimates to disk.
 */
class LinkSpeedEstimator(
    private val context: Context?,
    private val routeEpochProvider: () -> Long,
    private val clockMs: () -> Long = { SystemClock.elapsedRealtime() },
) {
    constructor(context: Context, networkMonitor: NetworkMonitor) : this(
        context = context.applicationContext,
        routeEpochProvider = { networkMonitor.routeEpoch.value },
    )

    private var epoch: Long = routeEpochProvider()
    private var sampledKbps: Int = 0
    private var seededKbps: Int = 0
    private var sampledAtMs: Long = 0L
    private var seededAtMs: Long = 0L

    private class Transfer(
        val routeEpoch: Long,
        var startedAtMs: Long = 0L,
        var bytes: Long = 0L,
    )

    private val transfers = WeakHashMap<DataSource, Transfer>()
    private var playbackMeter: BandwidthMeter? = null

    private inner class PlaybackMeter(
        private val adaptiveMeter: DefaultBandwidthMeter,
    ) : BandwidthMeter by adaptiveMeter, TransferListener {

        override fun getTransferListener(): TransferListener = this

        override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
            synchronized(this@LinkSpeedEstimator) {
                transfers.remove(source)
                val uriText = dataSpec.uri.toString()
                val isPlaylistUri = uriText.substringBefore('?').endsWith(".m3u8", ignoreCase = true)
                if (isNetwork &&
                    !dataSpec.isFlagSet(DataSpec.FLAG_MIGHT_NOT_USE_FULL_NETWORK_SPEED) &&
                    !isPlaylistUri
                ) {
                    transfers[source] = Transfer(syncRouteEpoch())
                }
            }
            adaptiveMeter.onTransferInitializing(source, dataSpec, isNetwork)
        }

        override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
            synchronized(this@LinkSpeedEstimator) {
                transfers[source]?.let { transfer ->
                    val contentType = source.responseHeaders.entries
                        .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
                        ?.value?.firstOrNull()
                    if (isPlaylistContentType(contentType)) {
                        transfers.remove(source)
                    } else {
                        transfer.startedAtMs = clockMs()
                    }
                }
            }
            adaptiveMeter.onTransferStart(source, dataSpec, isNetwork)
        }

        override fun onBytesTransferred(
            source: DataSource,
            dataSpec: DataSpec,
            isNetwork: Boolean,
            bytesTransferred: Int,
        ) {
            synchronized(this@LinkSpeedEstimator) {
                transfers[source]?.let { it.bytes += bytesTransferred }
            }
            adaptiveMeter.onBytesTransferred(source, dataSpec, isNetwork, bytesTransferred)
        }

        override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
            synchronized(this@LinkSpeedEstimator) {
                val transfer = transfers.remove(source)
                if (transfer != null && transfer.startedAtMs > 0L) {
                    val now = clockMs()
                    val elapsedMs = now - transfer.startedAtMs
                    recordSampleLocked(
                        bytes = transfer.bytes,
                        elapsedMs = elapsedMs,
                        measuredOnEpoch = transfer.routeEpoch,
                        nowMs = now,
                    )
                }
            }
            adaptiveMeter.onTransferEnd(source, dataSpec, isNetwork)
        }
    }

    val meter: BandwidthMeter
        @Synchronized get() {
            syncRouteEpoch()
            val appContext = checkNotNull(context) { "Android Context is required to create Media3 BandwidthMeter" }
            return playbackMeter ?: PlaybackMeter(DefaultBandwidthMeter.Builder(appContext).build())
                .also { playbackMeter = it }
        }

    @Synchronized
    fun currentRouteEpoch(): Long = syncRouteEpoch()

    @Synchronized
    fun recordSample(bytes: Long, elapsedMs: Long, measuredOnEpoch: Long = syncRouteEpoch()): Boolean =
        recordSampleLocked(bytes, elapsedMs, measuredOnEpoch, clockMs())

    @Synchronized
    fun seed(kbps: Int, measuredOnEpoch: Long): Boolean {
        if (kbps <= 0 || measuredOnEpoch != syncRouteEpoch()) return false
        seededKbps = kbps
        seededAtMs = clockMs()
        return true
    }

    @Synchronized
    fun estimateKbps(): Int {
        syncRouteEpoch()
        val now = clockMs()
        val sample = sampledKbps.takeIf { it > 0 && isFresh(sampledAtMs, now) } ?: 0
        val probe = seededKbps.takeIf { it > 0 && isFresh(seededAtMs, now) } ?: 0
        return StreamSelector.mergeEstimates(sample, probe)
    }

    fun isKnown(): Boolean = estimateKbps() > 0

    fun describe(): String {
        val value = estimateKbps()
        return if (value <= 0) {
            "尚未测得链路速度"
        } else {
            val mbPerSec = String.format(Locale.US, "%.2f", value / 8.0 / 1024.0)
            "约 $value kbps（$mbPerSec MB/s）"
        }
    }

    private fun recordSampleLocked(
        bytes: Long,
        elapsedMs: Long,
        measuredOnEpoch: Long,
        nowMs: Long,
    ): Boolean {
        if (bytes < MIN_SAMPLE_BYTES || elapsedMs <= 0L || measuredOnEpoch != syncRouteEpoch()) {
            return false
        }
        sampledKbps = ((bytes * 8L) / elapsedMs).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        sampledAtMs = nowMs
        return sampledKbps > 0
    }

    private fun syncRouteEpoch(): Long {
        val current = routeEpochProvider()
        if (current != epoch) {
            epoch = current
            transfers.clear()
            playbackMeter = null
            sampledKbps = 0
            seededKbps = 0
            sampledAtMs = 0L
            seededAtMs = 0L
        }
        return epoch
    }

    private fun isFresh(recordedAtMs: Long, nowMs: Long): Boolean =
        recordedAtMs == 0L || (nowMs - recordedAtMs) in 0L until ESTIMATE_TTL_MS

    companion object {
        const val MIN_SAMPLE_BYTES: Long = 16L * 1024L
        const val ESTIMATE_TTL_MS: Long = 5L * 60_000L

        fun isPlaylistContentType(value: String?): Boolean =
            when (value?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)) {
                "application/vnd.apple.mpegurl",
                "application/x-mpegurl",
                "application/mpegurl",
                "audio/mpegurl",
                "audio/x-mpegurl",
                -> true
                else -> false
            }
    }
}
