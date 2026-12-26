package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SitePageParser

internal class VideoHtmlPage(val html: String, val location: String, val fromCache: Boolean, val frame: ByteArray? = null) {
    val baseUrl: String by lazy(LazyThreadSafetyMode.NONE) {
        if (!html.contains("<base", ignoreCase = true)) return@lazy location
        val href = checkNotNull(snippet(10) { text() }) { "Rust video base URL unavailable" }
        VideoSiteSupport.resolveAbsolute(location, href).ifBlank { location }
    }

    fun <T> snippet(mode: Int, read: RustParsers.Frame.() -> T): T? =
        RustParsers.request(429, { int(mode); text(html) }, read)

    // The shared browse decoder requires cards. Empty pages still carry pagination links.
    fun emptyListing(menu: Boolean): VideoBrowsePage? {
        val result = snippet(if (menu) 11 else 12) {
            val empty = flag()
            empty to if (empty) List(count(4)) { text() } else emptyList()
        }
        if (result == null || !result.first) return null
        val links = result.second
        return VideoBrowsePage(emptyList(), null, links.map { raw ->
            if (raw.startsWith('?')) baseUrl.substringBefore('#').substringBefore('?') + raw
            else VideoSiteSupport.resolveAbsolute(baseUrl, raw)
        })
    }

    fun withResolvedBase(): VideoHtmlPage =
        if (baseUrl == location) this else VideoHtmlPage(html, baseUrl, fromCache)
}

internal suspend fun HttpClientAdapter.fetchVideoPage(
    descriptor: SiteDescriptor,
    url: String,
    allowCache: Boolean,
    recognizesPage: ((String) -> Boolean)? = null,
    acceptsUrl: (String) -> Boolean,
    allowCookies: Boolean = true,
    parser: SitePageParser? = null,
): VideoHtmlPage {
    val (response, html, frame) = VideoSiteHttp.fetchHtml(
        this, descriptor.id, url, allowCache = allowCache,
        recognizesPage = recognizesPage, allowCookies = allowCookies, parser = parser,
    )
    val finalUrl = response.finalUrl.ifBlank { url }
    if (!acceptsUrl(finalUrl)) {
        throw SiteException.ParseError("${descriptor.displayName} 页面跳转到了站外", descriptor.id)
    }
    return VideoHtmlPage(html, finalUrl, response.fromCache, frame)
}
