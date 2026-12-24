package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.CommentItem
import org.jsoup.nodes.Document

internal fun parseEhGalleryComments(html: String): List<CommentItem> {
    if (html.isBlank()) return emptyList()
    return checkNotNull(nativeComments(html)) { "Rust EH comments parser (op 393) unavailable" }
}

internal fun parseEhGalleryComments(doc: Document): List<CommentItem> =
    parseEhGalleryComments(doc.outerHtml())

private fun nativeComments(html: String): List<CommentItem>? =
    RustParsers.request(393, { text(html) }) {
        buildList {
            while (hasRemaining()) add(CommentItem(text(), text(), text(), text(), likes = text().toIntOrNull()))
        }
    }
