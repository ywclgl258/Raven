package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.CommentItem
import org.jsoup.nodes.Document

internal data class EhGalleryComments(val comments: List<CommentItem>, val expansionLinks: List<String>)

internal fun parseEhGalleryComments(html: String): List<CommentItem> =
    parseEhGalleryComments(html, null).comments

internal fun parseEhGalleryComments(doc: Document): List<CommentItem> =
    parseEhGalleryComments(doc.outerHtml())

internal fun parseEhGalleryComments(html: String, canonical: String?): EhGalleryComments {
    if (html.isBlank()) return EhGalleryComments(emptyList(), emptyList())
    return checkNotNull(RustParsers.request(393, {
        text(html)
        if (canonical != null) text(canonical)
    }) {
        val links = if (canonical == null) emptyList() else List(count(Int.SIZE_BYTES)) { text() }
        val comments = buildList<CommentItem> {
            while (hasRemaining()) add(CommentItem(text(), text(), text(), text(), likes = text().toIntOrNull()))
        }
        EhGalleryComments(comments, links)
    }) { "Rust EH comments parser (op 393) unavailable" }
}
