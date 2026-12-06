package com.raven.app.core.network

import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.sitespi.ChallengeSession
import com.raven.app.core.sitespi.DEFAULT_ACCEPT_LANGUAGE
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteAuthCancelledException
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteSessionStore
import java.util.Locale
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.BufferedSink

/**
 * Request tag carried on OkHttp [Request] instances so interceptors always know the exact
 * owning [SiteId] even for rotating external media CDNs (e.g., Everia) or shared CDNs (EH/EX).
 */
data class SiteRequestTag(
    val siteId: SiteId? = null,
    val siteRequest: SiteHttpRequest? = null,
)

private fun sameOrigin(first: HttpUrl, second: HttpUrl): Boolean =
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

/**
 * Shared OkHttp application interceptor that injects per-site `User-Agent`, `Referer`,
 * `AuthProvider.decorateRequestHeaders`, and browser/media shape headers strictly on allowed hosts.
 *
 * Security invariant: `Authorization` and `Cookie` headers produced by plugins are NEVER attached
 * to hosts outside [SiteDescriptor.matchesRequestHost] (media CDNs and update servers stay
 * strictly credential-free).
 */
internal class SiteRequestHeaderInterceptor(
    private val defaultKind: SiteRequestKind,
    private val siteRegistryProvider: () -> SiteRegistry,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val host = original.url.host
        val tag = original.tag(SiteRequestTag::class.java)
        val registry = siteRegistryProvider()
        val plugin: SitePlugin? = tag?.siteId?.let { registry.get(it) }
            ?: registry.findForMediaHost(host)
        val descriptor = plugin?.descriptor
        val effectiveKind = tag?.siteRequest?.kind ?: defaultKind
        // Candidate login handshakes must be self-contained: the caller supplies its own Cookie
        // header and NO stored credential or site decoration is added on top of it.
        val isolated = tag?.siteRequest?.sessionScope == RequestSessionScope.ISOLATED

        val builder = original.newBuilder()

        // Cloudflare rejects a blank User-Agent; always guarantee a non-blank UA.
        if (original.header("User-Agent") == null) {
            val ua = descriptor?.networkProfile?.userAgent?.takeIf { it.isNotBlank() }
                ?: SiteNetworkProfile.DEFAULT_MOBILE_UA
            builder.header("User-Agent", ua)
        }

        if (plugin != null && descriptor != null) {
            if (original.header("Referer") == null) {
                BrowserHeaders.resolveReferer(descriptor, effectiveKind)?.let { referer ->
                    builder.header("Referer", referer)
                }
            }

            // Attach site-specific headers (e.g. Iwara Origin/x-site & Bearer on apiHosts)
            val isExplicitSiteTag = tag?.siteId == plugin.id
            val isAllowedForSiteHeaders = !isolated && (descriptor.matchesMediaHost(host) || isExplicitSiteTag)
            if (isAllowedForSiteHeaders) {
                val siteReq = tag?.siteRequest ?: SiteHttpRequest(
                    url = original.url.toString(),
                    siteId = plugin.id,
                    method = when (original.method.uppercase()) {
                        "POST" -> SiteHttpMethod.POST
                        "HEAD" -> SiteHttpMethod.HEAD
                        else -> SiteHttpMethod.GET
                    },
                    kind = effectiveKind,
                )
                val decorated = decorateWithinInterceptor(plugin, siteReq, host)
                val allowAuthCredentials = isExplicitSiteTag && descriptor.matchesRequestHost(host) &&
                    effectiveKind != SiteRequestKind.PROBE &&
                    (effectiveKind != SiteRequestKind.IMAGE || plugin.authProvider.requiresAuthGate)
                for ((name, value) in decorated) {
                    val isCredentialHeader = CrossHostCredentialGuardInterceptor.isCredentialHeader(name)
                    if (isCredentialHeader && !allowAuthCredentials) {
                        continue
                    }
                    if (original.header(name) == null) {
                        builder.header(name, value)
                    }
                }
            }

            if (effectiveKind == SiteRequestKind.MEDIA || effectiveKind == SiteRequestKind.IMAGE) {
                val extraMediaHeaders = plugin.mediaTransportHook.extraMediaHeaders(original.url.toString())
                for ((name, value) in extraMediaHeaders) {
                    if (CrossHostCredentialGuardInterceptor.isCredentialHeader(name)) continue
                    if (original.header(name) == null) {
                        builder.header(name, value)
                    }
                }
            }

            BrowserHeaders.applyBrowserShape(builder, original, descriptor, effectiveKind)
        } else if (effectiveKind == SiteRequestKind.MEDIA) {
            BrowserHeaders.applyMediaShape(builder, fetchSite = "cross-site")
        }

        return chain.proceed(builder.build())
    }

    /**
     * Runs a plugin's header decoration inside the interceptor chain.
     *
     * Plugins guard their own credential headers with an `authEpoch` check and historically threw
     * `SiteException.Cancelled` from here. A checked exception escaping an [Interceptor] is not an
     * [java.io.IOException], so OkHttp's dispatcher and every caller written around
     * `catch (IOException)` (Coil 3 fetchers, Media3 datasources, download workers) would see an
     * unrelated failure and lose cancellation semantics. Convert it to
     * [SiteAuthCancelledException] (an IOException) so the request fails cleanly; `:core:network`
     * maps it back to `SiteException.Cancelled` at the adapter boundary.
     */
    private fun decorateWithinInterceptor(
        plugin: SitePlugin,
        request: SiteHttpRequest,
        host: String,
    ): Map<String, String> = try {
        plugin.authProvider.decorateRequestHeaders(request, host)
    } catch (e: SiteAuthCancelledException) {
        throw e
    } catch (e: SiteException) {
        // Only IOException may travel through an OkHttp interceptor without destabilising the call.
        // Cancellation becomes its own IOException subtype; every other typed failure is carried as
        // an IOException preserving the original as cause, which SiteHttpErrorMapper unwraps.
        if (e is SiteException.Cancelled) {
            throw SiteAuthCancelledException(e.message.orEmpty(), siteId = e.siteId ?: plugin.id)
        }
        throw java.io.IOException(e.message.orEmpty(), e)
    }
}

