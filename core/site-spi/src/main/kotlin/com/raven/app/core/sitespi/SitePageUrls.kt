package com.raven.app.core.sitespi

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import java.net.URI
import java.util.Locale

/** Page origins are distinct from hosts which may only serve public media. */
fun SiteDescriptor.pageUriOrNull(url: String): URI? =
    publicHttpsUri(url)?.takeIf { matchesRequestHost(it.host) }

fun SiteDescriptor.publicMediaUrl(base: String, raw: String?): String? {
    val url = VideoCardFields.absolute(base, raw)
    val uri = publicHttpsUri(url) ?: return null
    return HtmlUrlCleaner.stripFragment(url).takeIf { matchesMediaHost(uri.host) }
}

private fun publicHttpsUri(url: String): URI? = UrlSanitizer.parseUriOrNull(url)?.takeIf {
    it.scheme.equals("https", ignoreCase = true) && it.host != null && it.rawUserInfo == null &&
        (it.port == -1 || it.port == 443) && it.normalize().rawPath == it.rawPath
}

private fun SiteDescriptor.normalizedPageUrl(raw: String, allowHttp: Boolean = false): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val uri = UrlSanitizer.parseUriOrNull(trimmed) ?: return null
    val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
    val host = uri.host ?: return null
    if (!matchesRequestHost(host) || !uri.rawUserInfo.isNullOrEmpty()) return null
    if (scheme == "https") return trimmed.takeIf { publicHttpsUri(it) != null }
    if (!allowHttp || scheme != "http") return null
    if (uri.port != -1 && uri.port != 80) return null
    val path = uri.rawPath.orEmpty()
    val query = uri.rawQuery?.let { "?$it" }.orEmpty()
    val fragment = uri.rawFragment?.let { "#$it" }.orEmpty()
    return "https://$host$path$query$fragment".takeIf { publicHttpsUri(it) != null }
}

private fun SiteDescriptor.validFeedUrl(raw: String): String? {
    normalizedPageUrl(raw, allowHttp = true)?.let { return it }
    val trimmed = raw.trim()
    if (trimmed.length <= UrlSanitizer.MAX_URL_LENGTH) return null
    val truncated = truncateQueryToLimit(trimmed) ?: return null
    return normalizedPageUrl(truncated, allowHttp = true)
}

private fun truncateQueryToLimit(raw: String): String? {
    val fragmentIndex = raw.indexOf('#')
    val withoutFragment = if (fragmentIndex >= 0) raw.substring(0, fragmentIndex) else raw
    val fragment = if (fragmentIndex >= 0) raw.substring(fragmentIndex) else ""
    val queryIndex = withoutFragment.indexOf('?')
    if (queryIndex < 0) return null
    val base = withoutFragment.substring(0, queryIndex)
    val query = withoutFragment.substring(queryIndex + 1)
    val maxQueryLength = UrlSanitizer.MAX_URL_LENGTH - base.length - 1 - fragment.length
    if (maxQueryLength <= 0) return null
    val truncated = truncateQuerySafely(query, maxQueryLength)
    if (truncated.isEmpty()) return null
    return "$base?$truncated$fragment"
}

private fun truncateQuerySafely(query: String, maxLength: Int): String {
    if (query.length <= maxLength) return query
    var end = maxLength
    if (end > 0 && query[end - 1] == '%') {
        end -= 1
    } else if (end >= 2 && query[end - 2] == '%') {
        end -= 2
    }
    return query.substring(0, end).trimEnd('&')
}

/** Keep shared links, listing pagination and site routing on the same set of allowed page origins. */
abstract class SitePageRoutes(val descriptor: SiteDescriptor) : LinkResolver {
    abstract fun feedUrl(request: FeedRequest): String?
    protected abstract fun parse(uri: URI): ResolvedLink?

    final override fun canHandle(url: String): Boolean = resolve(url) != null
    final override fun resolve(url: String): ResolvedLink? = descriptor.pageUriOrNull(url)?.let(::parse)
    final override fun canonicalize(url: String): String? {
        val link = resolve(url) ?: return null
        return if (link is ResolvedLink.Feed) feedUrl(link.request) else link.canonicalUrl
    }

    fun requireFeedUrl(request: FeedRequest): String = feedUrl(request)
        ?.trim()
        ?.let { descriptor.validFeedUrl(it) }
        ?: throw SiteException.Unsupported("${descriptor.displayName} 列表路由不可用", descriptor.id)

    fun lastPage(links: Iterable<String>, request: FeedRequest): Int? {
        val current = feedUrl(request)
            ?.let { descriptor.validFeedUrl(it) }
            ?.let(::resolve) as? ResolvedLink.Feed ?: return null
        return links.asSequence()
            .mapNotNull { link ->
                val feed = resolve(link) as? ResolvedLink.Feed
                    ?: descriptor.normalizedPageUrl(link, allowHttp = true)?.let(::resolve) as? ResolvedLink.Feed
                feed?.request
            }
            .filter {
                it.query == current.request.query && it.section == current.request.section &&
                    it.scope == current.request.scope && it.category == current.request.category
            }
            .maxOfOrNull { it.page }
    }
}
