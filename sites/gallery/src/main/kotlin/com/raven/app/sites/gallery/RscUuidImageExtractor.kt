package com.raven.app.sites.gallery

import com.raven.app.core.common.RustParsers
import com.raven.app.core.sitespi.JsExtractor
import java.util.Locale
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

    private fun extractFromSource(rawHtml: String, cdnPrefix: String): List<String> {
        RustParsers.parseText(208, rawHtml) {
            buildList { while (hasRemaining()) add(cdnPrefix + text()) }
        }?.let { return it }
        val unescapedRsc = JsExtractor.extractNextRscFlightChunks(rawHtml)

        val matchedArrays = ArrayList<String>()
        if (unescapedRsc.isNotEmpty()) extractImagesArray(unescapedRsc, escaped = false)?.let(matchedArrays::add)
        if (matchedArrays.isEmpty()) extractImagesArray(rawHtml, escaped = true)?.let(matchedArrays::add)
        if (matchedArrays.isEmpty()) extractImagesArray(rawHtml, escaped = false)?.let(matchedArrays::add)

        val uuids = if (matchedArrays.isNotEmpty()) {
            matchedArrays.flatMap { segment ->
                UUID_REGEX.findAll(segment).map { it.value.lowercase(Locale.ROOT) }.toList()
            }
        } else {
            GALLERY_EPIC_IMAGE_URL_REGEX.findAll(rawHtml).map { it.groupValues[1].lowercase(Locale.ROOT) }.toList()
        }
        return uuids.distinct().map { "$cdnPrefix$it" }
    }

    /** Finds the first `"images"` key and returns the balanced `[...]` array body. */
    private fun extractImagesArray(source: String, escaped: Boolean): String? {
        val key = if (escaped) "\\\"images\\\"" else "\"images\""
        var from = 0
        while (true) {
            val keyAt = source.indexOf(key, from).takeIf { it >= 0 } ?: return null
            from = keyAt + key.length
            val open = source.indexOf('[', from)
            if (open < 0) return null
            if (source.substring(from, open).any { it != ':' && !it.isWhitespace() }) continue
            var depth = 0
            var i = open
            while (i < source.length) {
                when (source[i]) {
                    '[' -> depth++
                    ']' -> {
                        depth--
                        if (depth == 0) return source.substring(open + 1, i)
                    }
                }
                i++
            }
            return null
        }
    }

    private val UUID_REGEX = Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}", RegexOption.IGNORE_CASE)
    private val GALLERY_EPIC_IMAGE_URL_REGEX = Regex(
        """https?://static\.galleryepic\.xyz/image/([a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12})""",
        RegexOption.IGNORE_CASE,
    )
}
