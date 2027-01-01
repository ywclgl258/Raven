package com.raven.app.core.network

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteException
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

/** The same header plan is used by the native client and the OkHttp application interceptor. */
internal class SiteRequestHeaderInterceptor(
    private val defaultKind: SiteRequestKind,
    private val siteRegistryProvider: () -> SiteRegistry,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val kind = original.tag(SiteRequestTag::class.java)?.siteRequest?.kind ?: defaultKind
        val (request, timeout) = original.withSiteHeaders(siteRegistryProvider(), kind, chain.readTimeoutMillis())
        val transport = if (timeout > 0) chain.withReadTimeout(timeout, TimeUnit.MILLISECONDS) else chain
        return transport.proceed(request)
    }
}

internal fun Request.withSiteHeaders(
    registry: SiteRegistry,
    kind: SiteRequestKind,
    readTimeout: Int,
): Pair<Request, Int> {
    val tag = tag(SiteRequestTag::class.java)
    val plugin = tag?.siteId?.let { registry.record(it) } ?: registry.findForMediaHost(url.host)
    val descriptor = plugin?.descriptor
    val activeHost = plugin?.hostRouter?.diagnostics()?.activeHost
    val plan = BrowserHeaders.plan(
        BrowserHeaders.facts(this, descriptor, kind, tag?.siteRequest?.timeoutMs, readTimeout, activeHost),
    )
    val builder = newBuilder()
    plan.applyDefaults(builder, this, descriptor, activeHost)
    if (plugin != null) {
        applySiteHeaders(builder, plugin, tag, kind)
        if (plan.mediaHook) applyMediaHeaders(builder, this, plugin)
    }
    plan.applyShape(builder, this)
    return builder.build() to plan.readTimeout
}

private fun Request.applySiteHeaders(
    builder: Request.Builder,
    plugin: SitePlugin,
    tag: SiteRequestTag?,
    kind: SiteRequestKind,
) {
    val policy = tag?.siteRequest
    val tagged = tag?.siteId == plugin.id
    val image = kind == SiteRequestKind.IMAGE
    val (decorate, allowCredentials) = checkNotNull(RustParsers.request(657, {
        text("DECORATE")
        flag(policy?.sessionScope == RequestSessionScope.ISOLATED)
        flag(tagged)
        flag(plugin.descriptor.matchesMediaHost(url.host))
        flag(plugin.descriptor.matchesRequestHost(url.host))
        flag(kind == SiteRequestKind.PROBE)
        flag(image)
        flag(image && plugin.authProvider.requiresAuthGate)
    }) { flag() to flag() }) { "Rust site header policy unavailable" }
    if (!decorate) return
    val siteRequest = policy ?: SiteHttpRequest(
        url = url.toString(),
        siteId = plugin.id,
        method = SiteHttpMethod.entries.firstOrNull { it.name == method } ?: SiteHttpMethod.GET,
        kind = kind,
    )
    for ((name, value) in decorateWithinInterceptor(plugin, siteRequest, url.host)) {
        if (!allowCredentials && CrossHostCredentialGuardInterceptor.isCredentialHeader(name)) continue
        if (header(name) == null) builder.header(name, value)
    }
}

/** Media transport hooks may add non-credential headers for CDN hosts. */
private fun applyMediaHeaders(
    builder: Request.Builder,
    original: Request,
    plugin: SitePlugin,
) {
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
