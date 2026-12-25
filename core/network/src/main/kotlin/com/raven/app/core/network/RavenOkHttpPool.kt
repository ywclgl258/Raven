package com.raven.app.core.network

import com.raven.app.core.common.NativeHttpBridge
import com.raven.app.core.sitespi.CopyAppProtocol
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
import java.io.File
import okhttp3.ConnectionPool
import okhttp3.CookieJar
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

/**
 * Pre-built pool of specialized [RavenHttpClient] instances sharing ONE [RavenHttpCache],
 * [Ipv4FirstDns], [SystemProxySelector], and [PeerTracker].
 *
 * Zero `OkHttpClient` instances are created or used here; all sockets, TLS handshakes, and
 * HTTP streams execute inside Rust via `NativeHttpBridge`.
 */
class RavenOkHttpPool(
    cacheDir: File?,
    val connectionPool: ConnectionPool,
    val dispatcher: Dispatcher,
    val dns: Dns,
    val proxySelector: SystemProxySelector,
    val cookieJar: SiteCookieJar,
    val mediaRedirectCache: MediaRedirectCache,
    val peerTracker: PeerTracker,
    private val siteRegistryProvider: () -> SiteRegistry,
    sessionStoreProvider: () -> SiteSessionStore,
    val imageDispatcher: Dispatcher = createTunedDispatcher(),
    networkMonitor: NetworkMonitor? = null,
) {
    private val copyNetwork = networkMonitor?.copyNetwork
    private val httpCache: RavenHttpCache? = cacheDir?.let { RavenHttpCache(it, HTTP_CACHE_SIZE_BYTES) }

    private val sharedBase: RavenHttpClient = RavenHttpClient(
        dns = dns,
        proxySelector = proxySelector,
        peerTracker = peerTracker,
        siteRegistryProvider = siteRegistryProvider,
        sessionStoreProvider = sessionStoreProvider,
    )

    private val variants = RavenOkHttpClientVariants(
        sharedBase = sharedBase,
        httpCache = httpCache,
        cookieJar = cookieJar,
        mediaRedirectCache = mediaRedirectCache,
        siteRegistryProvider = siteRegistryProvider,
        sessionStoreProvider = sessionStoreProvider,
    )

    val signedSiteClient: RavenHttpClient = signedOriginClient(sharedBase, siteRegistryProvider)

    fun siteOriginCalls(delegate: RavenHttpClient): RavenHttpClient {
        val registry = siteRegistryProvider
        val signed = signedSiteClient
        return object : RavenHttpClient(
            connectTimeoutMillis = delegate.connectTimeoutMillis,
            readTimeoutMillis = delegate.readTimeoutMillis,
            callTimeoutMillis = delegate.callTimeoutMillis,
            followRedirects = delegate.followRedirects,
            followSslRedirects = delegate.followSslRedirects,
            retryOnConnectionFailure = delegate.retryOnConnectionFailure,
            cookieJar = delegate.cookieJar,
            cache = delegate.cache,
            dns = delegate.dns,
            proxySelector = delegate.proxySelector,
            proxy = delegate.proxy,
            trustManager = delegate.trustManager,
            peerTracker = delegate.peerTracker,
            mediaRedirectCache = delegate.mediaRedirectCache,
            siteRegistryProvider = delegate.siteRegistryProvider,
            sessionStoreProvider = delegate.sessionStoreProvider,
            defaultKind = delegate.defaultKind,
            isolated = delegate.isolated,
            networkHandle = delegate.networkHandle,
            directRouteClosed = delegate.directRouteClosed,
            directRouteOnly = delegate.directRouteOnly,
            signedOriginGuard = delegate.signedOriginGuard,
            credentialGuard = delegate.credentialGuard,
            cookieEpochGuard = delegate.cookieEpochGuard,
            unwrapImages = delegate.unwrapImages,
            imageRedirectGuard = delegate.imageRedirectGuard,
            singleExchangeGuard = delegate.singleExchangeGuard,
            lanMode = delegate.lanMode,
            publicOnly = delegate.publicOnly,
        ) {
            override fun executeCall(call: RavenHttpCall): okhttp3.Response {
                val request = call.originalRequest
                val (target, outgoing) = routeSignedOriginRequest(delegate, signed, registry, request)
                val routed = if (target !== signed && copyNetwork != null) {
                    val site = outgoing.tag(SiteRequestTag::class.java)?.siteId
                    copyNetwork.route(target, site, outgoing.url)
                } else {
                    target
                }
                val inner = routed.open(outgoing, call.effectiveTimeoutMs(0).takeIf { it > 0L })
                return inner.execute()
            }
        }
    }

    val externalApiClient: RavenHttpClient get() = variants.externalApiClient
    val externalDownloadClient: RavenHttpClient get() = variants.externalDownloadClient
    val pageClient: RavenHttpClient get() = variants.pageClient
    val apiClient: RavenHttpClient get() = variants.apiClient
    val imageClient: RavenHttpClient get() = variants.imageClient
    val mediaClient: RavenHttpClient get() = variants.mediaClient
    val lanClient: RavenHttpClient get() = variants.lanClient
    val probeClient: RavenHttpClient get() = variants.probeClient

    private val routes = variants.routes()

    fun clientFor(request: SiteHttpRequest): RavenHttpClient = clientFor(request, request.plan().client)

    internal fun clientFor(request: SiteHttpRequest, route: String): RavenHttpClient {
        val client = routes.getValue(route)
        check(request.followRedirects || !client.followRedirects)
        check(request.allowRetry || !client.retryOnConnectionFailure)
        check(
            (request.allowCookies && request.sessionScope == RequestSessionScope.SITE) ||
                client.cookieJar === CookieJar.NO_COOKIES,
        )
        if (copyNetwork == null || !copyNetwork.enabled.value || !CopyAppProtocol.supportsDirectRouting(request.siteId)) {
            return client
        }
        val url = request.url.toHttpUrlOrNull() ?: return client
        return copyNetwork.route(client, request.siteId, url)
    }

    fun evictIdleConnections() {
        connectionPool.evictAll()
        NativeHttpBridge.evictIdle()
    }

    fun evictHttpCache() {
        variants.httpCache?.evictAll()
    }

    companion object {
        const val HTTP_CACHE_SIZE_BYTES: Long = RavenOkHttpClientVariants.HTTP_CACHE_SIZE_BYTES
        const val DEFAULT_MAX_REQUESTS: Int = 64
        const val DEFAULT_MAX_REQUESTS_PER_HOST: Int = 8

        fun createTunedDispatcher(): Dispatcher = Dispatcher().apply {
            maxRequests = DEFAULT_MAX_REQUESTS
            maxRequestsPerHost = DEFAULT_MAX_REQUESTS_PER_HOST
        }
    }
}
