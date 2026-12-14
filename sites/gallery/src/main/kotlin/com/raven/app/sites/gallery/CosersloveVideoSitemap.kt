package com.raven.app.sites.gallery

import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRequestKind
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler

/** Stream the large sitemap, committing only complete, same-work entries at the end of each url. */
internal class CosersloveVideoSitemap(private val httpClient: HttpClientAdapter) {
    data class VideoWork(val item: MediaItem, val streamUrl: String)

    @Volatile private var cache: List<VideoWork>? = null

    suspend fun loadVideos(): List<VideoWork> {
        cache?.let { return it }
        val response = httpClient.execute(
            SiteHttpRequest(COSERSLOVE_VIDEOS_SITEMAP_URL, siteId = SiteId.COSERSLOVE, kind = SiteRequestKind.API),
        )
        val body = response.cosersloveText()
        val handler = SitemapHandler()
        try {
            if (body.contains("<!DOCTYPE", ignoreCase = true)) throw SAXException("Unexpected DTD")
            SAXParserFactory.newInstance().newSAXParser().parse(InputSource(body.reader()), handler)
        } catch (error: SAXException) {
            throw SiteException.ParseError("CosersLove 视频清单格式异常", SiteId.COSERSLOVE, error)
        }
        return handler.works.values.toList().also { if (it.isNotEmpty()) cache = it }
    }

    fun pageSlice(videos: List<VideoWork>, page: Int): Pair<List<MediaItem>, Boolean> {
        val from = (page - 1L) * VIDEOS_PER_PAGE
        if (from >= videos.size) return emptyList<MediaItem>() to false
        val to = minOf(from + VIDEOS_PER_PAGE, videos.size.toLong()).toInt()
        return videos.subList(from.toInt(), to).map { it.item } to (to < videos.size)
    }

    private class SitemapHandler : DefaultHandler() {
        val works = linkedMapOf<String, VideoWork>()
        private val path = mutableListOf<String>()
        private val fields = mutableMapOf<String, String>()
        private val text = StringBuilder()
        private var hasEntries = false

        override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
            if (path.isEmpty() && qName != "urlset") throw SAXException("Expected urlset")
            if (path.size == 1) {
                if (qName != "url") throw SAXException("Expected url")
                hasEntries = true
                fields.clear()
            }
            path.add(qName)
            text.setLength(0)
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (path.size <= 2 && (start until start + length).any { !ch[it].isWhitespace() }) {
                throw SAXException("Unexpected text")
            }
            text.append(ch, start, length)
        }

        override fun endElement(uri: String, localName: String, qName: String) {
            when {
                path.size == 3 && qName == "loc" -> fields[qName] = text.toString().trim()
                path.size == 4 && path[2] == "video:video" -> fields[qName] = text.toString().trim()
                path.size == 2 -> addWork()
                path.size == 1 && hasEntries && works.isEmpty() -> throw SAXException("No valid works")
            }
            path.removeAt(path.lastIndex)
        }

        private fun addWork() {
            val location = fields["loc"] ?: return
            val id = CosersloveParsers.videoId(location) ?: return
            val stream = fields["video:content_loc"] ?: return
            if (location != CosersloveParsers.canonicalVideoUrl(id) || CosersloveParsers.streamId(stream) != id) return
            val cover = fields["video:thumbnail_loc"].orEmpty()
            val item = MediaItem(
                siteId = SiteId.COSERSLOVE,
                id = id,
                url = location,
                kind = MediaKind.VIDEO,
                title = fields["video:title"].orEmpty().ifBlank { id },
                coverUrl = cover.takeIf { CosersloveParsers.parseImageUrl(it) != null }.orEmpty(),
            )
            works.putIfAbsent(id, VideoWork(item, stream))
        }
    }

    private companion object {
        const val VIDEOS_PER_PAGE = 24
    }
}
