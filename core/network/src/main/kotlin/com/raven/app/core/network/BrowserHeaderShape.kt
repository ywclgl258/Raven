package com.raven.app.core.network

import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.DEFAULT_ACCEPT_LANGUAGE
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRequestKind
import java.util.Locale
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink

/**
 * Request tag carried on OkHttp [Request] instances so interceptors always know the exact
 * owning [SiteId] even for rotating external media CDNs (e.g., Everia) or shared CDNs (EH/EX).
 */
data class SiteRequestTag(
    val siteId: SiteId? = null,
    val siteRequest: SiteHttpRequest? = null,
)

internal fun sameOrigin(first: HttpUrl, second: HttpUrl): Boolean =
    first.scheme == second.scheme && first.host == second.host && first.port == second.port

/** Keeps a gallery page's path and query for same-origin image loads. */
fun imageRefererForTarget(referer: String, target: HttpUrl): String? {
    val page = referer.toHttpUrlOrNull() ?: return null
    val builder = page.newBuilder().username("").password("").fragment(null)
    if (!sameOrigin(page, target)) builder.encodedPath("/").query(null)
    return builder.build().toString()
}

/**
 * Wraps a [RequestBody] as one-shot so OkHttp never silently replays sensitive login POST bodies
 * (e.g., Iwara `/auth/login`).
 */
internal class SingleUseRequestBody(
    private val delegate: RequestBody,
) : RequestBody() {
    override fun isOneShot(): Boolean = true
    override fun contentType(): MediaType? = delegate.contentType()
    override fun contentLength(): Long = delegate.contentLength()
    override fun writeTo(sink: BufferedSink) = delegate.writeTo(sink)
}

internal object BrowserHeaders {
    private val imagePathRegex = Regex(
        "\\.(jpe?g|png|gif|webp|avif|webm)(\\?.*|#.*|$)",
        RegexOption.IGNORE_CASE,
    )

    const val ACCEPT_LANGUAGE: String = DEFAULT_ACCEPT_LANGUAGE
    const val ACCEPT_DOCUMENT: String =
        "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8"
    const val ACCEPT_API: String = "application/json, text/plain, */*"
    const val ACCEPT_IMAGE: String =
        "image/avif,image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8"

    fun isImagePath(encodedPath: String): Boolean = imagePathRegex.containsMatchIn(encodedPath)

    fun resolveReferer(descriptor: SiteDescriptor, kind: SiteRequestKind): String? {
        val profile = descriptor.networkProfile
        val candidate = when (kind) {
            SiteRequestKind.MEDIA, SiteRequestKind.IMAGE ->
                profile.mediaReferer.ifBlank { profile.referer }
            else ->
                profile.referer
        }
        if (candidate.isNotBlank()) return candidate
        return descriptor.baseUrl.takeIf { it.isNotBlank() }?.let { "$it/" }
    }

    /**
     * Computes a Fetch-Metadata-compliant `Sec-Fetch-Site` value (`same-origin`, `same-site`, or
     * `cross-site`) for [host] relative to [descriptor] and the effective [refererUrl].
     *
     * Subdomain media hosts (e.g. `img.example.com` loaded from `example.com`) share the same
     * registrable domain (eTLD+1 via OkHttp's Public Suffix List) and therefore emit `same-site`
     * just like real browsers, rather than `cross-site` which trips hotlink-protection CDNs.
     */
    fun resolveFetchSite(
        descriptor: SiteDescriptor,
        host: String,
        refererUrl: String? = null,
    ): String {
        val normalizedHost = host.trim().trimEnd('.').lowercase(Locale.ROOT)
        if (normalizedHost.isEmpty()) return "cross-site"
        if (descriptor.matchesRequestHost(normalizedHost)) return "same-origin"
        val targetSite = registrableDomain(normalizedHost) ?: return "cross-site"
        val refererHost = refererUrl?.toHttpUrlOrNull()?.host
        if (refererHost != null && registrableDomain(refererHost).equals(targetSite, ignoreCase = true)) {
            return "same-site"
        }
        val matchesSiteHost = descriptor.allHosts.any { siteHost ->
            registrableDomain(siteHost).equals(targetSite, ignoreCase = true)
        }
        return if (matchesSiteHost) "same-site" else "cross-site"
    }

    private fun registrableDomain(host: String): String? {
        val normalized = host.trim().trimEnd('.').lowercase(Locale.ROOT)
        if (normalized.isEmpty()) return null
        return runCatching {
            HttpUrl.Builder()
                .scheme("https")
                .host(normalized)
                .build()
                .topPrivateDomain()
        }.getOrNull()
    }

    fun applyBrowserShape(
        builder: Request.Builder,
        original: Request,
        descriptor: SiteDescriptor,
        kind: SiteRequestKind,
    ) {
        val host = original.url.host
        val isApiHost = descriptor.networkProfile.apiHosts.any { it.equals(host, ignoreCase = true) }
        val effectiveReferer = original.header("Referer") ?: resolveReferer(descriptor, kind)
        val fetchSite = resolveFetchSite(descriptor, host, effectiveReferer)

        when {
            kind == SiteRequestKind.MEDIA -> {
                applyMediaShape(builder, fetchSite)
            }
            kind == SiteRequestKind.API || isApiHost -> {
                if (original.header("Accept") == null) builder.header("Accept", ACCEPT_API)
                setFetchHeadersIfMissing(original, builder, dest = "empty", mode = "cors", site = "same-site")
            }
            kind == SiteRequestKind.IMAGE || isImagePath(original.url.encodedPath) -> {
                if (original.header("Accept") == null) builder.header("Accept", ACCEPT_IMAGE)
                setFetchHeadersIfMissing(
                    original,
                    builder,
                    dest = "image",
                    mode = "no-cors",
                    site = fetchSite,
                )
            }
            else -> {
                if (original.header("Accept") == null) builder.header("Accept", ACCEPT_DOCUMENT)
                setFetchHeadersIfMissing(original, builder, dest = "document", mode = "navigate", site = "same-origin")
                if (original.header("Upgrade-Insecure-Requests") == null) {
                    builder.header("Upgrade-Insecure-Requests", "1")
                }
            }
        }
        if (original.header("Accept-Language") == null) {
            builder.header("Accept-Language", ACCEPT_LANGUAGE)
        }
    }

    fun applyMediaShape(builder: Request.Builder, fetchSite: String) {
        builder.header("Accept", "*/*")
            .header("Sec-Fetch-Dest", "video")
            .header("Sec-Fetch-Mode", "no-cors")
            .header("Sec-Fetch-Site", fetchSite)
            .removeHeader("Upgrade-Insecure-Requests")
            .removeHeader("Sec-Fetch-User")
    }

    private fun setFetchHeadersIfMissing(
        original: Request,
        builder: Request.Builder,
        dest: String,
        mode: String,
        site: String,
    ) {
        if (original.header("Sec-Fetch-Dest") == null) builder.header("Sec-Fetch-Dest", dest)
        if (original.header("Sec-Fetch-Mode") == null) builder.header("Sec-Fetch-Mode", mode)
        if (original.header("Sec-Fetch-Site") == null) builder.header("Sec-Fetch-Site", site)
    }
}
