package com.raven.app.sites.comic

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HtmlUrlCleaner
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
    listing: NhentaiListing,
    page: Int,
    cdn: NhentaiSitePlugin.NhentaiCdn,
    heading: String,
): FeedPage {
    val items = listing.cards.mapNotNull { parseCardOrNull(it, cdn) }
    if (items.isEmpty() && listing.rawCount > 0) {
        throw SiteException.ParseError("nhentai 画廊项解析全部失败", siteId = SiteId.NHENTAI)
    }
    val hasMore = page < listing.totalPages && items.isNotEmpty()
    return FeedPage(
        items = items,
        nextPage = if (hasMore) page + 1 else null,
        hasMore = hasMore,
        totalPages = listing.totalPages,
        title = heading,
    )
}

internal fun NhentaiSitePlugin.parseCardOrNull(card: NhentaiCard, cdn: NhentaiSitePlugin.NhentaiCdn): MediaItem? =
    try {
        parseMediaItem(card, cdn)
    } catch (_: SiteException.ParseError) {
        RavenLog.d("Nhentai", "Skipped a gallery card with invalid metadata")
        null
    }

internal fun NhentaiSitePlugin.parseMediaItem(card: NhentaiCard, cdn: NhentaiSitePlugin.NhentaiCdn): MediaItem {
    val id = card.id
    val mediaId = card.mediaId
    if (!NhentaiSitePlugin.DIGITS_ONLY_REGEX.matches(id) || !NhentaiSitePlugin.DIGITS_ONLY_REGEX.matches(mediaId)) {
        throw SiteException.ParseError("nhentai 画廊信息无效（id=$id, media_id=$mediaId）", siteId = SiteId.NHENTAI)
    }
    val title = HtmlUrlCleaner.cleanText(card.title)
    if (title.isBlank()) {
        throw SiteException.ParseError("nhentai 画廊缺少标题（id=$id）", siteId = SiteId.NHENTAI)
    }
    return MediaItem(
        siteId = SiteId.NHENTAI,
        id = id,
        url = "${descriptor.baseUrl}/g/$id/",
        kind = MediaKind.COMIC,
        title = title,
        coverUrl = buildValidatedMediaUrl(cdn.thumbs.first(), card.thumbnail, mediaId),
        coverAspectRatio = if (card.width > 0 && card.height > 0) card.width.toFloat() / card.height.toFloat() else null,
        pageCount = card.pageCount.takeIf { it > 0 },
        likes = card.favorites,
        dateLabel = card.uploadDate.takeIf { it > 0L }?.let { formatEpochSecondsDate(it) },
        extra = buildMap {
            if (card.japanese.isNotBlank()) put("japaneseTitle", HtmlUrlCleaner.cleanText(card.japanese))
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
