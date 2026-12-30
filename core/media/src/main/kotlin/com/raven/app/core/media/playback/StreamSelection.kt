package com.raven.app.core.media.playback

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.VideoStream
import com.raven.app.core.model.qualityCaption
import com.raven.app.core.model.sourceId

private fun RustParsers.Packet.stream(stream: VideoStream?, same: Boolean, tried: Boolean) {
    text(stream?.quality.orEmpty())
    text(stream?.label.orEmpty())
    text(stream?.qualityCaption.orEmpty())
    text(stream?.sourceId.orEmpty())
    flag(same)
    flag(tried)
}

private fun requestMetric(action: String, write: RustParsers.Packet.() -> Unit) =
    RustParsers.request(705, {
        text(action)
        write()
    }) { int() }

internal fun streamMetric(action: String, write: RustParsers.Packet.() -> Unit): Int =
    checkNotNull(requestMetric(action, write)) { "Rust stream metric unavailable for $action" }

// Measurement can proceed without display labels. Never retry selection with a different candidate set.
private fun labelMetric(
    action: String,
    quality: String,
    caption: String,
    write: RustParsers.Packet.(String, String) -> Unit,
): Int {
    val metric = requestMetric(action) { write(quality, caption) }
    if (metric != null) return metric
    RavenLog.w("Player", "Ignoring unreadable stream labels for $action")
    return streamMetric(action) { write("", "") }
}

internal fun bitrateMetric(stream: VideoStream, linkKbps: Int? = null): Int =
    labelMetric(if (linkKbps == null) "required" else "streamProfile", stream.quality, stream.qualityCaption) { quality, caption ->
        long(stream.bandwidthBps ?: 0L)
        text(quality)
        text(caption)
        linkKbps?.let(::int)
    }

/** Only the index crosses back. Keep signed URLs, subtitles and request headers on the host. */
private fun selectStream(
    action: String,
    streams: List<VideoStream>,
    current: VideoStream? = null,
    tried: Set<String> = emptySet(),
    preference: String = "",
): VideoStream? {
    val index = RustParsers.request(705, {
        text(action)
        text(preference)
        stream(current, same = false, tried = false)
        int(streams.size)
        streams.forEach { stream(it, it.url == current?.url, it.url in tried) }
    }) {
        int().also { require(it == -1 || it in streams.indices) }
    }
    if (index == null) {
        RavenLog.w("Player", "Stream selection unavailable for $action")
        return null
    }
    return streams.getOrNull(index)
}

/** Bandwidth affects buffering. It never reduces the user's requested quality. */
object StreamSelector {
    const val HEADROOM: Double = 0.7
    const val UNKNOWN_KBPS: Int = 2_500
    const val DEFAULT_CEILING_HEIGHT: Int = 720

    fun bandwidthBudget(kbps: Int): Int = streamMetric("budget") { int(kbps) }

    fun mergeEstimates(sampledKbps: Int, seededKbps: Int): Int = streamMetric("estimate") {
        int(sampledKbps)
        int(seededKbps)
    }

    fun parseHeight(raw: String): Int = labelMetric("height", raw, "") { label, _ -> text(label) }

    fun extractHeight(stream: VideoStream): Int =
        labelMetric("resolution", stream.quality, stream.qualityCaption) { quality, caption ->
            text(quality)
            text(caption)
        }

    fun requiredKbps(stream: VideoStream): Int = bitrateMetric(stream)

    fun preferred(streams: List<VideoStream>, preferredQuality: String): VideoStream? =
        selectStream("preferred", streams, preference = preferredQuality)

    fun pick(streams: List<VideoStream>, preferredQuality: String, bandwidthKbps: Int): VideoStream =
        requireNotNull(preferred(streams, preferredQuality)) { "没有可用的清晰度" }

    fun afterRefresh(streams: List<VideoStream>, previous: VideoStream, bandwidthKbps: Int): VideoStream =
        requireNotNull(refreshedOrNull(streams, previous)) { "刷新后没有可用的清晰度" }

    internal fun refreshedOrNull(streams: List<VideoStream>, previous: VideoStream): VideoStream? =
        selectStream("refresh", streams, previous)

    fun lower(streams: List<VideoStream>, current: VideoStream): VideoStream? =
        selectStream("lower", streams, current)

    fun recommendedLabel(bandwidthKbps: Int): String {
        val height = streamMetric("recommend") { int(bandwidthKbps) }
        return if (height > 0) "${height}p" else "低于 144p"
    }
}

/** Prefers an untried same-tier stream, then a lower tier, then any remaining candidate. */
internal fun chooseCompatibleFallbackStream(
    available: List<VideoStream>,
    current: VideoStream,
    attemptedUrls: Set<String>,
): VideoStream? = selectStream("compatible", available, current, attemptedUrls)

/** Automatic retry may only switch to an untried source at the same resolution. */
internal fun chooseSameTierFallbackStream(
    available: List<VideoStream>,
    current: VideoStream,
    attemptedUrls: Set<String>,
): VideoStream? = selectStream("same", available, current, attemptedUrls)

/** A lower resolution requires user confirmation. */
internal fun chooseLowerFallbackStream(
    available: List<VideoStream>,
    current: VideoStream,
    attemptedUrls: Set<String>,
): VideoStream? = selectStream("lowerFallback", available, current, attemptedUrls)
