package com.raven.app.sites.video

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.pageUriOrNull
import com.raven.app.core.sitespi.positionalCommentId
import com.raven.app.core.sitespi.publicMediaUrl
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

private val genreParamRegex = Regex("[?&]genre=([^&#]+)")
private const val COUNT = """\s*(?:\p{Nd}+|\p{Nd}{1,3}(?:[,，]\p{Nd}{3})+)\s*"""
private val trailingCount = Regex("""(?:\($COUNT\)|（$COUNT）)$""")

internal class HanimeDetailSections(private val doc: Document, private val baseUrl: String) {
    fun tags(): List<TagRef> = doc.select("div.single-video-tag > a")
        .map(::tagName)
        .filter { it.isNotBlank() && !it.equals("add", ignoreCase = true) && !it.equals("remove", ignoreCase = true) }
        .distinct()
        .map { tag ->
            TagRef(
                slug = tag,
                // Hanime1 embeds a leading "# " marker on some tag values; keep slug/URL raw.
                label = tag.removePrefix("#").trim().ifEmpty { tag },
                url = "${baseUrl.trimEnd('/')}/search?tags%5B%5D=${HtmlUrlCleaner.encodeQueryParam(tag)}",
            )
        }

    private fun tagName(anchor: Element): String {
        val query = HtmlUrlCleaner.stripFragment(anchor.attr("href")).substringAfter('?', "")
        return HtmlUrlCleaner.parseQueryPairs(query)
            .firstOrNull { (key, value) -> key == "tags[]" && value.isNotBlank() }?.second?.trim()
            ?: HtmlUrlCleaner.cleanText(anchor.text()).replace(trailingCount, "").trimEnd()
    }

    fun categories(): List<TagRef> =
        doc.select("a[href*='genre=']").mapNotNull { anchor ->
            val rawHref = anchor.attr("href")
            val rawGenre = genreParamRegex.find(rawHref)?.groupValues?.get(1) ?: return@mapNotNull null
            val decoded = HtmlUrlCleaner.cleanText(HtmlUrlCleaner.decodeUrlComponent(rawGenre))
            if (decoded.isBlank() || decoded !in HanimeSitePlugin.genreKeys) return@mapNotNull null
            val label = HtmlUrlCleaner.cleanText(anchor.text()).ifBlank { decoded }
            TagRef(
                slug = decoded,
                label = label,
                namespace = "category",
                url = "${baseUrl.trimEnd('/')}/search?genre=${HtmlUrlCleaner.encodeQueryParam(decoded)}",
            )
        }.distinctBy { it.slug }

    fun authors(): List<AuthorRef> {
        val artistEl = doc.getElementById("video-artist-name")
        val artistName = HtmlUrlCleaner.cleanText(artistEl?.text().orEmpty())
        if (artistName.isBlank()) return emptyList()
        val artistAvatar = HanimeSitePlugin.DESCRIPTOR.publicMediaUrl(
            baseUrl,
            doc.selectFirst("img#video-artist-avatar, .video-artist-avatar img")?.attr("src"),
        ).orEmpty()
        val rawArtistHref = artistEl?.attr("href").orEmpty().replace("[", "%5B").replace("]", "%5D")
        val resolvedArtistUrl = VideoSiteSupport.resolveAbsolute(baseUrl, rawArtistHref)
            .takeIf { HanimeSitePlugin.DESCRIPTOR.pageUriOrNull(it) != null || it.startsWith(baseUrl.trimEnd('/')) }
            .orEmpty()
        val artistUrl = resolvedArtistUrl.ifBlank {
            "${baseUrl.trimEnd('/')}/search?brands%5B%5D=${HtmlUrlCleaner.encodeQueryParam(artistName)}"
        }
        return listOf(
            AuthorRef(
                id = artistName,
                name = artistName,
                role = "brand",
                url = artistUrl,
                avatarUrl = artistAvatar,
            ),
        )
    }

    fun related(id: String): List<MediaItem> = doc.getElementById("related-tabcontent")
        ?.select("div.video-item-container")
        .orEmpty()
        .mapNotNull { HanimeParser.parseCard(it, baseUrl) }
        .filter { it.id != id }
        .distinctBy { it.id }

    fun comments(): List<CommentItem> {
        val commentEls = doc.select(
            "#comment-tabcontent .comment-item, #comment-tabcontent .video-comment, .comment-index-text, .comment-list .comment",
        )
        return commentEls.mapIndexedNotNull { idx, el ->
            val author = HtmlUrlCleaner.cleanText(
                el.selectFirst(".comment-author, .author, .username, a[href*=channel]")?.text().orEmpty(),
            )
            val body = HtmlUrlCleaner.cleanText(
                el.selectFirst(".comment-body, .comment-text, .content, p")?.text().orEmpty(),
            )
            if (body.isBlank()) return@mapIndexedNotNull null
            val time = HtmlUrlCleaner.cleanText(
                el.selectFirst(".comment-date, .date, time, .timestamp")?.text().orEmpty(),
            )
            val avatar = HanimeSitePlugin.DESCRIPTOR.publicMediaUrl(
                baseUrl,
                el.selectFirst("img.avatar, .comment-avatar img, img")?.attr("src"),
            ).orEmpty()
            val likes = VideoSiteSupport.parseCount(
                el.selectFirst(".comment-likes, .like-count, .likes")?.text(),
            )?.toInt()
            CommentItem(
                id = el.attr("data-comment-id").ifBlank { positionalCommentId(idx) },
                author = author.ifBlank { "用户" },
                body = body,
                timestampLabel = time,
                avatarUrl = avatar,
                likes = likes,
            )
        }.take(100)
    }
}
