package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.JsExtractor
import com.raven.app.core.sitespi.VideoCardFields
import org.jsoup.nodes.Document

/** Reads only public catalogue fields from TanStack's serialized loader data. Never executes script. */
internal object RouvideoCatalog {
    private val listStart = Regex("""\b(?:latestVideos|videos|relatedVideos):\s*[$]R\[\d+\]=\[""")
    private val detailStart = Regex("""\bvideo:\s*[$]R\[\d+\]=\{""")
    private val rowStart = Regex("""[$]R\[\d+\]=\{""")
    private val field = Regex("""\b(id|nameZh|name|duration|viewCount|createdAt|coverImageUrl):\s*(?:"((?:[^"\\]++|\\.)*+)"|(\d+(?:\.\d+)?))""")
    private val pageCount = Regex("""\btotalPage:\s*(\d+)""")

    fun recognizes(html: String) = listStart.containsMatchIn(html)

    private fun script(doc: Document) = doc.select("script:not([src])").asSequence()
        .map { it.data() }.firstOrNull { it.contains("_TSR.router") }

    private fun list(doc: Document): String? {
        val data = script(doc) ?: return null
        val start = listStart.find(data)?.range?.last ?: return null
        return JsExtractor.extractBalanced(data, start, '[', ']')
    }

    fun isEmpty(doc: Document) = list(doc)?.let { it.substring(1, it.lastIndex).isBlank() } == true

    fun pages(doc: Document) = script(doc)?.let { pageCount.find(it)?.groupValues?.get(1)?.toIntOrNull() }

    fun cards(doc: Document, baseUrl: String): List<MediaItem> {
        val rows = list(doc) ?: return emptyList()
        // Loader rows can exceed 2 MiB UTF-8. Nested assignments count repeatedly
        // toward the 16 MiB scan limit, independently of the 16 MiB output limit.
        RustParsers.parseText(127, rows) {
            buildList {
                while (hasRemaining()) {
                    readCard(this@parseText, baseUrl)?.let { add(it) }
                }
            }
        }?.let { return it.distinctBy(MediaItem::id) }
        return rowStart.findAll(rows).mapNotNull { match ->
            JsExtractor.extractBalanced(rows, match.range.last)?.let { card(it, baseUrl) }
        }.distinctBy { it.id }.toList()
    }

    fun readCard(frame: RustParsers.Frame, baseUrl: String): MediaItem? {
        val count = frame.count(8).also { require(it <= 7) }
        val fields = buildMap {
            repeat(count) { put(frame.text(), JsExtractor.unescapeJsString(frame.text())) }
        }
        return card(fields, baseUrl)
    }

    fun detail(doc: Document, baseUrl: String, id: String): MediaItem? {
        val data = script(doc) ?: return null
        val start = detailStart.find(data)?.range?.last ?: return null
        return JsExtractor.extractBalanced(data, start)?.let { card(it, baseUrl) }?.takeIf { it.id == id }
    }

    private fun card(row: String, baseUrl: String): MediaItem? {
        val fields = field.findAll(row).associate { match ->
            match.groupValues[1] to JsExtractor.unescapeJsString(match.groupValues[2].ifEmpty { match.groupValues[3] })
        }
        return card(fields, baseUrl)
    }

    private fun card(fields: Map<String, String>, baseUrl: String): MediaItem? {
        val id = fields["id"]?.takeIf(RouvideoModels.seriesIdOnlyRegex::matches) ?: return null
        val title = VideoCardFields.title(fields["nameZh"], fields["name"])
        if (title.isBlank()) return null
        return MediaItem(
            siteId = SiteId.ROUVIDEO, id = id, url = "$baseUrl/v/$id", kind = MediaKind.VIDEO, title = title,
            coverUrl = VideoCardFields.absolute(baseUrl, fields["coverImageUrl"]),
            coverAspectRatio = RouvideoModels.DEFAULT_COVER_RATIO,
            durationSeconds = fields["duration"]?.toDoubleOrNull()?.toInt(),
            views = fields["viewCount"]?.toLongOrNull(),
            dateLabel = VideoSiteSupport.extractDateLabel(fields["createdAt"]),
        )
    }
}
