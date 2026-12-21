package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.publicMediaUrl

internal data class VideoListingPage(
    val items: List<MediaItem>,
    val page: Int?,
    val lastPage: Int?,
    val heading: String?,
)

/**
 * The Rust parser extracts the public listing from the original HTML. Keep mirror
 * canonicalization, URL allowlists and Android model construction with the plugin.
 */
internal enum class PublicVideoListing(private val operation: Int, private val site: SiteId) {
    Hanime(150, SiteId.HANIME1),
    Missav(151, SiteId.MISSAV),
    R34v(152, SiteId.R34V),
    Pornhub(153, SiteId.PORNHUB),
    ;

    fun parse(html: String, baseUrl: String, mirrors: List<String> = emptyList()): VideoListingPage? =
        RustParsers.parseText(operation, html) {
            val current = int().takeIf { it >= 0 }
            val lastPage = int().takeIf { it >= 0 }
            val heading = text().ifBlank { null }
            val items = readCards(this, baseUrl, mirrors)
            VideoListingPage(items, current, lastPage, heading)
        }?.takeIf { it.items.isNotEmpty() }

    fun readCards(frame: RustParsers.Frame, baseUrl: String, mirrors: List<String> = emptyList()): List<MediaItem> {
        val base = baseUrl.trimEnd('/')
        return buildList<MediaItem> {
            while (frame.hasRemaining()) frame.readItem(base, mirrors)?.let { add(it) }
        }.distinctBy(MediaItem::id)
    }

    private fun RustParsers.Frame.readItem(base: String, mirrors: List<String>): MediaItem? {
        val key = text()
        val title = text()
        val thumbnail = text()
        val preview = text()
        val date = text()
        val authorName = text()
        val authorLink = text()
        val badge = text()
        val ratingLabel = text()
        val seconds = int().takeIf { it > 0 }
        val views = long().takeIf { it >= 0 }
        val rating = Float.fromBits(int()).takeIf { it in 0f..5f }
        val quality = int()
        val (id, url) = when (this@PublicVideoListing) {
            Hanime -> key to "$base/watch?v=$key"
            Missav -> {
                val canonical = MissavRoutes.canonicalVideoUrl(key, mirrors = mirrors) ?: return null
                canonical.substringAfterLast('/') to canonical
            }
            R34v -> {
                val absolute = VideoSiteSupport.resolveAbsolute(base, key)
                val id = R34vModels.videoIdRegex.find(absolute)?.groupValues?.get(1) ?: return null
                id to absolute
            }
            Pornhub -> key to "$base/view_video.php?viewkey=$key"
        }
        if (id.isBlank()) return null
        val author = when {
            authorName.isBlank() -> null
            this@PublicVideoListing == Hanime -> AuthorRef(
                id = authorName, name = authorName, role = "brand",
                url = "$base/search?brands%5B%5D=${HtmlUrlCleaner.encodeQueryParam(authorName)}",
            )
            this@PublicVideoListing == Pornhub -> PornhubCardParsers.cardAuthor(authorName, authorLink, base)
            else -> null
        }
        val cover = if (this@PublicVideoListing == Hanime) {
            HanimeSitePlugin.DESCRIPTOR.publicMediaUrl(base, thumbnail).orEmpty()
        } else {
            VideoSiteSupport.resolveAbsolute(base, thumbnail)
        }
        val tags = if (this@PublicVideoListing == R34v && badge.isNotBlank()) {
            listOf(TagRef(slug = badge.lowercase(), label = badge))
        } else {
            emptyList()
        }
        return MediaItem(
            siteId = site, id = id, url = url, kind = MediaKind.VIDEO, title = title.ifBlank { "Video $id" },
            coverUrl = cover, durationSeconds = seconds, views = views, rating = rating,
            dateLabel = VideoSiteSupport.extractDateLabel(date), author = author, tags = tags,
            previewUrl = VideoSiteSupport.resolveAbsolute(base, preview).ifBlank { null },
            extra = buildMap {
                if (quality > 0) put("filter.标注画质", "${quality}p")
                if (badge.isNotBlank()) putVideoBadge(badge)
                if (ratingLabel.isNotBlank()) put("ratingLabel", ratingLabel)
            },
        )
    }
}
