package com.raven.app.sites.video

import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.HttpClientAdapter
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

internal suspend fun HttpClientAdapter.fetchVideoDocument(
    descriptor: SiteDescriptor,
    url: String,
    allowCache: Boolean,
    recognizesPage: ((String) -> Boolean)? = null,
    acceptsUrl: (String) -> Boolean,
    allowCookies: Boolean = true,
): Pair<Document, Boolean> = fetchVideoPage(
    descriptor, url, allowCache, recognizesPage, acceptsUrl, allowCookies,
).let { it.document to it.fromCache }

internal class VideoHtmlPage(val html: String, val location: String, val fromCache: Boolean) {
    val document: Document by lazy(LazyThreadSafetyMode.NONE) { Jsoup.parse(html, location) }
}

internal suspend fun HttpClientAdapter.fetchVideoPage(
    descriptor: SiteDescriptor,
    url: String,
    allowCache: Boolean,
    recognizesPage: ((String) -> Boolean)? = null,
    acceptsUrl: (String) -> Boolean,
    allowCookies: Boolean = true,
): VideoHtmlPage {
    val (response, html) = VideoSiteSupport.fetchHtml(
        this, descriptor.id, url, allowCache = allowCache,
        recognizesPage = recognizesPage, allowCookies = allowCookies,
    )
    val finalUrl = response.finalUrl.ifBlank { url }
    if (!acceptsUrl(finalUrl)) {
        throw SiteException.ParseError("${descriptor.displayName} 页面跳转到了站外", descriptor.id)
    }
    return VideoHtmlPage(html, finalUrl, response.fromCache)
}
