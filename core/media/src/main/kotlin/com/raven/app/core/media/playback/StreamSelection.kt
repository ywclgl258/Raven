package com.raven.app.core.media.playback

import com.raven.app.core.common.RustParsers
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

/** A missing index (-1) is a completed choice. Only a missing native result needs compatibility logic. */
internal fun nativeStreamIndex(
    action: String,
    streams: List<VideoStream>,
    current: VideoStream? = null,
    tried: Set<String> = emptySet(),
    preference: String = "",
): Int? = RustParsers.request(705, {
    text(action)
    text(preference)
    stream(current, same = false, tried = false)
    int(streams.size)
    streams.forEach { stream(it, it.url == current?.url, it.url in tried) }
}) {
    int().also { require(it == -1 || it in streams.indices) }
}

/**
 * Pure quality selection and bitrate estimation strategy.
 *
 * A [HEADROOM] factor (`0.7`) remains available for throughput estimates and buffer planning;
 * stream selection itself is stable and never silently lowers the preferred quality.
 */
object StreamSelector {
    const val HEADROOM: Double = 0.7
    const val UNKNOWN_KBPS: Int = 2_500
    const val DEFAULT_CEILING_HEIGHT: Int = 720

    private val resolutionWithPRegex = Regex("(?<!\\d)(\\d{3,4})\\s*p\\b", RegexOption.IGNORE_CASE)
    private val plainDigitsRegex = Regex("(?<!\\d)(\\d{3,4})(?!\\d)")
    private val fourKRegex = Regex("\\b(4k|uhd)\\b", RegexOption.IGNORE_CASE)
    private val twoKRegex = Regex("\\b(2k|qhd)\\b", RegexOption.IGNORE_CASE)

    /** Typical delivered video bitrates (kbps) sorted ascending by vertical height. */
    private val referenceKbps: List<Pair<Int, Int>> = listOf(
        144 to 200,
        240 to 450,
        360 to 800,
        480 to 1_200,
        720 to 2_500,
        1080 to 4_500,
        1440 to 9_000,
        2160 to 18_000,
    )

    fun bandwidthBudget(kbps: Int): Int =
        if (kbps <= 0) 0 else (kbps * HEADROOM).toInt()

    /**
     * Playback-observed throughput supersedes one-shot startup probing; `0` means unknown.
     */
    fun mergeEstimates(sampledKbps: Int, seededKbps: Int): Int = when {
        sampledKbps > 0 -> sampledKbps
        seededKbps > 0 -> seededKbps
        else -> 0
    }

    fun parseHeight(raw: String): Int {
        val text = raw.trim()
        if (text.isEmpty()) return 0
        if (fourKRegex.containsMatchIn(text)) return 2160
        if (twoKRegex.containsMatchIn(text)) return 1440
        resolutionWithPRegex.find(text)?.groupValues?.get(1)?.toIntOrNull()
            ?.takeIf { it in 144..4320 }?.let { return it }
        plainDigitsRegex.find(text)?.groupValues?.get(1)?.toIntOrNull()
            ?.takeIf { it in 144..4320 }?.let { return it }
        return 0
    }

    fun extractHeight(stream: VideoStream): Int {
        val fromQuality = parseHeight(stream.quality)
        if (fromQuality > 0) return fromQuality
        return parseHeight(stream.qualityCaption)
    }

    fun requiredKbps(stream: VideoStream): Int {
        val explicitBps = stream.bandwidthBps
        if (explicitBps != null && explicitBps > 0L) {
            return (explicitBps / 1_000L).coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
        }
        val height = extractHeight(stream)
        if (height <= 0) return UNKNOWN_KBPS
        return referenceKbps.lastOrNull { it.first <= height }?.second ?: referenceKbps.first().second
    }

    /**
     * Resolves the user's preferred stream from [streams] without altering stored preferences.
     */
    fun preferred(streams: List<VideoStream>, preferredQuality: String): VideoStream? {
        if (streams.isEmpty()) return null
        nativeStreamIndex("preferred", streams, preference = preferredQuality)?.let { return streams.getOrNull(it) }
        val normalized = preferredQuality.trim()
        if (normalized.isNotEmpty()) {
            streams.firstOrNull {
                it.quality.equals(normalized, ignoreCase = true) ||
                    it.label.equals(normalized, ignoreCase = true)
            }?.let { return it }
        }
        val ceiling = parseHeight(normalized).takeIf { it > 0 } ?: DEFAULT_CEILING_HEIGHT
        val ranked = streams.map { it to extractHeight(it) }.filter { it.second > 0 }
        return ranked.filter { it.second <= ceiling }.maxByOrNull { it.second }?.first
            ?: ranked.minByOrNull { it.second }?.first
            ?: streams.first()
    }

