package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.JsExtractor
import com.raven.app.core.sitespi.SitePageParser
import com.raven.app.core.sitespi.pageUriOrNull
import com.raven.app.core.sitespi.publicMediaUrl

/** Decode a single page, applying each plugin's existing URL policy to untrusted attributes. */
internal enum class NativePlayerPage(
    private val operation: Int,
    private val site: SiteId,
    private val listing: PublicVideoListing,
) {
    Hanime(194, SiteId.HANIME1, PublicVideoListing.Hanime),
    R34v(195, SiteId.R34V, PublicVideoListing.R34v),
    Pornhub(196, SiteId.PORNHUB, PublicVideoListing.Pornhub),
    ;

    val parser = SitePageParser(operation)

    fun parse(html: String, target: String, baseUrl: String, frame: ByteArray? = null): VideoDetail? = parser.decode(html, frame) {
        if (this@NativePlayerPage == Hanime && !hasRemaining()) return@decode NativeVideoResult.invalid(operation)
        val base = baseUrl.trimEnd('/')
        val schema = if (flag()) VideoJsonLdSupport.readSchema(this).metadata else null
        val heading = text()
        val poster = text()
        val description = text().ifBlank { schema?.description.orEmpty() }
        val length = int().takeIf { it > 0 }
        val views = long().takeIf { it >= 0 } ?: schema?.views
        val likes = long().takeIf { it >= 0 }
        val rating = Float.fromBits(int()).takeIf { it in 0f..5f }
        val date = List(count(4)) { text() }.firstNotNullOfOrNull(VideoSiteSupport::extractDateLabel) ?: schema?.uploadDate
        val playback = when (this@NativePlayerPage) {
            Hanime -> hanimePlayer(this, base, target)
            R34v -> r34vPlayer(this, base, target)
            Pornhub -> hubPlayer(this, base, target)
        }
        require(playback.id.isNotBlank() && playback.streams.isNotEmpty())
        val links = List(count(20)) { Link(text(), text(), text(), text(), text()) }
        val authors = links.mapNotNull { author(it, base) }.distinctBy { it.id }.let {
            if (this@NativePlayerPage == Pornhub) it.take(12) else it
        }
        val taxonomy = links.mapNotNull { tag(it, base) }
        val tags = taxonomy.filter { it.namespace.isEmpty() }.let {
            if (this@NativePlayerPage == Pornhub) it.distinctBy(TagRef::slug).take(16) else it
        }
        val categories = taxonomy.filter { it.namespace == "channel" || it.namespace == "category" }.let {
            if (this@NativePlayerPage == Pornhub) it.distinctBy(TagRef::slug).take(16) else it
        }
        val comments = List(count(28)) {
            CommentItem(
                id = text(), author = text(), body = text(), timestampLabel = text(),
                avatarUrl = media(base, text()), likes = long().takeIf { it >= 0 }?.toInt(),
            )
        }
        val related = listing.readCards(this, base).filterNot { it.id == playback.id }
        val title = heading.ifBlank { playback.title }.ifBlank { schema?.title.orEmpty() }.ifBlank {
            if (this@NativePlayerPage == R34v) "Video ${playback.id}" else "视频 ${playback.id}"
        }
        val item = MediaItem(
            site, playback.id, playback.canonical, MediaKind.VIDEO, title,
            coverUrl = media(base, poster.ifBlank { playback.cover }.ifBlank { schema?.thumbnailUrl.orEmpty() }),
            durationSeconds = length ?: playback.duration ?: schema?.durationSeconds,
            views = views, likes = likes, rating = rating, dateLabel = date, author = authors.firstOrNull(), tags = tags,
        )
        val detail = VideoDetail(
            item = item, description = description, streams = playback.streams, downloadStreams = playback.downloads,
            tags = tags, authors = authors, characters = taxonomy.filter { it.namespace == "character" },
            categories = categories, comments = comments, related = related, seekPreviewVttUrl = playback.vtt,
        )
        NativeVideoResult(detail)
    }?.value

    private data class Player(
        val id: String, val canonical: String, val streams: List<VideoStream>,
        val downloads: List<VideoStream> = streams.filterNot { it.isHls },
        val vtt: String? = null, val title: String = "", val cover: String = "", val duration: Int? = null,
    )

    private data class Link(val kind: String, val slug: String, val label: String, val href: String, val avatar: String)

    private fun media(base: String, raw: String) = if (this == Hanime) {
        HanimeSitePlugin.DESCRIPTOR.publicMediaUrl(base, raw).orEmpty()
    } else VideoSiteSupport.resolveAbsolute(base, raw)

    private fun hanimePlayer(frame: RustParsers.Frame, base: String, target: String): Player = with(frame) {
        val id = requireNotNull(HanimeSitePlugin.videoId(target))
        val sources = List(count(12)) {
            NativeVideoSource(VideoSiteSupport.resolveAbsolute(base, text()), text(), text())
        }.filter { it.url.startsWith("http") }.distinctBy { it.url }
        Player(id, "$base/watch?v=$id", requireNotNull(sources.rankedStreams(126)))
    }

    private fun r34vPlayer(frame: RustParsers.Frame, base: String, target: String): Player = with(frame) {
        val canonical = VideoSiteSupport.resolveAbsolute(base, text().ifBlank { target }).ifBlank { target }
        val length = text()
        val fields = buildMap {
            repeat(frame.count(8)) { put(frame.text(), JsExtractor.unescapeJsString(frame.text())) }
        }
        val id = fields["video_id"].orEmpty().ifBlank {
            R34vModels.videoIdRegex.find(target)?.groupValues?.get(1).orEmpty()
        }
        val vtt = listOf("vtt_url", "thumbnails_vtt", "timeline_vtt", "preview_vtt").firstNotNullOfOrNull { key ->
            fields[key]?.takeIf { it.substringBefore('?').endsWith(".vtt", ignoreCase = true) }
        }?.let { VideoSiteSupport.resolveAbsolute(base, it) }?.ifBlank { null }
        Player(
            id, canonical, parseR34vPlaybackStreams(fields, base),
            downloads = r34vDownloads(List(count(8)) { text() to text() }, base),
            vtt = vtt, title = HtmlUrlCleaner.cleanText(fields["video_title"].orEmpty()),
            cover = fields["preview_url"].orEmpty(),
            duration = VideoSiteSupport.parseDurationSeconds(fields["video_duration"].orEmpty().ifBlank { length }),
        )
    }

    private fun hubPlayer(frame: RustParsers.Frame, base: String, target: String): Player {
        val key = requireNotNull(PornhubSitePlugin.extractViewKey(target))
        val vtt = VideoSiteSupport.resolveAbsolute(base, JsExtractor.unescapeJsString(frame.text()).trim()).ifBlank { null }
        return Player(key, target, PornhubStreamParsers.readDefinitions(frame), vtt = vtt)
    }

    private fun author(link: Link, base: String): AuthorRef? = when (link.kind) {
        "brand" -> {
            val url = VideoSiteSupport.resolveAbsolute(base, link.href)
                .takeIf { HanimeSitePlugin.DESCRIPTOR.pageUriOrNull(it) != null || it.startsWith("$base/") }
                ?: "$base/search?brands%5B%5D=${HtmlUrlCleaner.encodeQueryParam(link.label)}"
            AuthorRef(link.slug, link.label, "brand", url, media(base, link.avatar))
        }
        "performer" -> PornhubDetailParsers.author(base, link.href, link.label, link.avatar)
        "artist" -> AuthorRef(link.slug, link.label, "artist", VideoSiteSupport.resolveAbsolute(base, link.href))
        else -> null
    }

    private fun tag(link: Link, base: String): TagRef? {
        if (link.kind !in listOf("category", "tag", "channel", "character")) return null
        val url = when (this) {
            Hanime -> {
                val key = if (link.kind == "tag") "tags%5B%5D" else "genre"
                if (key == "genre" && link.slug !in HanimeSitePlugin.genreKeys) return null
                "$base/search?$key=${HtmlUrlCleaner.encodeQueryParam(link.slug)}"
            }
            R34v -> VideoSiteSupport.resolveAbsolute(base, link.href)
            Pornhub -> {
                val resolved = VideoSiteSupport.resolveAbsolute(base, link.href)
                if (PornhubSitePlugin.DESCRIPTOR.pageUriOrNull(resolved) == null && !resolved.startsWith("$base/")) return null
                HtmlUrlCleaner.stripFragment(resolved)
            }
        }
        return TagRef(link.slug, link.label, link.kind.takeUnless { it == "tag" }.orEmpty(), url)
    }
}
