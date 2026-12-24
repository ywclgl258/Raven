package com.raven.app.sites.audio

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.HtmlUrlCleaner
import kotlinx.serialization.json.JsonObject
import java.util.Locale
import kotlin.math.roundToInt
import com.raven.app.core.sitespi.stringOrNull
import com.raven.app.core.sitespi.safeLong
import com.raven.app.core.sitespi.safeDouble
import com.raven.app.core.sitespi.safeArray

internal data class Asmr100TrackSummary(
    val streams: List<VideoStream>,
    val downloadStreams: List<VideoStream>,
    val subtitleCount: Int = 0,
    val scriptCount: Int = 0,
    val imageCount: Int = 0,
    val totalDurationSeconds: Int = 0,
)

/** Pure parser for ASMR Online `/api/tracks/{id}?v=2` trees. */
internal object Asmr100TrackParser {

    private val formatFolderNames = setOf(
        "mp3", "wav", "flac", "m4a", "ogg", "opus", "aac", "audio", "lossless", "mp3版", "wav版",
    )
    private val scriptExtensions = setOf("txt", "pdf", "md", "rtf")
    private val streamExtensionPriority = listOf("mp3", "m4a", "ogg", "opus", "flac", "wav", "aac")
    private val downloadExtensionPriority = listOf("flac", "wav", "mp3", "m4a", "ogg", "opus", "aac")

    private data class RawAudioTrack(
        val title: String,
        val folderPath: String,
        val folderGroup: String,
        val stem: String,
        val streamUrl: String,
        val downloadUrl: String,
        val extension: String,
        val siteDownloadExtension: String?,
        val durationSeconds: Int,
        val sizeBytes: Long?,
        val order: Int,
    )

    private class TrackTreeCollector {
        val audio = ArrayList<RawAudioTrack>()
        val subtitles = Asmr100TrackSubtitles()
        var scriptCount = 0
        var imageCount = 0
        private var order = 0

        fun nextOrder(): Int = order++
    }

    private class TrackSelection(
        val streams: List<RawAudioTrack>,
        val downloads: List<RawAudioTrack>,
        val unique: (RawAudioTrack) -> Boolean,
    )

    private fun selectTracks(tracks: List<RawAudioTrack>): TrackSelection {
        // Only equality of folder groups matters. Avoid repeating long paths in every row.
        val folders = HashMap<String, String>()
        val writeTracks: RustParsers.Packet.() -> Unit = {
            int(tracks.size)
            for (track in tracks) {
                text(folders.getOrPut(track.folderGroup) { folders.size.toString() })
                text(track.stem)
                text(track.extension)
                text(track.siteDownloadExtension.orEmpty())
            }
        }
        RustParsers.request(31, writeTracks) {
            val streams = indices(tracks.size).map(tracks::get)
            val downloads = indices(tracks.size).map(tracks::get)
            val unique = BooleanArray(tracks.size)
            indices(tracks.size).forEach { unique[it] = true }
            TrackSelection(streams, downloads) { unique[it.order] }
        }?.let { return it }
        // Selection and subtitle uniqueness depend on all groups, so the batch cannot be split.
        check(RustParsers.available && RustParsers.encodePacket(writeTracks) == null) { "Rust op 31 unavailable" }
        val grouped = tracks.groupBy { it.folderGroup to it.stem }
        val streamBest = selectBestByPriority(grouped, streamExtensionPriority)
        val downloadTracks = grouped.values.flatMap { group ->
            group.filter { it.siteDownloadExtension != null }
                .sortedBy { extensionRank(it.siteDownloadExtension, downloadExtensionPriority) }
                .ifEmpty { listOf(group.minBy { extensionRank(it.extension, downloadExtensionPriority) }) }
        }

        val groupCounts = grouped.keys.groupingBy { it.second.lowercase(Locale.ROOT) }.eachCount()
        return TrackSelection(streamBest, downloadTracks) { groupCounts[it.stem.lowercase(Locale.ROOT)] == 1 }
    }

