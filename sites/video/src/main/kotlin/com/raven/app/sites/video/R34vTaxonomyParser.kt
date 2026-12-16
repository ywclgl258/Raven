package com.raven.app.sites.video

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.positionalCommentId
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

internal data class R34vTaxonomy(
    val tags: List<TagRef>,
    val characters: List<TagRef>,
    val categories: List<TagRef>,
    val authors: List<AuthorRef>,
)

/**
 * Rule34Video detail-page taxonomy and comment parsing.
 */
internal object R34vTaxonomyParser {
    private val groupLinkRegex = Regex("/(characters|categories|models|tags|channels)/([^/?#]+)/?")

    fun parseDetailTaxonomy(doc: Document, baseUrl: String): R34vTaxonomy {
        val tags = mutableListOf<TagRef>()
        val characters = mutableListOf<TagRef>()
        val categories = mutableListOf<TagRef>()
        val authors = mutableListOf<AuthorRef>()

        val headingNames = mapOf(
            "characters" to "characters",
            "categories" to "categories",
            "channel" to "channels",
            "channels" to "channels",
            "artists" to "artists",
            "artist" to "artists",
            "tags" to "tags",
        )
        for (heading in doc.select(".vp-group__title")) {
            val bucket = headingNames[heading.text().lowercase().trim()] ?: continue
            var next = heading.nextElementSibling()
            while (next != null && !next.hasClass("vp-group__title")) {
                val links = next.select("a[href]").toMutableList()
                if (next.tagName() == "a") links.add(next)
                for (a in links) {
                    val m = groupLinkRegex.find(a.attr("href")) ?: continue
                    addTaxonomyLink(bucket, m.groupValues[2], a, baseUrl, tags, characters, categories, authors)
                }
                next = next.nextElementSibling()
            }
        }

        if (tags.isEmpty() && categories.isEmpty() && authors.isEmpty() && characters.isEmpty()) {
            populateFallbackTaxonomy(doc, baseUrl, tags, categories, authors)
        }
        return R34vTaxonomy(tags = tags, characters = characters, categories = categories, authors = authors)
    }

    private fun addTaxonomyLink(
        bucket: String,
        slug: String,
        anchor: Element,
        baseUrl: String,
        tags: MutableList<TagRef>,
        characters: MutableList<TagRef>,
        categories: MutableList<TagRef>,
        authors: MutableList<AuthorRef>,
    ) {
        val label = anchor.r34vCleanText().ifBlank { slug.replace('-', ' ') }
        val resolved = VideoSiteSupport.resolveAbsolute(
            baseUrl,
            anchor.attr("href").replace("/characters/", "/tags/"),
        )
        when (bucket) {
            "characters" -> if (characters.none { it.slug == slug }) {
                characters.add(TagRef(slug = slug, label = label, namespace = "character", url = resolved))
            }
            "categories" -> if (categories.none { it.slug == slug }) {
                categories.add(TagRef(slug = slug, label = label, namespace = "category", url = resolved))
            }
            "channels" -> if (categories.none { it.slug == slug && it.namespace == "channel" }) {
                categories.add(TagRef(slug = slug, label = label, namespace = "channel", url = resolved))
            }
            "artists" -> if (authors.none { it.id == slug }) {
                authors.add(AuthorRef(id = slug, name = label, role = "artist", url = resolved))
            }
            "tags" -> if (tags.none { it.slug == slug }) {
                tags.add(TagRef(slug = slug, label = label, url = resolved))
            }
        }
    }

    private fun populateFallbackTaxonomy(
        doc: Document,
        baseUrl: String,
        tags: MutableList<TagRef>,
        categories: MutableList<TagRef>,
        authors: MutableList<AuthorRef>,
    ) {
        for (a in doc.select("[data-suggest-type=tag] a[href*=/tags/]")) {
            val slug = a.attr("href").substringBefore('?').substringBefore('#').trimEnd('/').substringAfterLast('/')
            if (slug.isNotBlank() && tags.none { it.slug == slug }) {
                tags.add(
                    TagRef(
                        slug = slug,
                        label = a.r34vCleanText().ifBlank { slug },
                        url = VideoSiteSupport.resolveAbsolute(baseUrl, a.attr("href")),
                    ),
                )
            }
        }
        for (a in doc.select("[data-suggest-type=category] a[href*=/categories/]")) {
            val slug = a.attr("href").substringBefore('?').substringBefore('#').trimEnd('/').substringAfterLast('/')
            if (slug.isNotBlank() && categories.none { it.slug == slug }) {
                categories.add(
                    TagRef(
                        slug = slug,
                        label = a.r34vCleanText().ifBlank { slug },
                        namespace = "category",
                        url = VideoSiteSupport.resolveAbsolute(baseUrl, a.attr("href")),
                    ),
                )
            }
        }
        for (a in doc.select("[data-suggest-type=model] a[href*=/models/]")) {
            val slug = a.attr("href").substringBefore('?').substringBefore('#').trimEnd('/').substringAfterLast('/')
            if (slug.isNotBlank() && authors.none { it.id == slug }) {
                authors.add(
                    AuthorRef(
                        id = slug,
                        name = a.r34vCleanText().ifBlank { slug },
                        role = "artist",
                        url = VideoSiteSupport.resolveAbsolute(baseUrl, a.attr("href")),
                    ),
                )
            }
        }
    }

    fun parseDetailComments(doc: Document, baseUrl: String): List<CommentItem> =
        doc.select("#tab_comments .comment_item, #tab_comments .comment-item, #tab_comments .comment")
            .mapIndexedNotNull { idx, item ->
                val author = item.selectFirst("a[href*=/members/], .comment_author, .author").r34vCleanText()
                val body = item.selectFirst(".comment_text, .comment-text, .text, .message").r34vCleanText()
                if (author.isBlank() || body.isBlank()) return@mapIndexedNotNull null
                val timestamp = item.selectFirst(".comment_date, .date, time").r34vCleanText()
                val avatar = R34vParser.extractThumb(item.selectFirst("img.avatar, .comment_avatar img, img"), baseUrl)
                val commentLikes = VideoSiteSupport.parseCount(
                    item.selectFirst(".comment_likes, .rating, .likes")?.text(),
                )?.toInt()
                CommentItem(
                    id = item.attr("data-comment-id").ifBlank { positionalCommentId(idx) },
                    author = author,
                    body = body,
                    timestampLabel = timestamp,
                    avatarUrl = avatar,
                    likes = commentLikes,
                )
            }.take(100)
}
