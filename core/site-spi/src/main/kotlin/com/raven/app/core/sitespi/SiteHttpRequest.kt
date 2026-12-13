package com.raven.app.core.sitespi

import com.raven.app.core.model.SiteId

/** Immutable description of one outgoing site request. */
@kotlinx.serialization.Serializable
data class SiteHttpRequest(
    val url: String,
    val siteId: SiteId? = null,
    val method: SiteHttpMethod = SiteHttpMethod.GET,
    val kind: SiteRequestKind = SiteRequestKind.PAGE,
    val headers: Map<String, String> = emptyMap(),
    val body: ByteArray? = null,
    val contentType: String? = null,
    val followRedirects: Boolean = true,
    val allowCookies: Boolean = true,
    val allowCache: Boolean = true,
    val allowRetry: Boolean = true,
    val rangeHeader: String? = null,
    val authEpoch: Long? = null,
    val timeoutMs: Long? = null,
    /**
     * Cookie/credential scope for this single request.
     *
     * [RequestSessionScope.ISOLATED] means "never read or write the site's cookie jar and never
     * attach stored credentials": the plugin supplies its own `Cookie` header for a candidate
     * login handshake, and any `Set-Cookie` in the response is discarded instead of being merged
     * into the vault. That keeps a failed/partial login attempt from polluting (and bumping the
     * epoch of) the currently signed-in session.
     */
    val sessionScope: RequestSessionScope = RequestSessionScope.SITE,
    /** Optional body cap for requests whose response differs from the default for [kind]. */
    val maxResponseBytes: Long? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SiteHttpRequest) return false
        return url == other.url &&
            siteId == other.siteId &&
            method == other.method &&
            kind == other.kind &&
            headers == other.headers &&
            body.contentEquals(other.body) &&
            contentType == other.contentType &&
            followRedirects == other.followRedirects &&
            allowCookies == other.allowCookies &&
            allowCache == other.allowCache &&
            allowRetry == other.allowRetry &&
            rangeHeader == other.rangeHeader &&
            authEpoch == other.authEpoch &&
            timeoutMs == other.timeoutMs &&
            sessionScope == other.sessionScope &&
            maxResponseBytes == other.maxResponseBytes
    }

    override fun hashCode(): Int {
        var result = url.hashCode()
        result = 31 * result + (siteId?.hashCode() ?: 0)
        result = 31 * result + method.hashCode()
        result = 31 * result + kind.hashCode()
        result = 31 * result + headers.hashCode()
        result = 31 * result + (body?.contentHashCode() ?: 0)
        result = 31 * result + (contentType?.hashCode() ?: 0)
        result = 31 * result + followRedirects.hashCode()
        result = 31 * result + allowCookies.hashCode()
        result = 31 * result + allowCache.hashCode()
        result = 31 * result + allowRetry.hashCode()
        result = 31 * result + (rangeHeader?.hashCode() ?: 0)
        result = 31 * result + (authEpoch?.hashCode() ?: 0)
        result = 31 * result + (timeoutMs?.hashCode() ?: 0)
        result = 31 * result + sessionScope.hashCode()
        result = 31 * result + (maxResponseBytes?.hashCode() ?: 0)
        return result
    }
}