    /**
     * Resolves the preferred quality without silently lowering it to match a transient speed sample.
     * Buffering may pause playback, but the selected stream stays stable until the user changes it.
     */
    fun pick(streams: List<VideoStream>, preferredQuality: String, bandwidthKbps: Int): VideoStream =
        requireNotNull(preferred(streams, preferredQuality)) { "没有可用的清晰度" }

    /**
     * Preserves the active stream across expired-URL refreshes whenever possible. If it disappeared,
     * retain its quality tier rather than introducing a bandwidth-driven downgrade.
     */
    fun afterRefresh(streams: List<VideoStream>, previous: VideoStream, bandwidthKbps: Int): VideoStream {
        nativeStreamIndex("refresh", streams, previous)?.let {
            return requireNotNull(streams.getOrNull(it)) { "刷新后没有可用的清晰度" }
        }
        val candidates = previous.sourceId?.let { id ->
            streams.filter { it.sourceId == id }.ifEmpty { streams }
        } ?: streams
        candidates.firstOrNull {
            (it.quality.equals(previous.quality, ignoreCase = true) ||
                it.label.equals(previous.label, ignoreCase = true)) &&
                it.url == previous.url
        }?.let { return it }
        val key = previous.quality.ifBlank { previous.label }
        return requireNotNull(preferred(candidates, key)) { "刷新后没有可用的清晰度" }
    }

    /**
     * Returns the next lower resolution below [current], or `null` if already at the lowest / unknown tier.
     */
    fun lower(streams: List<VideoStream>, current: VideoStream): VideoStream? {
        nativeStreamIndex("lower", streams, current)?.let { return streams.getOrNull(it) }
        return lowerCandidates(streams, current).maxByOrNull { extractHeight(it) }
    }

    private fun lowerCandidates(streams: List<VideoStream>, current: VideoStream): List<VideoStream> {
        val currentHeight = extractHeight(current)
        if (currentHeight <= 0) return emptyList()
        return streams.filter { stream ->
            val h = extractHeight(stream)
            h in 1 until currentHeight
        }
    }

    fun recommendedLabel(bandwidthKbps: Int): String {
        val budget = bandwidthBudget(bandwidthKbps)
        if (budget <= 0) return "无法判定"
        return referenceKbps.lastOrNull { it.second <= budget }?.let { "${it.first}p" } ?: "低于 144p"
    }
}

/** Prefers an untried same-tier stream, then a lower tier, then any remaining candidate. */
internal fun chooseCompatibleFallbackStream(
    available: List<VideoStream>,
    current: VideoStream,
    attemptedUrls: Set<String>,
): VideoStream? {
    nativeStreamIndex("compatible", available, current, attemptedUrls)?.let { return available.getOrNull(it) }
    val candidates = available.filter { it.url != current.url && it.url !in attemptedUrls }
    if (candidates.isEmpty()) return null
    val currentHeight = StreamSelector.extractHeight(current)
    if (currentHeight > 0) {
        candidates.firstOrNull { StreamSelector.extractHeight(it) == currentHeight }?.let { return it }
        candidates.filter { StreamSelector.extractHeight(it) in 1 until currentHeight }
            .maxByOrNull(StreamSelector::extractHeight)?.let { return it }
    }
    return candidates.filter { StreamSelector.extractHeight(it) in 1..1080 }
        .maxByOrNull(StreamSelector::extractHeight) ?: candidates.firstOrNull()
}

/** Returns an untried alternate stream at the exact same resolution tier; never drops quality. */
internal fun chooseSameTierFallbackStream(
    available: List<VideoStream>,
    current: VideoStream,
    attemptedUrls: Set<String>,
): VideoStream? {
    nativeStreamIndex("same", available, current, attemptedUrls)?.let { return available.getOrNull(it) }
    val currentHeight = StreamSelector.extractHeight(current)
    if (currentHeight <= 0) return null
    return available.firstOrNull { stream ->
        stream.url != current.url &&
            stream.url !in attemptedUrls &&
            StreamSelector.extractHeight(stream) == currentHeight
    }
}

/** Returns the highest untried stream strictly below [current] for user-confirmed downgrade. */
internal fun chooseLowerFallbackStream(
    available: List<VideoStream>,
    current: VideoStream,
    attemptedUrls: Set<String>,
): VideoStream? {
    nativeStreamIndex("lowerFallback", available, current, attemptedUrls)?.let { return available.getOrNull(it) }
    val currentHeight = StreamSelector.extractHeight(current)
    if (currentHeight <= 0) return null
    return available
        .filter { stream ->
            stream.url != current.url &&
                stream.url !in attemptedUrls &&
                StreamSelector.extractHeight(stream) in 1 until currentHeight
        }
        .maxByOrNull(StreamSelector::extractHeight)
}
