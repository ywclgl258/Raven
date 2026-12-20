package com.raven.app.sites.comic

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.HtmlUrlCleaner
import kotlinx.serialization.json.JsonObject

/** Builds [GalleryDetail] from a Hitomi `galleryinfo` JSON object. */
internal class HitomiGalleryDetailParser(
    private val descriptor: SiteDescriptor,
) {
    fun parseGallerySummary(
        obj: JsonObject,
        routing: HitomiSitePlugin.RoutingConfig,
    ): MediaItem = parseInternal(obj, routing, includePages = false, related = emptyList()).item

    fun parseGalleryDetail(
        obj: JsonObject,
        routing: HitomiSitePlugin.RoutingConfig,
        related: List<MediaItem> = emptyList(),
    ): GalleryDetail = parseInternal(obj, routing, includePages = true, related = related)

    private fun parseInternal(
        obj: JsonObject,
        routing: HitomiSitePlugin.RoutingConfig,
        includePages: Boolean,
        related: List<MediaItem>,
    ): GalleryDetail {
        val id = obj.hitomiStringOrEmpty("id")
        if (!DIGITS_ONLY_REGEX.matches(id)) {
            throw SiteException.ParseError("Hitomi 画廊编号无效：$id", siteId = SiteId.HITOMI)
        }
        val files = obj["files"]?.hitomiAsArrayOrNull()
            ?: throw SiteException.ParseError("Hitomi 未返回图页", siteId = SiteId.HITOMI)
        if (files.isEmpty()) {
            throw SiteException.ParseError("此条目没有漫画图页", siteId = SiteId.HITOMI)
        }

        val firstFile = files[0].hitomiAsObjectOrNull()
            ?: throw SiteException.ParseError("Hitomi 首页图元数据无效", siteId = SiteId.HITOMI)
        val firstHash = firstFile.hitomiStringOrEmpty("hash")
        val coverWidth = firstFile.hitomiIntOrZero("width")
        val coverHeight = firstFile.hitomiIntOrZero("height")
        val aspectRatio = if (coverWidth > 0 && coverHeight > 0) coverWidth.toFloat() / coverHeight.toFloat() else null

        val title = HtmlUrlCleaner.cleanText(
            obj.hitomiStringOrEmpty("title").ifBlank { obj.hitomiStringOrEmpty("japanese_title") },
        )
        val japaneseTitle = HtmlUrlCleaner.cleanText(obj.hitomiStringOrEmpty("japanese_title"))
        val language = HtmlUrlCleaner.cleanText(
            obj.hitomiStringOrEmpty("language_localname").ifBlank { obj.hitomiStringOrEmpty("language") },
        )
        val type = HtmlUrlCleaner.cleanText(obj.hitomiStringOrEmpty("type"))
        val date = HtmlUrlCleaner.cleanText(obj.hitomiStringOrEmpty("date"))

        val pages = if (includePages) {
            files.mapIndexed { idx, el ->
                val fileObj = el.hitomiAsObjectOrNull()
                    ?: throw SiteException.ParseError("Hitomi 第 ${idx + 1} 页元数据无效", siteId = SiteId.HITOMI)
                val hash = fileObj.hitomiStringOrEmpty("hash")
                val pageNum = idx + 1
                GalleryPage(
                    index = pageNum,
                    pageUrl = "${descriptor.baseUrl}/reader/$id.html#$pageNum",
                    imageUrl = routing.imageUrl(hash),
                    thumbUrl = routing.thumbUrl(hash),
                    width = fileObj.hitomiIntOrZero("width").takeIf { it > 0 },
                    height = fileObj.hitomiIntOrZero("height").takeIf { it > 0 },
                )
            }
        } else {
            emptyList()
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

        for ((arrayKey, propKey, defaultField) in FACET_SPECS) {
            obj[arrayKey]?.hitomiAsArrayOrNull()?.forEach { raw ->
                val itemObj = raw.hitomiAsObjectOrNull() ?: return@forEach
                val name = HtmlUrlCleaner.cleanText(itemObj.hitomiStringOrEmpty(propKey))
                if (name.isEmpty()) return@forEach
                val namespace = when {
                    arrayKey == "tags" && itemObj.hitomiStringOrEmpty("female") == "1" -> "female"
                    arrayKey == "tags" && itemObj.hitomiStringOrEmpty("male") == "1" -> "male"
                    else -> defaultField
                }
                val facetQuery = "$namespace:${name.replace(' ', '_')}"
                val searchUrl = "${descriptor.baseUrl}/search.html?query=${HtmlUrlCleaner.encodeQueryParam(facetQuery)}"

                val tagRef = TagRef(slug = facetQuery, label = name, namespace = namespace, url = searchUrl)
                tags.add(tagRef)
                when (arrayKey) {
                    "artists" -> authors.add(AuthorRef(id = name, name = name, role = "artist", url = searchUrl))
                    "groups" -> authors.add(AuthorRef(id = name, name = name, role = "group", url = searchUrl))
                    "characters" -> characters.add(tagRef)
                }
            }
        }

        val description = if (includePages) {
            buildList {
                if (japaneseTitle.isNotEmpty() && japaneseTitle != title) add(japaneseTitle)
                val meta = listOf(type, date).filter { it.isNotEmpty() }.joinToString(" · ")
                if (meta.isNotEmpty()) add(meta)
            }.joinToString("\n")
        } else {
            ""
        }

        val totalFiles = files.size
        val item = MediaItem(
            siteId = SiteId.HITOMI,
            id = id,
            url = "${descriptor.baseUrl}/galleries/$id.html",
            kind = MediaKind.COMIC,
            title = title.ifBlank { "Gallery $id" },
            coverUrl = routing.thumbUrl(firstHash),
            coverAspectRatio = aspectRatio,
            pageCount = totalFiles,
            dateLabel = date.ifBlank { null },
            author = authors.firstOrNull(),
            tags = tags,
            language = language.ifBlank { null },
            extra = buildMap {
                if (type.isNotEmpty()) put("type", type)
                categories.firstOrNull()?.let { put("category", it.label) }
                if (japaneseTitle.isNotEmpty()) put("japaneseTitle", japaneseTitle)
            },
        )

        return GalleryDetail(
            item = item,
            description = description,
            pageCount = totalFiles,
            pages = pages,
            tags = tags,
            authors = authors,
            characters = characters,
            categories = categories,
            related = related,
        )
    }

    private companion object {
        private val DIGITS_ONLY_REGEX = Regex("""^\d+$""")
        private val FACET_SPECS = listOf(
            Triple("artists", "artist", "artist"),
            Triple("groups", "group", "group"),
            Triple("parodys", "parody", "series"),
            Triple("characters", "character", "character"),
            Triple("tags", "tag", "tag"),
        )
    }
}
