package com.raven.app.sites.comic

import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HtmlUrlCleaner
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

// -------------------------------------------------------------------------
// Parsing Helpers
// -------------------------------------------------------------------------

internal fun NhentaiSitePlugin.parseCdn(obj: JsonObject): NhentaiSitePlugin.NhentaiCdn {
    fun validatedHosts(key: String): List<String> {
        val arr = obj[key]?.asArrayOrNull()
            ?: throw SiteException.ParseError("nhentai 未返回 $key 字段", siteId = SiteId.NHENTAI)
        val hosts = arr.mapNotNull { el ->
            val raw = el.stringOrNull()?.trim()?.trimEnd('/') ?: return@mapNotNull null
            val parsed = ComicUrl.parseStrictHttps(raw) ?: return@mapNotNull null
            val validHost = NhentaiSitePlugin.ALLOWED_CDN_HOST_REGEX.matches(parsed.host)
            val validPath = parsed.encodedPath == "/"
            if (validHost && validPath) raw else null
        }
        if (hosts.isEmpty()) {
            throw SiteException.ParseError("nhentai 未返回有效图片服务器（$key）", siteId = SiteId.NHENTAI)
        }
        return hosts
    }
    return NhentaiSitePlugin.NhentaiCdn(
        images = validatedHosts("image_servers"),
        thumbs = validatedHosts("thumb_servers"),
    )
}

internal fun NhentaiSitePlugin.parseFeed(
    element: JsonElement,
    page: Int,
    cdn: NhentaiSitePlugin.NhentaiCdn,
    heading: String,
): FeedPage {
    val itemsArray: JsonArray
    val totalPages: Int
    if (element is JsonArray) {
        itemsArray = element
        totalPages = 1
    } else {
        val obj = element.asObjectOrThrow("nhentai 列表响应格式无效")
        itemsArray = obj["result"]?.asArrayOrNull()
            ?: throw SiteException.ParseError("nhentai 未返回画廊列表", siteId = SiteId.NHENTAI)
        totalPages = (obj.intOrZero("num_pages")).coerceAtLeast(1)
    }
    val items = itemsArray.mapNotNull { el ->
        (el as? JsonObject)?.let { obj -> runCatching { parseMediaItem(obj, cdn) }.getOrNull() }
    }
    if (items.isEmpty() && itemsArray.isNotEmpty()) {
        throw SiteException.ParseError("nhentai 画廊项解析全部失败", siteId = SiteId.NHENTAI)
    }
    val hasMore = page < totalPages && items.isNotEmpty()
    return FeedPage(
        items = items,
        nextPage = if (hasMore) page + 1 else null,
        hasMore = hasMore,
        totalPages = totalPages,
        title = heading,
    )
}

internal fun NhentaiSitePlugin.parseMediaItem(obj: JsonObject, cdn: NhentaiSitePlugin.NhentaiCdn): MediaItem {
    val id = obj.stringOrEmpty("id")
    val mediaId = obj.stringOrEmpty("media_id")
    if (!NhentaiSitePlugin.DIGITS_ONLY_REGEX.matches(id) || !NhentaiSitePlugin.DIGITS_ONLY_REGEX.matches(mediaId)) {
        throw SiteException.ParseError("nhentai 画廊信息无效（id=$id, media_id=$mediaId）", siteId = SiteId.NHENTAI)
    }
    val titleObj = obj["title"]?.asObjectOrNull()
    val title = HtmlUrlCleaner.cleanText(
        obj.stringOrEmpty("english_title")
            .ifBlank { titleObj?.stringOrEmpty("english").orEmpty() }
            .ifBlank { obj.stringOrEmpty("japanese_title") }
            .ifBlank { titleObj?.stringOrEmpty("japanese").orEmpty() }
            .ifBlank { titleObj?.stringOrEmpty("pretty").orEmpty() },
    )
    if (title.isBlank()) {
        throw SiteException.ParseError("nhentai 画廊缺少标题（id=$id）", siteId = SiteId.NHENTAI)
    }

    val thumbEl = obj["thumbnail"]
    val thumbObj = thumbEl?.asObjectOrNull()
    val thumbPath = when {
        thumbObj != null -> thumbObj.stringOrEmpty("path")
        thumbEl != null -> thumbEl.stringOrNull().orEmpty()
        else -> ""
    }
    val thumbUrl = buildValidatedMediaUrl(cdn.thumbs.first(), thumbPath, mediaId)
    val thumbWidth = obj.intOrZero("thumbnail_width").takeIf { it > 0 }
        ?: thumbObj?.intOrZero("width")?.takeIf { it > 0 }
        ?: 0
    val thumbHeight = obj.intOrZero("thumbnail_height").takeIf { it > 0 }
        ?: thumbObj?.intOrZero("height")?.takeIf { it > 0 }
        ?: 0
    val aspectRatio = if (thumbWidth > 0 && thumbHeight > 0) thumbWidth.toFloat() / thumbHeight.toFloat() else null

    val numPages = obj.intOrZero("num_pages").takeIf { it > 0 }
    val numFavorites = obj.longOrNull("num_favorites")
    val uploadDate = obj.longOrNull("upload_date")?.takeIf { it > 0L }?.let { formatEpochSecondsDate(it) }

    return MediaItem(
        siteId = SiteId.NHENTAI,
        id = id,
        url = "${descriptor.baseUrl}/g/$id/",
        kind = MediaKind.COMIC,
        title = title,
        coverUrl = thumbUrl,
        coverAspectRatio = aspectRatio,
        pageCount = numPages,
        likes = numFavorites,
        dateLabel = uploadDate,
        extra = buildMap {
            val japanese = obj.stringOrEmpty("japanese_title").ifBlank { titleObj?.stringOrEmpty("japanese").orEmpty() }
            if (japanese.isNotBlank()) put("japaneseTitle", HtmlUrlCleaner.cleanText(japanese))
        },
    )
}

internal fun NhentaiSitePlugin.buildValidatedMediaUrl(host: String, rawPath: String, mediaId: String): String {
    val cleaned = HtmlUrlCleaner.deduplicateImageExtension(rawPath.trim().trimStart('/'))
    val match = NhentaiSitePlugin.GALLERY_SUBPATH_REGEX.matchEntire(cleaned)
    if (match == null || match.groupValues[1] != mediaId) {
        throw SiteException.ParseError("nhentai 图片地址无效：$rawPath", siteId = SiteId.NHENTAI)
    }
    return "${host.trimEnd('/')}/$cleaned"
}

private val NHENTAI_UTC_DATE_FORMAT: ThreadLocal<java.text.SimpleDateFormat> = ThreadLocal.withInitial {
    java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).apply {
        timeZone = java.util.TimeZone.getTimeZone("UTC")
    }
}

internal fun NhentaiSitePlugin.formatEpochSecondsDate(epochSeconds: Long): String =
    requireNotNull(NHENTAI_UTC_DATE_FORMAT.get()).format(java.util.Date(epochSeconds * 1000L))
