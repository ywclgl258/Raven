package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

internal class HitomiGalleryInfo(
    val id: String,
    val title: String,
    val japaneseTitle: String,
    val language: String,
    val type: String,
    val date: String,
    val files: List<HitomiFile?>?,
    val related: List<Int>,
    val facets: List<HitomiFacet>,
)

internal class HitomiFile(val hash: String, val width: Int, val height: Int)
internal class HitomiFacet(val namespace: String, val name: String)

/**
 * Pure JSON & URL parsers for [HitomiSitePlugin] (`galleries/<id>.js` metadata, page extraction,
 * related gallery ID extraction, and facet link resolution).
 */
internal class HitomiParser(
    private val descriptor: SiteDescriptor,
    private val json: Json,
) {

    private val galleryDetailParser = HitomiGalleryDetailParser(descriptor)

    fun parseGalleryInfoScript(script: String, expectedId: String): HitomiGalleryInfo {
        val match = GALLERY_INFO_REGEX.matchEntire(script)
            ?: throw SiteException.ParseError("Hitomi 画廊信息格式已变化", siteId = SiteId.HITOMI)
        val rawJson = match.groupValues[1].trim().removeSuffix(";")
        RustParsers.parseText(368, rawJson) {
            val id = text()
            val title = text()
            val japaneseTitle = text()
            val language = text()
            val type = text()
            val date = text()
            val files = buildList {
                repeat(int().also { require(it > 0) }) { add(HitomiFile(text(), int(), int())) }
            }
            val related = buildList {
                repeat(int().also { require(it >= 0) }) { add(int().also { n -> require(n > 0) }) }
            }
            val facets = buildList {
                while (hasRemaining()) add(HitomiFacet(text(), text()))
            }
            HitomiGalleryInfo(id, title, japaneseTitle, language, type, date, files, related, facets)
        }?.let {
            verifyGalleryId(it.id, expectedId)
            return it
        }
        val obj = try {
            json.parseToJsonElement(rawJson) as? JsonObject
        } catch (e: Exception) {
            throw SiteException.ParseError("Hitomi 画廊 JSON 解析失败：${e.message}", siteId = SiteId.HITOMI, cause = e)
        } ?: throw SiteException.ParseError("Hitomi 画廊信息非 JSON 对象", siteId = SiteId.HITOMI)

        verifyGalleryId(obj.hitomiStringOrEmpty("id"), expectedId)
        val blocked = (obj["blocked"] as? JsonPrimitive)?.booleanOrNull == true ||
            (obj["blocked"] as? JsonPrimitive)?.intOrNull == 1 ||
            obj.hitomiStringOrEmpty("blocked").equals("true", ignoreCase = true) ||
            obj.hitomiStringOrEmpty("blocked") == "1"
        if (blocked) {
            throw SiteException.Forbidden(message = "原站不允许访问此画廊", siteId = SiteId.HITOMI)
        }
        val files = obj["files"]?.hitomiAsArrayOrNull()?.map { el ->
            el.hitomiAsObjectOrNull()?.let { row ->
                HitomiFile(row.hitomiStringOrEmpty("hash"), row.hitomiIntOrZero("width"), row.hitomiIntOrZero("height"))
            }
        }
        val related = obj["related"]?.hitomiAsArrayOrNull().orEmpty().mapNotNull { el ->
            val prim = el as? JsonPrimitive ?: return@mapNotNull null
            (prim.intOrNull ?: prim.contentOrNull?.toIntOrNull())?.takeIf { it > 0 }
        }.distinct()
        val facets = FACET_SPECS.flatMap { (arrayKey, propKey, defaultField) ->
            obj[arrayKey]?.hitomiAsArrayOrNull().orEmpty().mapNotNull { raw ->
                val item = raw.hitomiAsObjectOrNull() ?: return@mapNotNull null
                val namespace = when {
                    arrayKey == "tags" && item.hitomiStringOrEmpty("female") == "1" -> "female"
                    arrayKey == "tags" && item.hitomiStringOrEmpty("male") == "1" -> "male"
                    else -> defaultField
                }
                HitomiFacet(namespace, item.hitomiStringOrEmpty(propKey))
            }
        }
        return HitomiGalleryInfo(
            id = expectedId,
            title = obj.hitomiStringOrEmpty("title").ifBlank { obj.hitomiStringOrEmpty("japanese_title") },
            japaneseTitle = obj.hitomiStringOrEmpty("japanese_title"),
            language = obj.hitomiStringOrEmpty("language_localname").ifBlank { obj.hitomiStringOrEmpty("language") },
            type = obj.hitomiStringOrEmpty("type"),
            date = obj.hitomiStringOrEmpty("date"),
            files = files,
            related = related,
            facets = facets,
        )
    }

    private fun verifyGalleryId(actual: String, expected: String) {
        if (actual != expected) {
            throw SiteException.ParseError("Hitomi 返回的画廊编号不一致", siteId = SiteId.HITOMI)
        }
    }

    fun extractRelatedIds(obj: HitomiGalleryInfo, selfId: String, limit: Int = 6): List<Int> =
        obj.related.filterNot { it.toString() == selfId }.take(limit)

    fun parseGallerySummary(
        obj: HitomiGalleryInfo,
        routing: HitomiSitePlugin.RoutingConfig,
    ): MediaItem = galleryDetailParser.parseGallerySummary(obj, routing)

    fun parseGalleryDetail(
        obj: HitomiGalleryInfo,
        routing: HitomiSitePlugin.RoutingConfig,
        related: List<MediaItem> = emptyList(),
    ): GalleryDetail = galleryDetailParser.parseGalleryDetail(obj, routing, related)

    fun parsePageImage(obj: HitomiGalleryInfo, page: Int, routing: HitomiSitePlugin.RoutingConfig): GalleryPage {
        val files = obj.files
            ?: throw SiteException.ParseError("Hitomi 未返回图页", siteId = SiteId.HITOMI)
        if (page !in 1..files.size) {
            throw SiteException.NotFound("页码超出范围：$page / ${files.size}", siteId = SiteId.HITOMI)
        }
        val id = obj.id
        val fileObj = files[page - 1]
            ?: throw SiteException.ParseError("Hitomi 图页元数据无效", siteId = SiteId.HITOMI)
        val hash = fileObj.hash
        return GalleryPage(
            index = page,
            pageUrl = "${descriptor.baseUrl}/reader/$id.html#$page",
            imageUrl = routing.imageUrl(hash),
            thumbUrl = routing.thumbUrl(hash),
            width = fileObj.width.takeIf { it > 0 },
            height = fileObj.height.takeIf { it > 0 },
        )
    }

    fun resolveFacetLink(parsed: ComicUrl): FeedRequest? {
        val segments = parsed.pathSegments
        if (segments.size == 1 && segments[0].startsWith("index-") && segments[0].endsWith(".html")) {
            val langStr = segments[0].removePrefix("index-").removeSuffix(".html").lowercase()
            return FeedRequest(siteId = SiteId.HITOMI, section = "latest", language = mapLanguage(langStr))
        }
        if (segments.size != 2 || !segments[1].endsWith(".html")) return null
        val dir = segments[0].lowercase()
        if (dir !in FACET_LINK_DIRS) return null
        val stem = segments[1].removeSuffix(".html")
        val dashIdx = stem.lastIndexOf('-')
        if (dashIdx <= 0 || dashIdx >= stem.lastIndex) return null
        val rawValue = stem.substring(0, dashIdx).trim()
        val langStr = stem.substring(dashIdx + 1).lowercase()
        if (rawValue.isEmpty()) return null
        val lang = mapLanguage(langStr)
        val normalized = rawValue.replace(' ', '_')
        return when (dir) {
            "artist" -> FeedRequest(
                siteId = SiteId.HITOMI,
                query = "artist:$normalized",
                scope = SearchScope.AUTHOR,
                language = lang,
            )
            "group" -> FeedRequest(
                siteId = SiteId.HITOMI,
                query = "group:$normalized",
                scope = SearchScope.AUTHOR,
                language = lang,
            )
            "character" -> FeedRequest(
                siteId = SiteId.HITOMI,
                query = "character:$normalized",
                scope = SearchScope.CHARACTER,
                language = lang,
            )
            "type" -> FeedRequest(
                siteId = SiteId.HITOMI,
                category = rawValue.lowercase(),
                language = lang,
            )
            "series" -> FeedRequest(
                siteId = SiteId.HITOMI,
                query = "series:$normalized",
                scope = SearchScope.TAG,
                language = lang,
            )
            else -> {
                val query = if (normalized.contains(':')) normalized else "tag:$normalized"
                FeedRequest(
                    siteId = SiteId.HITOMI,
                    query = query,
                    scope = SearchScope.TAG,
                    language = lang,
                )
            }
        }
    }

    private fun mapLanguage(raw: String): ComicLanguage = when (raw) {
        "chinese" -> ComicLanguage.CHINESE
        "japanese" -> ComicLanguage.JAPANESE
        else -> ComicLanguage.ALL
    }

    private companion object {
        private val FACET_SPECS = listOf(
            Triple("artists", "artist", "artist"),
            Triple("groups", "group", "group"),
            Triple("parodys", "parody", "series"),
            Triple("characters", "character", "character"),
            Triple("tags", "tag", "tag"),
        )
        private val GALLERY_INFO_REGEX = Regex("""^\s*var\s+galleryinfo\s*=\s*([\s\S]+?)\s*;?\s*$""")
        private val FACET_LINK_DIRS = setOf("tag", "artist", "group", "character", "series", "type")
    }
}

internal fun JsonElement.hitomiAsObjectOrNull(): JsonObject? = this as? JsonObject

internal fun JsonElement.hitomiAsArrayOrNull(): JsonArray? = this as? JsonArray

internal fun JsonObject.hitomiStringOrEmpty(key: String): String =
    (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull.orEmpty()

internal fun JsonObject.hitomiIntOrZero(key: String): Int {
    val prim = this[key] as? JsonPrimitive ?: return 0
    if (prim is JsonNull) return 0
    return prim.intOrNull ?: prim.contentOrNull?.toIntOrNull() ?: 0
}

