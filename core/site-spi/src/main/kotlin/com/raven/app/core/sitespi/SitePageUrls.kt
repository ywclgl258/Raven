package com.raven.app.core.sitespi

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import java.net.URI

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
        ?.takeIf { descriptor.pageUriOrNull(it) != null }
        ?: throw SiteException.Unsupported("${descriptor.displayName} 列表路由不可用", descriptor.id)

    fun lastPage(links: Iterable<String>, request: FeedRequest): Int? {
        val current = feedUrl(request)?.let(::resolve) as? ResolvedLink.Feed ?: return null
        return links.asSequence()
            .mapNotNull { (resolve(it) as? ResolvedLink.Feed)?.request }
            .filter {
                it.query == current.request.query && it.section == current.request.section &&
                    it.scope == current.request.scope && it.category == current.request.category
            }
            .maxOfOrNull { it.page }
    }
}