/** Confines credentials and image referers to their allowed destinations on each network hop. */
internal class CrossHostCredentialGuardInterceptor(
    private val siteRegistryProvider: () -> SiteRegistry,
    private val sessionStoreProvider: () -> SiteSessionStore,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val original = chain.call().request()
        val tag = original.tag(SiteRequestTag::class.java)
        val siteId = tag?.siteId
        val siteRequest = tag?.siteRequest
        val onOriginalOrigin = sameOrigin(request.url, original.url)
        val hasCredentials = CREDENTIAL_HEADERS.any { request.header(it) != null }
        val referer = request.header("Referer")
        val safeReferer = if (referer != null && siteRequest?.kind == SiteRequestKind.IMAGE) {
            imageRefererForTarget(referer, request.url)
        } else referer

        val registry = siteId?.let { siteRegistryProvider() }
        val descriptor = siteId?.let { registry?.get(it)?.descriptor }
        val isolated = siteRequest?.sessionScope == RequestSessionScope.ISOLATED
        val hopHost = request.url.host
        val allowAccountHeaders = if (siteId == null) onOriginalOrigin else {
            hasCredentials && descriptor?.matchesRequestHost(original.url.host) == true &&
                (descriptor.matchesRequestHost(hopHost) || registry?.findForHost(hopHost)?.id?.accountId == siteId.accountId) &&
                (isolated || isCurrentEpoch(siteId.accountId, siteRequest?.authEpoch))
        }

        val managesChallenge = descriptor?.hasCapability(SiteCapability.CHALLENGE_VERIFICATION) == true
        val clearance = if (siteId != null && onOriginalOrigin && managesChallenge && !isolated &&
            siteRequest?.kind != SiteRequestKind.PROBE && descriptor.matchesMediaHost(hopHost)
        ) challengeFor(siteId, request.url) else null
        val currentCookie = request.header("Cookie").takeIf { allowAccountHeaders }
        val cookie = if (managesChallenge && !isolated) challengeCookieHeader(currentCookie, clearance?.clearanceCookie) else currentCookie
        val stripCredentials = hasCredentials && !allowAccountHeaders

        if (!stripCredentials && safeReferer == referer && cookie == currentCookie && clearance == null) {
            return chain.proceed(request)
        }
        return chain.proceed(
            request.newBuilder().apply {
                if (stripCredentials) CREDENTIAL_HEADERS.forEach(::removeHeader)
                if (cookie != currentCookie) replaceOrRemoveHeader("Cookie", cookie)
                if (safeReferer != referer) replaceOrRemoveHeader("Referer", safeReferer)
                if (clearance != null) applyChallengeHeaders(this, clearance)
            }.build(),
        )
    }
    private fun okhttp3.Request.Builder.replaceOrRemoveHeader(name: String, value: String?) =
        if (value == null) removeHeader(name) else header(name, value)

    private fun isCurrentEpoch(accountId: SiteId, requestEpoch: Long?): Boolean {
        val epoch = requestEpoch ?: SiteCookieEpochScope.epochFor(accountId) ?: return true
        return runCatching { sessionStoreProvider().authEpoch(accountId) }.getOrNull() == epoch
    }

    private fun challengeFor(siteId: SiteId, target: HttpUrl): ChallengeSession? {
        if (!target.isHttps) return null
        val session = sessionStoreProvider().getChallengeSession(siteId)?.takeIf { it.isValid() } ?: return null
        val issuer = session.issuingOrigin?.toHttpUrlOrNull() ?: return null
        return session.takeIf {
            sameOrigin(issuer, target) && issuer.encodedPath == "/" && issuer.encodedQuery == null &&
                issuer.fragment == null && issuer.username.isEmpty() && issuer.password.isEmpty()
        }
    }

    private fun challengeCookieHeader(existing: String?, clearance: String?): String? {
        if (existing == null && clearance == null) return null
        return buildString {
            existing?.splitToSequence(';')?.forEach { segment ->
                val pair = segment.trim()
                if (pair.isNotEmpty() && !pair.substringBefore('=').trim().equals(ChallengeSession.COOKIE_NAME, true)) {
                    if (isNotEmpty()) append("; ")
                    append(pair)
                }
            }
            if (clearance != null) {
                if (isNotEmpty()) append("; ")
                append(ChallengeSession.COOKIE_NAME).append('=').append(clearance)
            }
        }.ifEmpty { null }
    }

    companion object {
        fun isCredentialHeader(name: String): Boolean = CREDENTIAL_HEADERS.any { it.equals(name, ignoreCase = true) }

        private val CREDENTIAL_HEADERS = listOf(
            "Authorization",
            "Cookie",
            "Proxy-Authorization",
            "X-Auth-Token",
            "X-Api-Key",
            "X-Access-Token",
            "X-Csrf-Token",
        )
    }
}

