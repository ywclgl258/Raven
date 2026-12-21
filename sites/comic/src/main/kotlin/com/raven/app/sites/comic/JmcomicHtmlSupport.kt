package com.raven.app.sites.comic

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.HtmlUrlCleaner
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.select.Elements

internal fun parseJmTagAnchors(
    descriptor: SiteDescriptor,
    elements: Elements,
    namespace: String = "",
    mainTag: String = "3",
): List<TagRef> {
    val result = ArrayList<TagRef>()
    val seen = HashSet<String>()
    for (anchor in elements) {
        val label = HtmlUrlCleaner.cleanText(anchor.text()).removePrefix("#").trim()
        if (label.isEmpty()) continue
        val key = label.lowercase()
        if (seen.add(key)) {
            result.add(jmTag(descriptor, label, namespace, mainTag))
        }
    }
    return result
}

internal fun jmTag(descriptor: SiteDescriptor, label: String, namespace: String = "", mainTag: String = "3"): TagRef {
    val searchUrl = "${descriptor.baseUrl}/search/photos?search_query=${HtmlUrlCleaner.encodeQueryParam(label)}&main_tag=$mainTag"
    return TagRef(slug = label, label = label, namespace = namespace, url = searchUrl)
}

internal fun parseJmAuthorAnchor(descriptor: SiteDescriptor, anchor: Element?): AuthorRef? =
    jmAuthor(descriptor, anchor?.text().orEmpty())

internal fun jmAuthor(descriptor: SiteDescriptor, raw: String): AuthorRef? {
    val name = HtmlUrlCleaner.cleanText(raw).trim()
    if (name.isEmpty()) return null
    val searchUrl = "${descriptor.baseUrl}/search/photos?search_query=${HtmlUrlCleaner.encodeQueryParam(name)}&main_tag=2"
    return AuthorRef(id = name, name = name, role = "author", url = searchUrl)
}

internal fun buildJmMediaItem(
    identity: JmcomicSitePlugin.ResourceIdentity,
    title: String,
    coverUrl: String,
    canonicalResourceUrl: (JmcomicSitePlugin.ResourceIdentity) -> String,
    author: AuthorRef? = null,
    tags: List<TagRef> = emptyList(),
    likes: Long? = null,
    views: Long? = null,
    dateLabel: String? = null,
): MediaItem = MediaItem(
    siteId = SiteId.JMCOMIC,
    id = if (identity.kind == "album") identity.id else "chapter-${identity.id}",
    url = canonicalResourceUrl(identity),
    kind = MediaKind.COMIC,
    title = title,
    coverUrl = coverUrl,
    views = views,
    likes = likes,
    dateLabel = dateLabel,
    author = author,
    tags = tags,
)

/** Album context travels in the client-side fragment. Mirror requests always use the native path. */
internal fun MediaItem.inJmAlbum(albumId: String, chapterId: String, chapterUrl: String): MediaItem {
    val chapterAddress = "$chapterUrl#album=$albumId"
    return copy(
        kind = MediaKind.SERIAL_COMIC,
        url = if (id == albumId) url else chapterAddress,
        extra = extra + mapOf(
            "comicId" to albumId,
            "chapterId" to chapterId,
            "chapterMediaId" to "chapter-$chapterId",
            "chapterUrl" to chapterAddress,
            "requireChapterMatch" to "true",
        ),
    )
}

internal fun extractJmChapterId(
    base: ComicUrl,
    anchor: Element,
    parseIdentity: (ComicUrl) -> JmcomicSitePlugin.ResourceIdentity?,
): String? = base.resolve(anchor.attr("href"))?.let(parseIdentity)?.takeIf { it.kind == "photo" }?.id

internal fun extractJmCoverUrl(
    base: ComicUrl,
    img: Element?,
    validateMediaUrl: (ComicUrl, String) -> ComicUrl?,
): String = if (img == null) "" else jmCoverUrl(base, JM_COVER_ATTRS.map { img.attr(it) }, validateMediaUrl)

internal fun jmCoverUrl(
    base: ComicUrl,
    candidates: List<String>,
    validateMediaUrl: (ComicUrl, String) -> ComicUrl?,
): String {
    for (candidate in candidates) {
        val resolved = validateMediaUrl(base, candidate) ?: continue
        val segs = resolved.pathSegments
        if (segs.size == 3 && segs.take(2) == listOf("media", "albums") && JM_COVER_FILE_REGEX.matches(segs.last())) {
            return resolved.toString()
        }
    }
    return ""
}

internal fun parseJmCompactCount(raw: String): Long? {
    val cleaned = raw.trim().replace(",", "").uppercase()
    if (cleaned.isEmpty()) return null
    val match = JM_COMPACT_COUNT_REGEX.find(cleaned) ?: return null
    val num = match.groupValues[1].toDoubleOrNull() ?: return null
    val mult = when (match.groupValues[2]) {
        "K" -> 1_000.0
        "M" -> 1_000_000.0
        "W", "万", "萬" -> 10_000.0
        else -> 1.0
    }
    return (num * mult).toLong().takeIf { it > 0L }
}

internal fun parseJmComments(doc: Document): List<CommentItem> =
    doc.select("#comment-block .timeline-item, .panel-body .comment-item, .comment-list .comment-item")
        .mapIndexedNotNull { idx, item ->
            val body = HtmlUrlCleaner.cleanText(
                item.selectFirst(".timeline-content, .comment-content, .comment-text, p")?.text().orEmpty(),
            )
            if (body.isBlank()) return@mapIndexedNotNull null
            val author = HtmlUrlCleaner.cleanText(
                item.selectFirst(".timeline-username, .comment-author, .username, a")?.text().orEmpty(),
            ).ifBlank { "匿名" }
            val time = HtmlUrlCleaner.cleanText(
                item.selectFirst(".timeline-date, .comment-time, time, .date")?.text().orEmpty(),
            )
            val id = item.attr("data-cid").ifBlank { item.id() }.ifBlank { "jm-c-${idx + 1}" }
            CommentItem(
                id = id,
                author = author,
                body = body,
                timestampLabel = time,
            )
        }

private val JM_COVER_ATTRS: List<String> = listOf("data-original", "data-src", "src")
private val JM_COVER_FILE_REGEX =
    Regex("""^[0-9]+(?:_[0-9]+x[0-9]+)?\.(?:jpe?g|png|gif|webp|avif)$""", RegexOption.IGNORE_CASE)
private val JM_COMPACT_COUNT_REGEX = Regex("""(\d+(?:\.\d+)?)\s*([KMW万萬]?)""")
