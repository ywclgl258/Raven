package com.raven.app.core.sitespi

import com.raven.app.core.model.SiteDescriptor

const val DEFAULT_ACCEPT_LANGUAGE = "zh-CN,zh;q=0.9,en;q=0.8"

/** Standard document GET for site adapters that use the site's root as their referer. */
suspend fun HttpClientAdapter.getHtmlPage(
    url: String,
    descriptor: SiteDescriptor,
    acceptLanguage: String = DEFAULT_ACCEPT_LANGUAGE,
    userAgent: String? = null,
    allowCache: Boolean = true,
): SiteHttpResponse = execute(htmlPageRequest(url, descriptor, acceptLanguage, userAgent, allowCache))

fun htmlPageRequest(
    url: String,
    descriptor: SiteDescriptor,
    acceptLanguage: String = DEFAULT_ACCEPT_LANGUAGE,
    userAgent: String? = null,
    allowCache: Boolean = true,
): SiteHttpRequest = SiteHttpRequest(
    url = url,
    siteId = descriptor.id,
    kind = SiteRequestKind.PAGE,
    allowCache = allowCache,
    headers = buildMap {
        if (descriptor.baseUrl.isNotEmpty()) put("Referer", "${descriptor.baseUrl}/")
        put("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
        put("Accept-Language", acceptLanguage)
        if (userAgent != null) put("User-Agent", userAgent)
    },
)