    fun parseTrackTree(rootNodes: List<JsonObject>): Asmr100TrackSummary {
        val collector = TrackTreeCollector()
        rootNodes.forEach { walkTrackNode(it, "", collector) }
        val selection = selectTracks(collector.audio)
        fun subtitlesFor(track: RawAudioTrack, extension: String = track.extension) = collector.subtitles.forTrack(
            track.stem, track.folderPath, track.folderGroup, extension,
            uniqueGroup = selection.unique(track),
        )

        val streams = selection.streams.map { track ->
            val subtitles = subtitlesFor(track)
            val bandwidth = track.sizeBytes?.takeIf { track.durationSeconds > 0 }
                ?.let { it * 8L / track.durationSeconds }
            VideoStream(
                quality = track.extension.uppercase(Locale.ROOT).ifBlank { "AUDIO" },
                label = formatTrackLabel(track, subtitles.isNotEmpty()),
                url = track.streamUrl,
                isHls = false,
                mimeTypeHint = audioMimeHint(track.extension),
                subtitles = subtitles,
                bandwidthBps = bandwidth,
            )
        }

        val downloadStreams = selection.downloads.map { track ->
            val nativeExtension = track.siteDownloadExtension
            val extension = nativeExtension ?: track.extension
            val subtitles = subtitlesFor(track, extension)
            VideoStream(
                quality = extension.uppercase(Locale.ROOT).ifBlank { "AUDIO" },
                label = nativeExtension?.let { trackLabel(track, track.stem) }
                    ?: formatTrackLabel(track, subtitles.isNotEmpty()),
                url = track.downloadUrl,
                isHls = false,
                mimeTypeHint = when (nativeExtension) {
                    "aac" -> "audio/aac"
                    "opus" -> "audio/opus"
                    else -> audioMimeHint(extension)
                },
                subtitles = subtitles,
                isSiteDownload = nativeExtension != null,
            )
        }

        val totalDuration = selection.streams.sumOf { it.durationSeconds }
        return Asmr100TrackSummary(
            streams = streams,
            downloadStreams = downloadStreams,
            subtitleCount = collector.subtitles.count,
            scriptCount = collector.scriptCount,
            imageCount = collector.imageCount,
            totalDurationSeconds = totalDuration,
        )
    }

    private fun walkTrackNode(
        node: JsonObject,
        folderPath: String,
        collector: TrackTreeCollector,
    ) {
        val type = node.stringOrNull("type").orEmpty().lowercase(Locale.ROOT)
        val title = node.stringOrNull("title")?.let(HtmlUrlCleaner::cleanText).orEmpty()
        when (type) {
            "folder" -> {
                val children = node.safeArray("children") ?: return
                val nextPath = if (folderPath.isBlank()) title else "$folderPath/$title"
                children.forEach { child -> (child as? JsonObject)?.let { walkTrackNode(it, nextPath, collector) } }
            }
            "audio" -> collectAudioNode(node, title, folderPath, collector)
            "text", "other", "subtitle" -> collectTextOrSubtitleNode(node, type, title, folderPath, collector)
            "image" -> collector.imageCount++
        }
    }

    private fun collectAudioNode(
        node: JsonObject,
        title: String,
        folderPath: String,
        collector: TrackTreeCollector,
    ) {
        val providedDownloadUrl = node.stringOrNull("mediaDownloadUrl")
            ?.takeIf { UrlSanitizer.isSafeHttpUrl(it, allowHttp = true) }
        val streamUrl = node.stringOrNull("mediaStreamUrl")
            ?.takeIf { UrlSanitizer.isSafeHttpUrl(it, allowHttp = true) }
            ?: providedDownloadUrl ?: return
        val titleExtension = extractExtension(title)
        val extension = extractUrlExtension(streamUrl).ifBlank { titleExtension }
        val nativeExtension = providedDownloadUrl?.takeIf(UrlSanitizer::isHttpsUrl)?.let { url ->
            extractUrlExtension(url).ifBlank { titleExtension }.takeIf { audioMimeHint(it) != null }
        }
        val stem = if (audioMimeHint(titleExtension) != null) {
            title.dropLast(titleExtension.length + 1)
        } else {
            title
        }
        val durationSec = node.safeDouble("duration")?.roundToInt()?.coerceAtLeast(0) ?: 0
        val sizeBytes = node.safeLong("size")?.takeIf { it > 0L }
        collector.audio += RawAudioTrack(
            title = title,
            folderPath = folderPath,
            folderGroup = normalizeFolderGroup(folderPath),
            stem = stem,
            streamUrl = streamUrl,
            downloadUrl = providedDownloadUrl?.takeIf(UrlSanitizer::isHttpsUrl) ?: streamUrl,
            extension = extension,
            siteDownloadExtension = nativeExtension,
            durationSeconds = durationSec,
            sizeBytes = sizeBytes,
            order = collector.nextOrder(),
        )
    }

