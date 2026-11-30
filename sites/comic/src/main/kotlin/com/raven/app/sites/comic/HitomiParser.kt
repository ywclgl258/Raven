package com.raven.app.sites.comic

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.HtmlUrlCleaner
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Pure JSON & URL parsers for [HitomiSitePlugin] (`galleries/<id>.js` metadata, page extraction,
 * related gallery ID extraction, and facet link resolution).
 */
internal class HitomiParser(
    private val descriptor: SiteDescriptor,
    private val json: Json,
) {

    fun parseGalleryInfoScript(script: String, expectedId: String): JsonObject {
        val match = GALLERY_INFO_REGEX.matchEntire(script)
            ?: throw SiteException.ParseError("Hitomi 画廊信息格式已变化", siteId = SiteId.HITOMI)
        val rawJson = match.groupValues[1].trim().removeSuffix(";")
        val obj = try {
            json.parseToJsonElement(rawJson) as? JsonObject
        } catch (e: Exception) {
            throw SiteException.ParseError("Hitomi 画廊 JSON 解析失败：${e.message}", siteId = SiteId.HITOMI, cause = e)
        } ?: throw SiteException.ParseError("Hitomi 画廊信息非 JSON 对象", siteId = SiteId.HITOMI)

        if (obj.stringOrEmpty("id") != expectedId) {
            throw SiteException.ParseError("Hitomi 返回的画廊编号不一致", siteId = SiteId.HITOMI)
        }
        val blocked = (obj["blocked"] as? JsonPrimitive)?.booleanOrNull == true ||
            (obj["blocked"] as? JsonPrimitive)?.intOrNull == 1 ||
            obj.stringOrEmpty("blocked").equals("true", ignoreCase = true) ||
            obj.stringOrEmpty("blocked") == "1"
        if (blocked) {
            throw SiteException.Forbidden(message = "原站不允许访问此画廊", siteId = SiteId.HITOMI)
        }
        return obj
    }

    fun extractRelatedIds(obj: JsonObject, selfId: String, limit: Int = 6): List<Int> =
        obj["related"]?.asArrayOrNull().orEmpty()
            .mapNotNull { el ->
                val prim = el as? JsonPrimitive ?: return@mapNotNull null
                if (prim is JsonNull) return@mapNotNull null
                (prim.intOrNull ?: prim.contentOrNull?.toIntOrNull())?.takeIf { it > 0 && it.toString() != selfId }
            }
            .distinct()
            .take(limit)

    fun parseGalleryDetail(
        obj: JsonObject,
        routing: HitomiSitePlugin.RoutingConfig,
        related: List<MediaItem> = emptyList(),
    ): GalleryDetail {
        val id = obj.stringOrEmpty("id")
        if (!DIGITS_ONLY_REGEX.matches(id)) {
            throw SiteException.ParseError("Hitomi 画廊编号无效：$id", siteId = SiteId.HITOMI)
        }
        val files = obj["files"]?.asArrayOrNull()
            ?: throw SiteException.ParseError("Hitomi 未返回图页", siteId = SiteId.HITOMI)
        if (files.isEmpty()) {
            throw SiteException.ParseError("此条目没有漫画图页", siteId = SiteId.HITOMI)
        }

        val firstFile = files[0].asObjectOrNull()
            ?: throw SiteException.ParseError("Hitomi 首页图元数据无效", siteId = SiteId.HITOMI)
        val firstHash = firstFile.stringOrEmpty("hash")
        val coverWidth = firstFile.intOrZero("width")
        val coverHeight = firstFile.intOrZero("height")
        val aspectRatio = if (coverWidth > 0 && coverHeight > 0) coverWidth.toFloat() / coverHeight.toFloat() else null

        val title = HtmlUrlCleaner.cleanText(
            obj.stringOrEmpty("title").ifBlank { obj.stringOrEmpty("japanese_title") },
        )
        val japaneseTitle = HtmlUrlCleaner.cleanText(obj.stringOrEmpty("japanese_title"))
        val language = HtmlUrlCleaner.cleanText(
            obj.stringOrEmpty("language_localname").ifBlank { obj.stringOrEmpty("language") },
        )
        val type = HtmlUrlCleaner.cleanText(obj.stringOrEmpty("type"))
        val date = HtmlUrlCleaner.cleanText(obj.stringOrEmpty("date"))

        val pages = files.mapIndexed { idx, el ->
            val fileObj = el.asObjectOrNull()
                ?: throw SiteException.ParseError("Hitomi 第 ${idx + 1} 页元数据无效", siteId = SiteId.HITOMI)
            val hash = fileObj.stringOrEmpty("hash")
            val pageNum = idx + 1
            GalleryPage(
                index = pageNum,
                pageUrl = "${descriptor.baseUrl}/reader/$id.html#$pageNum",
                imageUrl = routing.imageUrl(hash),
                thumbUrl = routing.thumbUrl(hash),
                width = fileObj.intOrZero("width").takeIf { it > 0 },
                height = fileObj.intOrZero("height").takeIf { it > 0 },
            )
        }

        val tags = mutableListOf<TagRef>()
        val authors = mutableListOf<AuthorRef>()
        val characters = mutableListOf<TagRef>()
        val categories = if (type.isNotEmpty()) {
            listOf(
                TagRef(
                    slug = type.lowercase(),
                    label = HitomiSitePlugin.CATEGORIES[type.lowercase()] ?: type,
                    namespace = "type",
                ),
            )
        } else {
            emptyList()
        }

        val facetSpecs = listOf(
            Triple("artists", "artist", "artist"),
            Triple("groups", "group", "group"),
            Triple("parodys", "parody", "series"),
            Triple("characters", "character", "character"),
            Triple("tags", "tag", "tag"),
        )
        for ((arrayKey, propKey, defaultField) in facetSpecs) {
            obj[arrayKey]?.asArrayOrNull()?.forEach { raw ->
                val itemObj = raw.asObjectOrNull() ?: return@forEach
                val name = HtmlUrlCleaner.cleanText(itemObj.stringOrEmpty(propKey))
                if (name.isEmpty()) return@forEach
                val namespace = when {
                    arrayKey == "tags" && itemObj.stringOrEmpty("female") == "1" -> "female"
                    arrayKey == "tags" && itemObj.stringOrEmpty("male") == "1" -> "male"
                    else -> defaultField
                }
                val facetQuery = "$namespace:${name.replace(' ', '_')}"
                val searchUrl = ComicUrl.requireParse(descriptor.baseUrl, SiteId.HITOMI)
                    .addPathSegment("search.html")
                    .addQueryParameter("query", facetQuery)
                    .toString()

                val tagRef = TagRef(slug = facetQuery, label = name, namespace = namespace, url = searchUrl)
                tags.add(tagRef)
                when (arrayKey) {
                    "artists" -> authors.add(AuthorRef(id = name, name = name, role = "artist", url = searchUrl))
                    "groups" -> authors.add(AuthorRef(id = name, name = name, role = "group", url = searchUrl))
                    "characters" -> characters.add(tagRef)
                }
            }
        }

        val description = buildList {
            if (japaneseTitle.isNotEmpty() && japaneseTitle != title) add(japaneseTitle)
            val meta = listOf(type, date).filter { it.isNotEmpty() }.joinToString(" · ")
            if (meta.isNotEmpty()) add(meta)
        }.joinToString("\n")

        val item = MediaItem(
            siteId = SiteId.HITOMI,
            id = id,
            url = "${descriptor.baseUrl}/galleries/$id.html",
            kind = MediaKind.COMIC,
            title = title.ifBlank { "Gallery $id" },
            coverUrl = routing.thumbUrl(firstHash),
            coverAspectRatio = aspectRatio,
            pageCount = pages.size,
            dateLabel = date.ifBlank { null },
            author = authors.firstOrNull(),
            tags = tags,
            language = language.ifBlank { null },
            extra = buildMap {
                if (type.isNotEmpty()) put("type", type)
                if (japaneseTitle.isNotEmpty()) put("japaneseTitle", japaneseTitle)
            },
        )

        return GalleryDetail(
            item = item,
            description = description,
            pageCount = pages.size,
            pages = pages,
            tags = tags,
            authors = authors,
            characters = characters,
            categories = categories,
            related = related,
        )
    }

    fun parsePageImage(obj: JsonObject, page: Int, routing: HitomiSitePlugin.RoutingConfig): GalleryPage {
        val files = obj["files"]?.asArrayOrNull()
            ?: throw SiteException.ParseError("Hitomi 未返回图页", siteId = SiteId.HITOMI)
        if (page !in 1..files.size) {
            throw SiteException.NotFound("页码超出范围：$page / ${files.size}", siteId = SiteId.HITOMI)
        }
        val id = obj.stringOrEmpty("id")
        val fileObj = files[page - 1].asObjectOrNull()
            ?: throw SiteException.ParseError("Hitomi 图页元数据无效", siteId = SiteId.HITOMI)
        val hash = fileObj.stringOrEmpty("hash")
        return GalleryPage(
            index = page,
            pageUrl = "${descriptor.baseUrl}/reader/$id.html#$page",
            imageUrl = routing.imageUrl(hash),
            thumbUrl = routing.thumbUrl(hash),
            width = fileObj.intOrZero("width").takeIf { it > 0 },
            height = fileObj.intOrZero("height").takeIf { it > 0 },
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

    private fun JsonElement.asObjectOrNull(): JsonObject? = this as? JsonObject
    private fun JsonElement.asArrayOrNull(): JsonArray? = this as? JsonArray
    private fun JsonObject.stringOrEmpty(key: String): String =
        (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull.orEmpty()

    private fun JsonObject.intOrZero(key: String): Int {
        val prim = this[key] as? JsonPrimitive ?: return 0
        if (prim is JsonNull) return 0
        return prim.intOrNull ?: prim.contentOrNull?.toIntOrNull() ?: 0
    }

    private companion object {
        private val DIGITS_ONLY_REGEX = Regex("""^\d+$""")
        private val GALLERY_INFO_REGEX = Regex("""^\s*var\s+galleryinfo\s*=\s*([\s\S]+?)\s*;?\s*$""")
        private val FACET_LINK_DIRS = setOf("tag", "artist", "group", "character", "series", "type")
    }
}
