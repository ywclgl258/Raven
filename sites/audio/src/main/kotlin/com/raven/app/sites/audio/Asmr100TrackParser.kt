package com.raven.app.sites.audio

import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.HtmlUrlCleaner
import kotlinx.serialization.json.JsonObject
import java.util.Locale
import kotlin.math.roundToInt

internal data class Asmr100TrackSummary(
    val streams: List<VideoStream>,
    val downloadStreams: List<VideoStream>,
    val subtitleCount: Int = 0,
    val scriptCount: Int = 0,
    val imageCount: Int = 0,
    val totalDurationSeconds: Int = 0,
    val subtitleUrls: List<String> = emptyList(),
)

/**
 * Pure parser for ASMR Online `/api/tracks/{id}?v=2` folder/audio/subtitle/script/image trees.
 */
internal object Asmr100TrackParser {

    private val formatFolderNames = setOf(
        "mp3", "wav", "flac", "m4a", "ogg", "opus", "aac", "audio", "lossless", "mp3版", "wav版",
    )
    private val subtitleExtensions = setOf("vtt", "lrc", "srt", "ass")
    private val scriptExtensions = setOf("txt", "pdf", "md", "rtf")
    private val streamExtensionPriority = listOf("mp3", "m4a", "ogg", "opus", "flac", "wav", "aac")
    private val downloadExtensionPriority = listOf("flac", "wav", "mp3", "m4a", "ogg", "opus", "aac")

