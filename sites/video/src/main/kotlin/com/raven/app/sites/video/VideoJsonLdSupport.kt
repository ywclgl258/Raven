package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.sitespi.HtmlUrlCleaner
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import org.jsoup.nodes.Document

/**
 * schema.org `VideoObject` (JSON-LD) metadata extraction shared by video site parsers.
 * Split out of [VideoSiteSupport] so each support object stays cohesive.
 */
internal object VideoJsonLdSupport {
    private val lenientJson = Json { ignoreUnknownKeys = true; isLenient = true }

    data class JsonLdVideoMetadata(
        val title: String = "",
        val description: String = "",
        val thumbnailUrl: String = "",
        val durationSeconds: Int? = null,
        val uploadDate: String? = null,
        val views: Long? = null,
    )

    /**
     * Extracts schema.org `VideoObject` fields from `<script type="application/ld+json">` blocks
     * as a structured fallback when site HTML selectors vary or omit metadata.
     */
    fun extractJsonLdVideoMetadata(
        doc: Document,
        matchesWork: (String) -> Boolean = { true },
    ): JsonLdVideoMetadata? {
        for (script in scripts(doc)) {
            val native = nativeVideo(script)
            if (native != null) {
                val item = native.firstOrNull() ?: continue
                if (matchesWork(item.workUrl) && item.metadata != JsonLdVideoMetadata()) return item.metadata
                continue
            }
            val videoObj = parseScript(script) ?: continue
            if (!matchesWork(videoObj.workUrl())) continue
            val title = HtmlUrlCleaner.cleanText(videoObj.strVal("name"))
            val description = HtmlUrlCleaner.cleanText(videoObj.strVal("description"))
            val thumb = when (val t = videoObj["thumbnailUrl"]) {
                is JsonPrimitive -> t.contentOrNull.orEmpty()
                is JsonArray -> (t.firstOrNull() as? JsonPrimitive)?.contentOrNull.orEmpty()
                else -> ""
            }
            val duration = VideoSiteSupport.parseDurationSeconds(videoObj.strVal("duration"))
            val uploadDate = VideoSiteSupport.extractDateLabel(
                videoObj.strVal("uploadDate").ifBlank { videoObj.strVal("datePublished") },
            )
            val views = extractJsonLdViews(videoObj)
            if (title.isNotEmpty() || description.isNotEmpty() || thumb.isNotEmpty() ||
                duration != null || uploadDate != null || views != null
            ) {
                return JsonLdVideoMetadata(
                    title = title,
                    description = description,
                    thumbnailUrl = thumb,
                    durationSeconds = duration,
                    uploadDate = uploadDate,
                    views = views,
                )
            }
        }
        return null
    }

    fun workBoundContentUrls(doc: Document, matchesWork: (String) -> Boolean): Sequence<String> =
        scripts(doc).mapNotNull { script ->
            val native = nativeVideo(script)
            if (native != null) native.firstOrNull()?.takeIf { matchesWork(it.workUrl) }?.contentUrl
            else parseScript(script)?.takeIf { matchesWork(it.workUrl()) }?.strVal("contentUrl")
        }.filter(String::isNotBlank)

    private fun JsonObject.workUrl() = strVal("url").ifBlank { strVal("mainEntityOfPage") }

    internal data class SchemaVideo(val workUrl: String, val contentUrl: String, val metadata: JsonLdVideoMetadata)

    private fun scripts(doc: Document) = doc.select("script[type=application/ld+json]")
        .asSequence().map { it.data().trim() }.filter(String::isNotEmpty)

    private fun nativeVideo(script: String): List<SchemaVideo>? = RustParsers.parseText(108, script) {
        if (!hasRemaining()) return@parseText emptyList()
        listOf(readSchema(this))
    }

    internal fun readSchema(frame: RustParsers.Frame): SchemaVideo = with(frame) {
        val workUrl = text()
        val contentUrl = text()
        val metadata = JsonLdVideoMetadata(
            title = text(),
            description = text(),
            thumbnailUrl = text(),
            uploadDate = VideoSiteSupport.extractDateLabel(text()),
            durationSeconds = int().takeIf { it > 0 },
            views = long().takeIf { it >= 0 },
        )
        SchemaVideo(workUrl, contentUrl, metadata)
    }

    private fun parseScript(script: String): JsonObject? =
        runCatching { lenientJson.parseToJsonElement(script) }.getOrNull()?.let(::findVideoObject)

    private fun findVideoObject(element: JsonElement): JsonObject? = when (element) {
        is JsonObject -> {
            val typeStr = when (val t = element["@type"]) {
                is JsonPrimitive -> t.contentOrNull.orEmpty()
                is JsonArray -> t.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.joinToString(",")
                else -> ""
            }
            if (typeStr.contains("VideoObject", ignoreCase = true)) {
                element
            } else {
                element["@graph"]?.let { findVideoObject(it) }
            }
        }
        is JsonArray -> element.firstNotNullOfOrNull { findVideoObject(it) }
        else -> null
    }

    private fun extractJsonLdViews(obj: JsonObject): Long? {
        (obj["interactionCount"] as? JsonPrimitive)?.let { p ->
            p.longOrNull?.takeIf { it >= 0L }?.let { return it }
            VideoSiteSupport.parseCount(p.contentOrNull)?.let { return it }
        }
        val stats = obj["interactionStatistic"] ?: return null
        val entries = when (stats) {
            is JsonArray -> stats.mapNotNull { it as? JsonObject }
            is JsonObject -> listOf(stats)
            else -> emptyList()
        }
        val watchStat = entries.firstOrNull { stat ->
            val typeVal = stat["interactionType"].toString()
            typeVal.contains("WatchAction", ignoreCase = true)
        } ?: entries.firstOrNull()
        return (watchStat?.get("userInteractionCount") as? JsonPrimitive)?.let { p ->
            p.longOrNull?.takeIf { it >= 0L } ?: VideoSiteSupport.parseCount(p.contentOrNull)
        }
    }

    private fun JsonObject.strVal(key: String): String =
        (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
}
