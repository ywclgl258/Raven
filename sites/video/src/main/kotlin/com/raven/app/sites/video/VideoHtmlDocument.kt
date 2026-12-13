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
): Pair<Document, Boolean> {
    val (response, html) = VideoSiteSupport.fetchHtml(
        this, descriptor.id, url, allowCache = allowCache,
        recognizesPage = recognizesPage, allowCookies = allowCookies,
    )
    val finalUrl = response.finalUrl.ifBlank { url }
    if (!acceptsUrl(finalUrl)) {
        throw SiteException.ParseError("${descriptor.displayName} 页面跳转到了站外", descriptor.id)
    }
    return Jsoup.parse(html, finalUrl) to response.fromCache
}
