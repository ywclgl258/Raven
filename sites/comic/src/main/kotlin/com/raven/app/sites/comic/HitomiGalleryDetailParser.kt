package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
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

/** Builds [GalleryDetail] from a Hitomi `galleryinfo` JSON object. */
internal class HitomiGalleryDetailParser(
    private val descriptor: SiteDescriptor,
) {
    fun parseGallerySummary(
        obj: HitomiGalleryInfo,
        routing: HitomiSitePlugin.RoutingConfig,
    ): MediaItem = parseInternal(obj, routing, includePages = false, related = emptyList()).item

    fun parseGalleryDetail(
        obj: HitomiGalleryInfo,
        routing: HitomiSitePlugin.RoutingConfig,
        related: List<MediaItem> = emptyList(),
    ): GalleryDetail = parseInternal(obj, routing, includePages = true, related = related)

    private fun parseInternal(
        obj: HitomiGalleryInfo,
        routing: HitomiSitePlugin.RoutingConfig,
        includePages: Boolean,
        related: List<MediaItem>,
    ): GalleryDetail {
        val id = obj.id
        if (!DIGITS_ONLY_REGEX.matches(id)) {
            throw SiteException.ParseError("Hitomi 画廊编号无效：$id", siteId = SiteId.HITOMI)
        }
        val files = obj.files
            ?: throw SiteException.ParseError("Hitomi 未返回图页", siteId = SiteId.HITOMI)
        if (files.isEmpty()) {
            throw SiteException.ParseError("此条目没有漫画图页", siteId = SiteId.HITOMI)
        }

        val firstFile = files[0]
            ?: throw SiteException.ParseError("Hitomi 首页图元数据无效", siteId = SiteId.HITOMI)
        val firstHash = firstFile.hash
        val coverWidth = firstFile.width
        val coverHeight = firstFile.height
        val aspectRatio = if (coverWidth > 0 && coverHeight > 0) coverWidth.toFloat() / coverHeight.toFloat() else null

        val title = HtmlUrlCleaner.cleanText(obj.title)
        val japaneseTitle = HtmlUrlCleaner.cleanText(obj.japaneseTitle)
        val language = HtmlUrlCleaner.cleanText(obj.language)
        val type = HtmlUrlCleaner.cleanText(obj.type)
        val date = HtmlUrlCleaner.cleanText(obj.date)

        val pages = if (includePages) {
            nativePages(id, files, routing) ?: files.mapIndexed { idx, el ->
                val fileObj = el
                    ?: throw SiteException.ParseError("Hitomi 第 ${idx + 1} 页元数据无效", siteId = SiteId.HITOMI)
                val hash = fileObj.hash
                val pageNum = idx + 1
                GalleryPage(
                    index = pageNum,
                    pageUrl = "${descriptor.baseUrl}/reader/$id.html#$pageNum",
                    imageUrl = routing.imageUrl(hash),
                    thumbUrl = routing.thumbUrl(hash),
                    width = fileObj.width.takeIf { it > 0 },
                    height = fileObj.height.takeIf { it > 0 },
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

        for (facet in obj.facets) {
            val name = HtmlUrlCleaner.cleanText(facet.name)
            if (name.isEmpty()) continue
            val namespace = facet.namespace
            val facetQuery = "$namespace:${name.replace(' ', '_')}"
            val searchUrl = "${descriptor.baseUrl}/search.html?query=${HtmlUrlCleaner.encodeQueryParam(facetQuery)}"
            val tagRef = TagRef(slug = facetQuery, label = name, namespace = namespace, url = searchUrl)
            tags.add(tagRef)
            when (namespace) {
                "artist", "group" -> authors.add(AuthorRef(id = name, name = name, role = namespace, url = searchUrl))
                "character" -> characters.add(tagRef)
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
            coverUrl = pages.firstOrNull()?.thumbUrl ?: routing.thumbUrl(firstHash),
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

    internal fun nativePages(
        id: String,
        files: List<HitomiFile?>,
        routing: HitomiSitePlugin.RoutingConfig,
    ): List<GalleryPage>? = RustParsers.request(331, {
        text(routing.prefix)
        int(routing.defaultServer)
        int(routing.overrides.size)
        routing.overrides.forEach { (slot, server) ->
            int(slot)
            int(server)
        }
        int(files.size)
        files.forEach { file ->
            text(file?.hash.orEmpty())
            int(file?.width ?: 0)
            int(file?.height ?: 0)
        }
    }) {
        val size = count(4 * Int.SIZE_BYTES)
        require(size == files.size)
        List(size) { index ->
            GalleryPage(
                index = index + 1,
                pageUrl = "${descriptor.baseUrl}/reader/$id.html#${index + 1}",
                imageUrl = text(),
                thumbUrl = text(),
                width = int().takeIf { it > 0 },
                height = int().takeIf { it > 0 },
            )
        }
    }

    private companion object {
        private val DIGITS_ONLY_REGEX = Regex("""^\d+$""")
    }
}