/**
 * Transparently unwraps encrypted image responses (e.g., Manwa2 AES-CBC CDN images)
 * via [com.raven.app.core.sitespi.MediaTransportHook] for both Coil cover loads and
 * gallery reader downloads, without hard-coding any site ID.
 */
internal class SiteImageTransportUnwrapInterceptor(
    private val siteRegistryProvider: () -> SiteRegistry,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val response = chain.proceed(request)
        if (!request.method.equals("GET", ignoreCase = true) || !response.isSuccessful) {
            return response
        }

        val urlString = request.url.toString()
        val registry = siteRegistryProvider()
        val tag = request.tag(SiteRequestTag::class.java)
        val plugin = tag?.siteId?.let { registry.get(it) }
            ?: registry.findForMediaHost(request.url.host)
            ?: return response

        val hook = plugin.mediaTransportHook
        if (!hook.requiresFullResponseUnwrap(urlString)) {
            return response
        }

        val body = response.body
        val contentLength = body.contentLength()
        if (contentLength > MAX_IMAGE_UNWRAP_BYTES) {
            return response
        }
        val originalContentType = body.contentType()
        val rawBytes = readBoundedBytes(body, MAX_IMAGE_UNWRAP_BYTES)

        val unwrapped = hook.unwrapMediaBytes(urlString, rawBytes)
        return if (unwrapped != null) {
            val resolvedType = unwrapped.contentType.toMediaTypeOrNull() ?: originalContentType
            response.newBuilder()
                .removeHeader("Content-Length")
                .removeHeader("Content-Encoding")
                .header("Content-Type", unwrapped.contentType)
                .body(unwrapped.bytes.toResponseBody(resolvedType))
                .build()
        } else {
            response.newBuilder()
                .body(rawBytes.toResponseBody(originalContentType))
                .build()
        }
    }

    private fun readBoundedBytes(body: okhttp3.ResponseBody, maxBytes: Long): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8_192)
        var total = 0L
        body.byteStream().use { stream ->
            while (true) {
                val n = stream.read(buf)
                if (n < 0) break
                total += n
                if (total > maxBytes) {
                    throw java.io.IOException("图片响应体超过解包上限 ($maxBytes bytes)")
                }
                out.write(buf, 0, n)
            }
        }
        return out.toByteArray()
    }

    companion object {
        private const val MAX_IMAGE_UNWRAP_BYTES: Long = 32L * 1024L * 1024L
    }
}
