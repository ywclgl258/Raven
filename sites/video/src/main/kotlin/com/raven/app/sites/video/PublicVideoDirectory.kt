package com.raven.app.sites.video

import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.SitePageParser
import com.raven.app.core.sitespi.pageUriOrNull

/** Rust extracts directory fields. Final URLs still follow the host's origin and mirror policy. */
internal enum class PublicVideoDirectory(private val operation: Int, private val site: SiteId) {
    Pornhub(142, SiteId.PORNHUB),
    Missav(143, SiteId.MISSAV),
    R34v(144, SiteId.R34V),
    R34vWorks(145, SiteId.R34V),
    R34vRanking(146, SiteId.R34V),
    ;

    fun parser(segment: String) = SitePageParser(operation) { text(segment) }

    fun parse(
        html: String,
        base: String,
        kind: SearchScope,
        segment: String = "",
        label: String = "",
        frame: ByteArray? = null,
    ): List<DirectoryEntry>? = parser(segment).decode(html, frame) {
        val provider = this@PublicVideoDirectory
        if (provider == Pornhub && !flag()) return@decode NativeVideoResult.invalid(operation)
        val entries = buildList {
            while (hasRemaining()) {
                val href = text()
                val key = text()
                val title = text()
                val subtitle = text()
                val image = text()
                val count = long().takeIf { it >= 0 }?.toInt()
                val artist = flag()
                val url = when (provider) {
                    Missav -> "${MissavSitePlugin.BASE_URL}$segment${HtmlUrlCleaner.encodePathSegment(key)}"
                    else -> VideoSiteSupport.resolveAbsolute(base, href)
                }
                val slug = if (provider == Pornhub) {
                    pornhubKey(url, segment) ?: continue
                } else key
                val coverBase = if (provider == Pornhub) PornhubSitePlugin.BASE_URL else base
                add(
                    DirectoryEntry(
                        siteId = site,
                        id = slug,
                        title = if (provider == Pornhub || provider == Missav) title.ifBlank { slug } else title,
                        url = url,
                        kind = if (artist) SearchScope.AUTHOR else kind,
                        subtitle = label.ifEmpty { subtitle },
                        coverUrl = VideoSiteSupport.resolveAbsolute(coverBase, image),
                        itemCount = count,
                    ),
                )
            }
        }.distinctBy(DirectoryEntry::id)
        NativeVideoResult(entries)
    }?.value
}

private fun pornhubKey(url: String, segment: String): String? {
    val uri = PornhubSitePlugin.DESCRIPTOR.pageUriOrNull(url) ?: return null
    val path = uri.rawPath.trimEnd('/')
    if (segment == "/categories/") {
        when {
            path == "/video" -> return VideoSiteSupport.parseQueryParams(uri)["c"]?.singleOrNull()
                ?.takeIf { it.isNotEmpty() && it.all { digit -> digit in '0'..'9' } }
            path == "/video/search" -> return VideoSiteSupport.parseQueryParams(uri)["search"]?.singleOrNull()
                ?.takeIf { it.isNotBlank() }?.let { "search:$it" }
            path.removePrefix("/") in PornhubRoutes.specialCategories -> return path.removePrefix("/")
        }
    }
    if (!path.startsWith(segment)) return null
    val key = path.removePrefix(segment)
    if (segment == "/playlist/" && !key.all { it in '0'..'9' }) return null
    return key.takeUnless { it.isBlank() || '/' in it }
}

internal fun VideoHtmlPage.directoryCards(
    mode: Int,
    descriptor: SiteDescriptor,
    entry: (href: String, title: String, image: String, count: Int?) -> DirectoryEntry?,
): List<DirectoryEntry> = snippet(mode) {
    buildList {
        while (hasRemaining()) {
            val href = text()
            val title = text()
            val image = text()
            val count = long().takeIf { it in 0..Int.MAX_VALUE.toLong() }?.toInt()
            entry(href, title, image, count)?.let { add(it) }
        }
    }.distinctBy(DirectoryEntry::id)
} ?: throw SiteException.ParseError("${descriptor.displayName} 目录无法解析", descriptor.id)
