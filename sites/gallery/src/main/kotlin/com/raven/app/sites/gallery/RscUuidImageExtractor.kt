package com.raven.app.sites.gallery

import com.raven.app.core.common.RustParsers
import org.jsoup.nodes.Document

/**
 * Extracts the full image UUID list from a Next.js App Router RSC Flight payload
 * (GalleryEpic and any site whose `<img>` previews are truncated while the server payload
 * carries the complete list).
 *
 * Extraction is linear (index + bracket matching) rather than regex: an `"images":[ ... ]`
 * pattern with DOT_MATCHES_ALL overflows the stack on large single-line payloads.
 */
internal object RscUuidImageExtractor {

    fun extract(doc: Document, cdnPrefix: String): List<String> {
        val scriptText = doc.select("script").joinToString("\n") { it.data() }
        if (scriptText.isNotEmpty()) {
            val fromScripts = extractFromSource(scriptText, cdnPrefix)
            if (fromScripts.isNotEmpty()) return fromScripts
        }
        return extractFromSource(doc.outerHtml(), cdnPrefix)
    }

    private fun extractFromSource(rawHtml: String, cdnPrefix: String): List<String> =
        RustParsers.parseText(208, rawHtml) {
            buildList<String> { while (hasRemaining()) add(cdnPrefix + text()) }
        }.orEmpty()
}
