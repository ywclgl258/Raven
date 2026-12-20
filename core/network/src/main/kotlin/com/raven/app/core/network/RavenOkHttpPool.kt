package com.raven.app.core.network

import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
import java.io.File
import okhttp3.Cache
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.OkHttpClient

/**
 * Pre-built pool of specialized [OkHttpClient] instances sharing ONE [ConnectionPool],
 * ONE [Dispatcher], [Ipv4FirstDns], and [SystemProxySelector].
 *
 * Strictly satisfies the zero per-request `OkHttpClient.newBuilder().build()` invariant:
 * every client variant (including no-redirect and no-cookie variants) is constructed once here.
 * Variant construction lives in [RavenOkHttpClientVariants]; this class is the stable public facade
 * and the single place that creates the shared base client.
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
) {
    private val httpCache: Cache? = cacheDir?.let { Cache(it, HTTP_CACHE_SIZE_BYTES) }

    private val sharedBase: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(connectionPool)
        .dispatcher(dispatcher)
        .dns(dns)
        .proxySelector(proxySelector)
        .eventListenerFactory(peerTracker.eventListenerFactory())
        .build()

    private val variants = RavenOkHttpClientVariants(
        sharedBase = sharedBase,
        httpCache = httpCache,
        cookieJar = cookieJar,
        mediaRedirectCache = mediaRedirectCache,
        siteRegistryProvider = siteRegistryProvider,
        sessionStoreProvider = sessionStoreProvider,
        imageDispatcher = imageDispatcher,
    )

    val signedSiteClient: OkHttpClient = signedOriginClient(sharedBase, siteRegistryProvider)

    fun siteOriginCalls(delegate: Call.Factory): Call.Factory =
        SignedOriginCalls(delegate, signedSiteClient, siteRegistryProvider)

    val externalApiClient: OkHttpClient get() = variants.externalApiClient
    val externalDownloadClient: OkHttpClient get() = variants.externalDownloadClient
    val pageClient: OkHttpClient get() = variants.pageClient
    val apiClient: OkHttpClient get() = variants.apiClient
    val imageClient: OkHttpClient get() = variants.imageClient
    val mediaClient: OkHttpClient get() = variants.mediaClient
    val lanClient: OkHttpClient get() = variants.lanClient
    val probeClient: OkHttpClient get() = variants.probeClient

    /** Selects the exact pre-built [OkHttpClient] matching [request] without allocating any client. */
    fun clientFor(request: SiteHttpRequest): OkHttpClient = variants.selectClient(request)

    fun evictIdleConnections() {
        connectionPool.evictAll()
    }

    /**
     * Drops every cached PAGE/API response body.
     *
     * The OkHttp cache is keyed by URL only, so it cannot distinguish "this page rendered for
     * account A" from "for account B". On any account change (login / logout / import) full
     * eviction is the safe action; account-scoped requests additionally bypass the cache entirely
     * (see `SiteHttpClient.buildOkHttpRequest`).
     */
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