    private fun collectTextOrSubtitleNode(
        node: JsonObject,
        type: String,
        title: String,
        folderPath: String,
        collector: TrackTreeCollector,
    ) {
        val ext = extractExtension(title)
        if (collector.subtitles.add(node, title, folderPath, normalizeFolderGroup(folderPath))) return
        if (ext in scriptExtensions || type == "text") {
            collector.scriptCount++
        }
    }

    private fun selectBestByPriority(
        grouped: Map<Pair<String, String>, List<RawAudioTrack>>,
        priority: List<String>,
    ): List<RawAudioTrack> = grouped.values.map { group ->
        group.minBy { extensionRank(it.extension, priority) }
    }.sortedBy { it.order }

    private fun extensionRank(extension: String?, priority: List<String>): Int =
        priority.indexOf(extension.orEmpty()).takeIf { it >= 0 } ?: priority.size

    private fun normalizeFolderGroup(folderPath: String): String {
        if (folderPath.isBlank()) return ""
        val segments = folderPath.split('/').map { it.trim() }.filter { it.isNotEmpty() }
        val trimmed = if (segments.isNotEmpty() && segments.last().lowercase(Locale.ROOT) in formatFolderNames) {
            segments.dropLast(1)
        } else {
            segments
        }
        return trimmed.joinToString("/")
    }

    private fun formatTrackLabel(track: RawAudioTrack, matchedSubtitle: Boolean): String {
        // Keep the separator used by AudioWorkViewModel.parseAudioTrackEntry.
        val decoratedTitle = buildString {
            append(track.title)
            if (matchedSubtitle) append(" [字幕]")
            if (track.durationSeconds > 0) append(" (${formatClockDuration(track.durationSeconds)})")
        }
        return trackLabel(track, decoratedTitle)
    }

    private fun trackLabel(track: RawAudioTrack, title: String): String =
        if (track.folderPath.isBlank()) title else "${track.folderPath} · $title"

    fun audioMimeHint(extension: String): String? = when (extension.lowercase(Locale.ROOT)) {
        "mp3" -> "audio/mpeg"
        "wav" -> "audio/wav"
        "flac" -> "audio/flac"
        "m4a", "aac" -> "audio/mp4"
        "ogg", "opus" -> "audio/ogg"
        else -> null
    }

    fun formatClockDuration(seconds: Int): String {
        val safe = seconds.coerceAtLeast(0)
        val hours = safe / 3600
        val mins = (safe % 3600) / 60
        val secs = safe % 60
        return if (hours > 0) {
            String.format(Locale.ROOT, "%d:%02d:%02d", hours, mins, secs)
        } else {
            String.format(Locale.ROOT, "%02d:%02d", mins, secs)
        }
    }

    private fun extractUrlExtension(url: String): String =
        extractExtension(UrlSanitizer.parseUriOrNull(url)?.path?.substringAfterLast('/').orEmpty())

    private fun extractExtension(raw: String): String = raw.substringAfterLast('.', "")
        .lowercase(Locale.ROOT)
        .takeIf { it.length in 1..5 && it.all(Char::isLetterOrDigit) }
        .orEmpty()
}
