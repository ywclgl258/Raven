package com.raven.app.core.network

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteAuthCancelledException
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteRequestKind
import java.util.concurrent.TimeUnit
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response

/**
 * Shared OkHttp application interceptor that injects per-site `User-Agent`, `Referer`,
 * `AuthProvider.decorateRequestHeaders`, and browser/media shape headers strictly on allowed hosts.
 *
 * Security invariant: `Authorization` and `Cookie` headers produced by plugins are NEVER attached
 * to hosts outside [com.raven.app.core.model.SiteDescriptor.matchesRequestHost] (media CDNs and
 * update servers stay strictly credential-free).
 *
 * Each header family is applied by its own private step so the interceptor body stays a short
 * sequence of calls rather than one long conditional tree.
 */
internal class SiteRequestHeaderInterceptor(
    private val defaultKind: SiteRequestKind,
    private val siteRegistryProvider: () -> SiteRegistry,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val host = original.url.host
        val tag = original.tag(SiteRequestTag::class.java)
        val plugin = resolvePlugin(tag, host)
        val descriptor = plugin?.descriptor
        val effectiveKind = tag?.siteRequest?.kind ?: defaultKind
        // Candidate login handshakes must be self-contained: the caller supplies its own Cookie
        // header and NO stored credential or site decoration is added on top of it.
        val isolated = tag?.siteRequest?.sessionScope == RequestSessionScope.ISOLATED

        val builder = original.newBuilder()
        applyUserAgent(builder, original, descriptor)
        if (plugin != null && descriptor != null) {
            applyReferer(builder, original, descriptor, effectiveKind)
            applySiteHeaders(builder, original, plugin, descriptor, tag, host, effectiveKind, isolated)
            applyMediaHeaders(builder, original, plugin, effectiveKind)
            BrowserHeaders.applyBrowserShape(builder, original, descriptor, effectiveKind)
        } else if (effectiveKind == SiteRequestKind.MEDIA) {
            BrowserHeaders.applyMediaShape(builder, fetchSite = "cross-site")
        }
        val timeout = tag?.siteRequest?.timeoutMs
        val transport = if (effectiveKind == SiteRequestKind.PAGE && timeout != null && timeout > chain.readTimeoutMillis()) {
            chain.withReadTimeout(timeout.coerceAtMost(40_000L).toInt(), TimeUnit.MILLISECONDS)
        } else chain
        return transport.proceed(builder.build())
    }

    private fun resolvePlugin(tag: SiteRequestTag?, host: String): SitePlugin? {
        val registry = siteRegistryProvider()
        val tagged = tag?.siteId?.let { registry.record(it) }
        return tagged ?: registry.findForMediaHost(host)
    }

    /** Cloudflare rejects a blank User-Agent; always guarantee a non-blank UA. */
    private fun applyUserAgent(
        builder: Request.Builder,
        original: Request,
        descriptor: com.raven.app.core.model.SiteDescriptor?,
    ) {
        if (original.header("User-Agent") != null) return
        val ua = descriptor?.networkProfile?.userAgent?.takeIf { it.isNotBlank() }
            ?: SiteNetworkProfile.DEFAULT_MOBILE_UA
        builder.header("User-Agent", ua)
    }

    private fun applyReferer(
        builder: Request.Builder,
        original: Request,
        descriptor: com.raven.app.core.model.SiteDescriptor,
        effectiveKind: SiteRequestKind,
    ) {
        if (original.header("Referer") != null) return
        val referer = BrowserHeaders.resolveReferer(descriptor, effectiveKind) ?: return
        builder.header("Referer", referer)
    }

    /** Attaches site-specific headers (e.g. Iwara Origin/x-site & Bearer on apiHosts). */
    private fun applySiteHeaders(
        builder: Request.Builder,
        original: Request,
        plugin: SitePlugin,
        descriptor: com.raven.app.core.model.SiteDescriptor,
        tag: SiteRequestTag?,
        host: String,
        effectiveKind: SiteRequestKind,
        isolated: Boolean,
    ) {
        val isExplicitSiteTag = tag?.siteId == plugin.id
        val isAllowedForSiteHeaders = !isolated && (descriptor.matchesMediaHost(host) || isExplicitSiteTag)
        if (!isAllowedForSiteHeaders) return

        val siteReq = tag?.siteRequest ?: SiteHttpRequest(
            url = original.url.toString(),
            siteId = plugin.id,
            method = httpMethodOf(original.method),
            kind = effectiveKind,
        )
        val allowAuthCredentials = isExplicitSiteTag && descriptor.matchesRequestHost(host) &&
            effectiveKind != SiteRequestKind.PROBE &&
            (effectiveKind != SiteRequestKind.IMAGE || plugin.authProvider.requiresAuthGate)
        for ((name, value) in decorateWithinInterceptor(plugin, siteReq, host)) {
            if (CrossHostCredentialGuardInterceptor.isCredentialHeader(name) && !allowAuthCredentials) {
                continue
            }
            if (original.header(name) == null) {
                builder.header(name, value)
            }
        }
    }

    /** Media transport hooks may add non-credential headers for CDN hosts. */
    private fun applyMediaHeaders(
        builder: Request.Builder,
        original: Request,
        plugin: SitePlugin,
        effectiveKind: SiteRequestKind,
    ) {
        if (effectiveKind != SiteRequestKind.MEDIA && effectiveKind != SiteRequestKind.IMAGE) return
        val extraMediaHeaders = plugin.mediaTransportHook.extraMediaHeaders(original.url.toString())
        for ((name, value) in extraMediaHeaders) {
            if (CrossHostCredentialGuardInterceptor.isCredentialHeader(name)) continue
            if (original.header(name) == null) {
                builder.header(name, value)
            }
        }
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

private fun httpMethodOf(rawMethod: String): SiteHttpMethod = when (rawMethod.uppercase()) {
    "POST" -> SiteHttpMethod.POST
    "HEAD" -> SiteHttpMethod.HEAD
    else -> SiteHttpMethod.GET
}
