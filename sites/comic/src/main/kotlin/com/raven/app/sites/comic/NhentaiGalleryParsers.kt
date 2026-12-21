package com.raven.app.sites.comic

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.HtmlUrlCleaner

internal fun NhentaiSitePlugin.parseGalleryDetail(
    obj: NhentaiGallery,
    cdn: NhentaiSitePlugin.NhentaiCdn,
): GalleryDetail {
    val baseItem = parseMediaItem(obj.card, cdn)
    val mediaId = obj.card.mediaId
    val pagesArray = obj.pages
        ?: throw SiteException.ParseError("nhentai 未返回图页", siteId = SiteId.NHENTAI)
    val expectedNumPages = obj.card.pageCount
    if (pagesArray.isEmpty() || (expectedNumPages > 0 && pagesArray.size != expectedNumPages)) {
        throw SiteException.ParseError("nhentai 图页数量不完整，请重试", siteId = SiteId.NHENTAI)
    }

    val galleryPages = pagesArray.mapIndexed { idx, el ->
        val pageObj = el ?: throw SiteException.ParseError("nhentai 图页数据无效", siteId = SiteId.NHENTAI)
        val number = pageObj.number
        val expected = idx + 1
        if (number != expected) {
            throw SiteException.ParseError("原站页码顺序已变化，请刷新画廊", siteId = SiteId.NHENTAI)
        }
        val server = cdn.images[idx % cdn.images.size]
        val imageUrl = buildValidatedMediaUrl(server, pageObj.path, mediaId)
        val width = pageObj.width.takeIf { it > 0 }
        val height = pageObj.height.takeIf { it > 0 }
        GalleryPage(
            index = expected,
            pageUrl = "${baseItem.url}$expected/",
            imageUrl = imageUrl,
            width = width,
            height = height,
        )
    }

    val tags = mutableListOf<TagRef>()
    val authors = mutableListOf<AuthorRef>()
    val characters = mutableListOf<TagRef>()
    val categories = mutableListOf<TagRef>()
    val languages = mutableListOf<String>()

    obj.tags.forEach { tag ->
        val type = tag.type
        val name = tag.name
        val count = tag.count.takeIf { it > 0 }
        val searchQuery = "$type:\"${name.replace("\"", "")}\""
        val searchUrl = "${descriptor.baseUrl}/search?q=${HtmlUrlCleaner.encodeQueryParam(searchQuery)}"

        val tagRef = TagRef(
            slug = searchQuery,
            label = name,
            namespace = type,
            url = searchUrl,
            count = count,
        )
        tags.add(tagRef)
        when (type) {
            "language" -> if (name != "translated") languages.add(name)
            "artist", "group" -> {
                if (authors.none { it.id == name && it.role == type }) {
                    authors.add(AuthorRef(id = name, name = name, role = type, url = searchUrl))
                }
            }
            "character" -> characters.add(tagRef)
            "category" -> categories.add(tagRef)
        }
    }

    val japaneseTitle = baseItem.extra["japaneseTitle"].orEmpty()
    val favorites = obj.card.favorites
    val languageLabel = languages.joinToString(" / ").ifBlank { null }
    val description = buildList {
        if (japaneseTitle.isNotEmpty() && japaneseTitle != baseItem.title) add(japaneseTitle)
        if (favorites != null) add("$favorites 人收藏")
    }.joinToString("\n")

    val enrichedItem = baseItem.copy(
        language = languageLabel,
        author = authors.firstOrNull(),
        tags = tags,
        likes = favorites ?: baseItem.likes,
    )

    return GalleryDetail(
        item = enrichedItem,
        description = description,
        pageCount = galleryPages.size,
        pages = galleryPages,
        tags = tags,
        authors = authors,
        characters = characters,
        categories = categories,
    )
}

internal fun NhentaiSitePlugin.parsePageImage(
    obj: NhentaiGallery,
    page: Int,
    cdn: NhentaiSitePlugin.NhentaiCdn,
    cdnOffset: Int = 0,
): GalleryPage {
    val pagesArray = obj.pages
        ?: throw SiteException.ParseError("nhentai 未返回图页", siteId = SiteId.NHENTAI)
    if (page !in 1..pagesArray.size) {
        throw SiteException.NotFound("页码超出范围：$page / ${pagesArray.size}", siteId = SiteId.NHENTAI)
    }
    val pageObj = pagesArray[page - 1] ?: throw SiteException.ParseError("nhentai 图页数据无效", siteId = SiteId.NHENTAI)
    if (pageObj.number != page) {
        throw SiteException.ParseError("原站页码顺序已变化，请刷新画廊", siteId = SiteId.NHENTAI)
    }
    val id = obj.card.id
    val mediaId = obj.card.mediaId
    val server = cdn.images[((page - 1) + cdnOffset.coerceAtLeast(0)) % cdn.images.size]
    val imageUrl = buildValidatedMediaUrl(server, pageObj.path, mediaId)
    val thumbPath = pageObj.thumbnail
    val thumbUrl = if (thumbPath.isNotBlank()) {
        runCatching { buildValidatedMediaUrl(cdn.thumbs.first(), thumbPath, mediaId) }.getOrNull()
    } else {
        null
    }
    val width = pageObj.width.takeIf { it > 0 }
    val height = pageObj.height.takeIf { it > 0 }
    val basePageUrl = "${descriptor.baseUrl}/g/$id/$page/"
    val resolvedPageUrl = if (cdnOffset > 0) "$basePageUrl?cdn=$cdnOffset" else basePageUrl
    return GalleryPage(
        index = page,
        pageUrl = resolvedPageUrl,
        imageUrl = imageUrl,
        thumbUrl = thumbUrl,
        width = width,
        height = height,
    )
}
