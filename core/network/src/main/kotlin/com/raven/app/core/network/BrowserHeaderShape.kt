package com.raven.app.core.network

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.sitespi.DEFAULT_ACCEPT_LANGUAGE
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRequestKind
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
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
 * (e.g., Iwara `/user/login`).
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

    // No site identity, request URL or actual header value is part of this key.
    // Only plans without a caller-specific timeout can be shared across requests.
    private val sharedPlans = ConcurrentHashMap<Facts, Plan>()

    internal data class Facts(
        val kind: SiteRequestKind,
        val known: Boolean,
        val apiHost: Boolean,
        val imagePath: Boolean,
        val relation: String,
        val customAgent: Boolean,
        val pageReferer: Boolean,
        val mediaReferer: Boolean,
        val base: Boolean,
        val timeout: Long,
        val readTimeout: Int,
    )

    internal data class Plan(
        val customAgent: Boolean,
        val referer: Int,
        val mediaHook: Boolean,
        val readTimeout: Int,
        val language: Boolean,
        val forceMedia: Boolean,
        val upgrade: Boolean,
        val accept: String,
        val destination: String,
        val mode: String,
        val site: String,
    ) {
        fun applyDefaults(builder: Request.Builder, original: Request, descriptor: SiteDescriptor?) {
            val profile = descriptor?.networkProfile
            if (original.header("User-Agent") == null) {
                val ua = if (customAgent) profile?.userAgent else null
                builder.header("User-Agent", ua?.takeIf(String::isNotBlank) ?: SiteNetworkProfile.DEFAULT_MOBILE_UA)
            }
            if (descriptor == null || original.header("Referer") != null) return
            val selected = when (referer) {
                1 -> "${descriptor.baseUrl}/"
                2 -> descriptor.networkProfile.referer
                3 -> descriptor.networkProfile.mediaReferer
                else -> return
            }
            builder.header("Referer", selected)
        }

        fun applyShape(builder: Request.Builder, original: Request) {
            if (accept.isEmpty()) return
            fun set(name: String, value: String) {
                if (forceMedia || original.header(name) == null) builder.header(name, value)
            }
            set("Accept", accept)
            set("Sec-Fetch-Dest", destination)
            set("Sec-Fetch-Mode", mode)
            set("Sec-Fetch-Site", site)
            if (forceMedia) {
                builder.removeHeader("Upgrade-Insecure-Requests").removeHeader("Sec-Fetch-User")
            } else if (upgrade) {
                set("Upgrade-Insecure-Requests", "1")
            }
            if (language && original.header("Accept-Language") == null) {
                builder.header("Accept-Language", ACCEPT_LANGUAGE)
            }
        }
    }

    internal fun facts(
        original: Request,
        descriptor: SiteDescriptor?,
        kind: SiteRequestKind,
        timeout: Long? = null,
        readTimeout: Int = 0,
    ): Facts {
        val host = original.url.host
        val profile = descriptor?.networkProfile
        val apiHost = profile?.apiHosts?.any { it.equals(host, ignoreCase = true) } == true
        val imagePath = (kind == SiteRequestKind.PAGE || kind == SiteRequestKind.PROBE) &&
            !apiHost && isImagePath(original.url.encodedPath)
        // A document always uses same-origin. Other shapes rely on OkHttp's
        // Public Suffix List and the effective referer, both kept in the host.
        val relation = when {
            descriptor == null -> "cross-site"
            !imagePath && !apiHost && (kind == SiteRequestKind.PAGE || kind == SiteRequestKind.PROBE) -> "same-origin"
            else -> resolveFetchSite(descriptor, host, original.header("Referer") ?: resolveReferer(descriptor, kind))
        }
        return Facts(
            kind, descriptor != null, apiHost, imagePath, relation,
            !profile?.userAgent.isNullOrBlank(), !profile?.referer.isNullOrBlank(),
            !profile?.mediaReferer.isNullOrBlank(), !descriptor?.defaultHost.isNullOrBlank(),
            timeout ?: 0L, if (timeout == null) 0 else readTimeout,
        )
    }

    internal fun plan(input: Facts): Plan {
        if (!RustParsers.available) return kotlinPlan(input)
        if (input.timeout != 0L || input.readTimeout != 0) return nativePlan(input) ?: kotlinPlan(input)
        return sharedPlans[input] ?: nativePlan(input)?.also { sharedPlans.putIfAbsent(input, it) } ?: kotlinPlan(input)
    }

    internal fun nativePlan(input: Facts): Plan? = RustParsers.request(610, {
        text(input.kind.name)
        flag(input.known)
        flag(input.apiHost)
        flag(input.imagePath)
        flag(input.relation == "same-origin")
        flag(input.relation == "same-site")
        flag(input.customAgent)
        flag(input.pageReferer)
        flag(input.mediaReferer)
        flag(input.base)
        long(input.timeout)
        int(input.readTimeout)
    }) {
        val plan = Plan(flag(), int(), flag(), int(), flag(), flag(), flag(), text(), text(), text(), text())
        require(plan.referer in 0..3 && (plan.referer == 0 || input.known))
        require(plan.readTimeout == 0 || (input.kind == SiteRequestKind.PAGE &&
            plan.readTimeout in 1..40_000 && plan.readTimeout.toLong() <= input.timeout))
        require(plan.forceMedia == (input.kind == SiteRequestKind.MEDIA))
        require(plan.accept in setOf("", ACCEPT_API, ACCEPT_DOCUMENT, ACCEPT_IMAGE, "*/*"))
        require(plan.destination in setOf("", "video", "document", "empty", "image"))
        require(plan.mode in setOf("", "no-cors", "navigate", "cors"))
        require(plan.site in setOf("", "same-origin", "same-site", "cross-site"))
        plan
    }

    internal fun kotlinPlan(input: Facts): Plan = with(input) {
        val media = kind == SiteRequestKind.MEDIA
        val hook = known && (media || kind == SiteRequestKind.IMAGE)
        val source = when {
            !known -> 0
            hook && mediaReferer -> 3
            pageReferer -> 2
            base -> 1
            else -> 0
        }
        val override = if (kind == SiteRequestKind.PAGE && timeout > readTimeout) {
            timeout.coerceAtMost(40_000L).toInt()
        } else 0
        fun shape(accept: String, dest: String, mode: String, site: String = relation) = Plan(
            known && customAgent, source, hook, override, known, media, dest == "document", accept, dest, mode, site,
        )
        when {
            media -> shape("*/*", "video", "no-cors", if (known) relation else "cross-site")
            !known -> shape("", "", "", "")
            kind == SiteRequestKind.API || apiHost -> shape(ACCEPT_API, "empty", "cors")
            kind == SiteRequestKind.IMAGE || imagePath -> shape(ACCEPT_IMAGE, "image", "no-cors")
            else -> shape(ACCEPT_DOCUMENT, "document", "navigate", "same-origin")
        }
    }

    fun applyBrowserShape(
        builder: Request.Builder,
        original: Request,
        descriptor: SiteDescriptor,
        kind: SiteRequestKind,
    ) {
        plan(facts(original, descriptor, kind)).applyShape(builder, original)
    }
}