    fun parseTrackTree(rootNodes: List<JsonObject>): Asmr100TrackSummary {
        data class RawAudioTrack(
            val title: String,
            val folderPath: String,
            val folderGroup: String,
            val stem: String,
            val streamUrl: String,
            val downloadUrl: String,
            val extension: String,
            val durationSeconds: Int,
            val sizeBytes: Long?,
            val order: Int,
        )

        data class RawSubtitle(
            val folderGroup: String,
            val stem: String,
            val url: String,
        )

        val collectedAudio = ArrayList<RawAudioTrack>()
        val collectedSubtitles = ArrayList<RawSubtitle>()
        var scriptCount = 0
        var imageCount = 0
        var order = 0

        fun normalizeFolderGroup(folderPath: String): String {
            if (folderPath.isBlank()) return ""
            val segments = folderPath.split('/').map { it.trim() }.filter { it.isNotEmpty() }
            val trimmed = if (segments.isNotEmpty() && segments.last().lowercase(Locale.ROOT) in formatFolderNames) {
                segments.dropLast(1)
            } else {
                segments
            }
            return trimmed.joinToString("/")
        }

        fun stripAudioAndSubExtensions(name: String): String {
            var current = name.trim()
            while (true) {
                val dot = current.lastIndexOf('.')
                if (dot <= 0 || dot >= current.lastIndex) break
                val ext = current.substring(dot + 1).lowercase(Locale.ROOT)
                if (ext in subtitleExtensions || ext in formatFolderNames || ext in scriptExtensions) {
                    current = current.substring(0, dot).trim()
                } else {
                    break
                }
            }
            return current
        }

        fun walk(node: JsonObject, folderPath: String) {
            val type = node.stringField("type").orEmpty().lowercase(Locale.ROOT)
            val title = node.stringField("title")?.let(HtmlUrlCleaner::cleanText).orEmpty()
            when (type) {
                "folder" -> {
                    val children = node.arrayField("children") ?: return
                    val nextPath = if (folderPath.isBlank()) title else "$folderPath/$title"
                    children.forEach { child -> (child as? JsonObject)?.let { walk(it, nextPath) } }
                }
                "audio" -> {
                    val streamUrl = node.stringField("mediaStreamUrl")
                        ?.takeIf { it.startsWith("http", ignoreCase = true) }
                        ?: node.stringField("mediaDownloadUrl")
                            ?.takeIf { it.startsWith("http", ignoreCase = true) }
                        ?: return
                    val downloadUrl = node.stringField("mediaDownloadUrl")
                        ?.takeIf { it.startsWith("http", ignoreCase = true) }
                        ?: streamUrl
                    val extension = extractExtension(streamUrl).ifBlank { extractExtension(title) }
                    val stem = if (extension.isNotBlank() && title.endsWith(".$extension", ignoreCase = true)) {
                        title.dropLast(extension.length + 1)
                    } else {
                        title
                    }
                    val durationSec = node.doubleField("duration")?.roundToInt()?.coerceAtLeast(0) ?: 0
                    val sizeBytes = node.longField("size")?.takeIf { it > 0L }
                    collectedAudio += RawAudioTrack(
                        title = title,
                        folderPath = folderPath,
                        folderGroup = normalizeFolderGroup(folderPath),
                        stem = stem,
                        streamUrl = streamUrl,
                        downloadUrl = downloadUrl,
                        extension = extension,
                        durationSeconds = durationSec,
                        sizeBytes = sizeBytes,
                        order = order++,
                    )
                }
                "text", "other" -> {
                    val ext = extractExtension(title)
                    val url = node.stringField("mediaStreamUrl")
                        ?.takeIf { it.startsWith("http", ignoreCase = true) }
                        ?: node.stringField("mediaDownloadUrl")
                            ?.takeIf { it.startsWith("http", ignoreCase = true) }
                    if (ext in subtitleExtensions && url != null) {
                        collectedSubtitles += RawSubtitle(
                            folderGroup = normalizeFolderGroup(folderPath),
                            stem = stripAudioAndSubExtensions(title).lowercase(Locale.ROOT),
                            url = url,
                        )
                    } else if (ext in scriptExtensions || type == "text") {
                        scriptCount++
                    }
                }
                "image" -> {
                    imageCount++
                }
            }
        }

        rootNodes.forEach { walk(it, "") }

        val subtitleKeysByFolder = collectedSubtitles.map { it.folderGroup.lowercase(Locale.ROOT) to it.stem }.toSet()
        val subtitleStemsGlobal = collectedSubtitles.map { it.stem }.toSet()

        fun hasMatchingSubtitle(track: RawAudioTrack): Boolean {
            val normStem = stripAudioAndSubExtensions(track.title).lowercase(Locale.ROOT)
            val normFolder = track.folderGroup.lowercase(Locale.ROOT)
            return (normFolder to normStem) in subtitleKeysByFolder ||
                (normStem.isNotEmpty() && normStem in subtitleStemsGlobal)
        }

        fun formatTrackLabel(track: RawAudioTrack, matchedSubtitle: Boolean): String {
            // Preserve single " · " between folder and title so AudioWorkViewModel.parseAudioTrackEntry
            // cleanly splits folder and track display title.
            val decoratedTitle = buildString {
                append(track.title)
                if (matchedSubtitle) append(" [字幕]")
                if (track.durationSeconds > 0) append(" (${formatClockDuration(track.durationSeconds)})")
            }
            return if (track.folderPath.isBlank()) decoratedTitle else "${track.folderPath} · $decoratedTitle"
        }

        val grouped = collectedAudio.groupBy { it.folderGroup to it.stem }

        val streamBest = grouped.values.map { group ->
            group.minByOrNull { track ->
                val idx = streamExtensionPriority.indexOf(track.extension)
                if (idx >= 0) idx else streamExtensionPriority.size
            } ?: group.first()
        }.sortedBy { it.order }

        val downloadBest = grouped.values.map { group ->
            group.minByOrNull { track ->
                val idx = downloadExtensionPriority.indexOf(track.extension)
                if (idx >= 0) idx else downloadExtensionPriority.size
            } ?: group.first()
        }.sortedBy { it.order }

        val streams = streamBest.map { track ->
            val hasSub = hasMatchingSubtitle(track)
            val bandwidth = if (track.sizeBytes != null && track.durationSeconds > 0) {
                (track.sizeBytes * 8L) / track.durationSeconds
            } else {
                null
            }
            VideoStream(
                quality = track.extension.uppercase(Locale.ROOT).ifBlank { "AUDIO" },
                label = formatTrackLabel(track, hasSub),
                url = track.streamUrl,
                isHls = false,
                mimeTypeHint = audioMimeHint(track.extension),
                bandwidthBps = bandwidth,
            )
        }

        val downloadStreams = downloadBest.map { track ->
            val hasSub = hasMatchingSubtitle(track)
            VideoStream(
                quality = track.extension.uppercase(Locale.ROOT).ifBlank { "AUDIO" },
                label = formatTrackLabel(track, hasSub),
                url = track.downloadUrl,
                isHls = false,
                mimeTypeHint = audioMimeHint(track.extension),
            )
        }

        val totalDuration = streamBest.sumOf { it.durationSeconds }
        return Asmr100TrackSummary(
            streams = streams,
            downloadStreams = downloadStreams,
            subtitleCount = collectedSubtitles.size,
            scriptCount = scriptCount,
            imageCount = imageCount,
            totalDurationSeconds = totalDuration,
            subtitleUrls = collectedSubtitles.map { it.url }.distinct(),
        )
    }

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

    private fun extractExtension(raw: String): String =
        raw.substringBefore('?')
            .substringBefore('#')
            .substringAfterLast('.', "")
            .lowercase(Locale.ROOT)
            .takeIf { it.length in 1..5 && it.all(Char::isLetterOrDigit) }
            ?: ""
}
