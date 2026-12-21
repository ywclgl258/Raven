package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.JsExtractor
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import org.jsoup.nodes.Document

internal object PornhubStreamParsers {
    private val mediaDefRegex = Regex(
        """"height"\s*:\s*(\d+)[^\{\}]*?"format"\s*:\s*"(hls|mp4)"[^\{\}]*?"videoUrl"\s*:\s*"(https?:[^"]+)"""",
    )
    private val fallbackM3u8Regex = Regex(""""videoUrl"\s*:\s*"(https?:[^"]+\.m3u8[^"]*)"""")
    private val flashvarVttRegex = Regex(""""(?:vtt|thumbsVtt|thumbnailsVtt)"\s*:\s*"(https?:[^"]+\.vtt[^"]*)"""", RegexOption.IGNORE_CASE)
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * Extracts HLS/MP4 streams from `mediaDefinitions` in `flashvars_<id>` scripts.
     * Supports both structured JSON array parsing (any field order) and non-nested brace regex fallback.
     */
    fun extractStreams(doc: Document): List<VideoStream> {
        val allScripts = doc.select("script").map { it.data() }
        val matching = allScripts.filter { it.contains("mediaDefinitions") }
        val source = matching.ifEmpty { allScripts }.joinToString("\n")
        val found = LinkedHashMap<String, VideoStream>()

        // 1. Structured balanced-array JSON parse (handles arbitrary property order)
        var searchFrom = 0
        while (true) {
            val marker = source.indexOf("mediaDefinitions", searchFrom)
            if (marker < 0) break
            val bracketStart = source.indexOf('[', marker)
            if (bracketStart < 0) break
            val arrayText = JsExtractor.extractBalanced(source, bracketStart, '[', ']')
            if (arrayText != null) {
                parseMediaDefinitionsInto(arrayText, found)
            }
            searchFrom = marker + "mediaDefinitions".length
        }

        // 2. Non-nested brace regex fallback (handles non-strict JS object literals)
        for (match in mediaDefRegex.findAll(source)) {
            val height = match.groupValues[1].toIntOrNull() ?: 0
            val format = match.groupValues[2].lowercase()
            val rawUrl = JsExtractor.unescapeJsString(match.groupValues[3]).trim()
            if (!rawUrl.startsWith("http://") && !rawUrl.startsWith("https://")) continue
            addMediaDefinitionStream(found, height, format, rawUrl)
        }

        if (found.isNotEmpty()) {
            val allStreams = found.values.toList()
            val directStreams = allStreams.filterNot { isGetMediaEndpoint(it.url) }
            val effective = directStreams.ifEmpty { allStreams }
            return sortStreams(effective)
        }

        return fallbackM3u8Regex.findAll(source)
            .map { m ->
                val url = JsExtractor.unescapeJsString(m.groupValues[1]).trim()
                VideoStream(
                    quality = "auto",
                    label = "自动",
                    url = url,
                    isHls = true,
                    mimeTypeHint = "application/vnd.apple.mpegurl",
                )
            }
            .distinctBy { it.url }
            .toList()
    }

    fun isGetMediaEndpoint(url: String): Boolean =
        url.contains("/video/get_media", ignoreCase = true)

    /**
     * Parses the JSON array returned by `/video/get_media?...` into playable streams.
     */
    fun parseGetMediaJson(jsonText: String): List<VideoStream> {
        val found = LinkedHashMap<String, VideoStream>()
        parseMediaDefinitionsInto(jsonText, found)
        val direct = found.values.filterNot { isGetMediaEndpoint(it.url) }
        return sortStreams(direct)
    }

    private fun parseMediaDefinitionsInto(arrayText: String, target: LinkedHashMap<String, VideoStream>) {
        RustParsers.parseText(111, arrayText) {
            buildList {
                while (hasRemaining()) {
                    val height = int()
                    val format = text()
                    val url = text()
                    require(format == "mp4" || format == "hls")
                    require(url.startsWith("http://") || url.startsWith("https://"))
                    add(Triple(height, format, url))
                }
            }
        }?.let { streams ->
            streams.forEach { (height, format, url) -> addMediaDefinitionStream(target, height, format, url) }
            return
        }
        val arr = runCatching { json.parseToJsonElement(arrayText) as? JsonArray }.getOrNull() ?: return
        for (el in arr) {
            val obj = el as? JsonObject ?: continue
            val rawUrl = (obj["videoUrl"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (!rawUrl.startsWith("http://") && !rawUrl.startsWith("https://")) continue
            val declaredFormat = (obj["format"] as? JsonPrimitive)?.contentOrNull?.lowercase()
            val format = when {
                declaredFormat == "hls" || declaredFormat == "mp4" -> declaredFormat
                rawUrl.substringBefore('?').endsWith(".m3u8", ignoreCase = true) -> "hls"
                else -> "mp4"
            }
            val height = (obj["height"] as? JsonPrimitive)?.intOrNull
                ?: (obj["quality"] as? JsonPrimitive)?.intOrNull
                ?: (obj["quality"] as? JsonPrimitive)?.contentOrNull?.removeSuffix("p")?.toIntOrNull()
                ?: 0
            addMediaDefinitionStream(target, height, format, rawUrl)
        }
    }

    internal fun readDefinitions(frame: RustParsers.Frame): List<VideoStream> = with(frame) {
        val found = LinkedHashMap<String, VideoStream>()
        repeat(count(12)) {
            val height = int()
            val format = text()
            val url = text()
            require(format == "mp4" || format == "hls")
            require(url.startsWith("http://") || url.startsWith("https://"))
            addMediaDefinitionStream(found, height, format, url)
        }
        val all = found.values.toList()
        sortStreams(all.filterNot { isGetMediaEndpoint(it.url) }.ifEmpty { all })
    }

    private fun sortStreams(streams: List<VideoStream>): List<VideoStream> =
        streams.sortedWith(
            compareByDescending<VideoStream> { it.isHls }
                .thenByDescending { VideoSiteSupport.parseStreamHeight(it.label) },
        )

    private fun addMediaDefinitionStream(
        target: LinkedHashMap<String, VideoStream>,
        height: Int,
        format: String,
        url: String,
    ) {
        val isMp4 = format == "mp4"
        val label = when {
            isMp4 && height > 0 -> "${height}p MP4"
            isMp4 -> "MP4 原画"
            height > 0 -> "${height}p"
            else -> "自动"
        }
        val quality = when {
            isMp4 && height > 0 -> "${height}p-mp4"
            isMp4 -> "mp4"
            height > 0 -> "${height}p"
            else -> "auto"
        }
        target.putIfAbsent(
            label,
            VideoStream(
                quality = quality,
                label = label,
                url = url,
                isHls = !isMp4,
                mimeTypeHint = if (isMp4) "video/mp4" else "application/vnd.apple.mpegurl",
            ),
        )
    }

    fun extractSeekPreviewVttUrl(doc: Document, baseUrl: String = PornhubSitePlugin.BASE_URL): String? {
        val scripts = doc.select("script").map { it.data() }
        for (script in scripts) {
            val match = flashvarVttRegex.find(script) ?: continue
            val raw = JsExtractor.unescapeJsString(match.groupValues[1]).trim()
            val resolved = VideoSiteSupport.resolveAbsolute(baseUrl, raw)
            if (resolved.isNotBlank()) return resolved
        }
        return null
    }
}
