package com.raven.app.sites.gallery

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.TagRef
import java.util.Locale
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Standard WordPress `<article>` metadata, category/tag, author, and comment extraction shared by
 * [WordPressPhotoDetailParser].
 */
internal object WordPressMetadataParsers {
    fun extractStandardMetadata(doc: Document, baseUrl: String): ExtractedGalleryMetadata {
        val root = (doc.selectFirst("article") ?: doc.selectFirst("main") ?: doc.body()).clone()
        for (exclude in ImageExtractionSpec.DEFAULT_EXCLUDED_CONTAINERS) {
            root.select(exclude).remove()
        }

        val categories = root.select(
            "a[rel~=\"category\"], .cat-links a[href], .entry-categories a[href], .post-categories a[href], a[href*=\"/category/\"]",
        ).mapNotNull { anchor -> toTagRef(anchor, baseUrl, "category") }.distinctBy { it.slug.lowercase() }

        val tags = root.select(
            "a[rel=\"tag\"], .tags-links a[href], .entry-tags a[href], .post-tags a[href], a[href*=\"/tag/\"]",
        ).mapNotNull { anchor -> toTagRef(anchor, baseUrl, "tag") }
            .filter { tag -> categories.none { it.slug.equals(tag.slug, ignoreCase = true) && it.url == tag.url } }
            .distinctBy { it.slug.lowercase() }

        val authors = root.select(
            "a[rel=\"author\"], .author a[href], .byline a[href]",
        ).mapNotNull { anchor ->
            val name = GalleryUrlUtils.cleanHtmlText(anchor.text())
            if (name.isBlank()) return@mapNotNull null
            val href = GalleryUrlUtils.resolveAbsoluteUrl(anchor.absUrl("href").ifBlank { anchor.attr("href") }, baseUrl).orEmpty()
            val id = slugFromUrlOrText(href, name)
            AuthorRef(id = id, name = name, role = "author", url = href)
        }.distinctBy { it.id.lowercase() }

        val fileSize = WordPressPhotoDetailParser.FILE_SIZE_REGEX.find(doc.title())?.value

        return ExtractedGalleryMetadata(
            tags = tags,
            authors = authors,
            categories = categories,
            fileSizeLabel = fileSize,
        )
    }

    fun extractStandardComments(doc: Document, baseUrl: String): List<CommentItem> {
        val commentNodes = doc.select("ol.comment-list li.comment, #comments ol li.comment, .comments-area li.comment")
        if (commentNodes.isEmpty()) return emptyList()

        val result = ArrayList<CommentItem>()
        val seenIds = HashSet<String>()
        for (node in commentNodes) {
            if (result.size >= WordPressPhotoDetailParser.MAX_COMMENTS) break
            // Avoid double-parsing nested replies captured by an outer li.comment by reading direct article/.comment-body first.
            val bodyRoot = node.children().firstOrNull {
                it.tagName().equals("article", ignoreCase = true) || it.hasClass("comment-body")
            } ?: node
            val bodyText = bodyRoot.selectFirst(".comment-content")
                ?.let { GalleryUrlUtils.cleanHtmlText(it.text()) }
                .orEmpty()
            if (bodyText.isBlank()) continue

            val author = bodyRoot.selectFirst(".comment-author .fn, .comment-author b, .comment-author cite, .comment-author a")
                ?.let { GalleryUrlUtils.cleanHtmlText(it.text()) }
                ?.ifBlank { "匿名" }
                ?: "匿名"
            val timestamp = bodyRoot.selectFirst(".comment-metadata time, .comment-meta time, time")
                ?.let { el ->
                    el.attr("datetime").trim().take(16).replace('T', ' ').ifBlank {
                        GalleryUrlUtils.cleanHtmlText(el.text())
                    }
                }
                .orEmpty()
            val rawId = node.id().removePrefix("comment-").removePrefix("li-comment-").trim()
                .ifBlank { "${author.hashCode()}-${bodyText.hashCode()}" }
            if (!seenIds.add(rawId)) continue

            val avatarUrl = bodyRoot.selectFirst(".comment-author img")
                ?.let { GalleryUrlUtils.extractImgElementUrl(it, baseUrl) }
                .orEmpty()

            result += CommentItem(
                id = rawId,
                author = author,
                body = bodyText,
                timestampLabel = timestamp,
                avatarUrl = avatarUrl,
            )
        }
        return result
    }

    private fun toTagRef(anchor: Element, baseUrl: String, namespace: String): TagRef? {
        val label = GalleryUrlUtils.cleanHtmlText(anchor.text())
        if (label.isBlank()) return null
        val href = GalleryUrlUtils.resolveAbsoluteUrl(anchor.absUrl("href").ifBlank { anchor.attr("href") }, baseUrl).orEmpty()
        val slug = slugFromUrlOrText(href, label)
        return TagRef(slug = slug, label = label, namespace = namespace, url = href)
    }

    internal fun slugFromUrlOrText(url: String, fallback: String): String {
        val lastSeg = GalleryUrlUtils.parseUri(url)?.let { GalleryUrlUtils.pathSegments(it).lastOrNull() }
        return lastSeg?.takeIf { it.isNotBlank() } ?: fallback.lowercase(Locale.ROOT).replace(METADATA_WHITESPACE_REGEX, "-")
    }

    private val METADATA_WHITESPACE_REGEX = Regex("\\s+")
}
