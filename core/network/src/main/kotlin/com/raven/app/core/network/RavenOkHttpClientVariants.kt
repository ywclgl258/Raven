package com.raven.app.core.network

import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteSessionStore
import java.net.Proxy
import java.util.concurrent.TimeUnit
import okhttp3.Cache
import okhttp3.CookieJar
import okhttp3.OkHttpClient

/**
 * Pre-built [OkHttpClient] variants for [RavenOkHttpPool], sharing ONE [ConnectionPool],
 * ONE [Dispatcher], [Ipv4FirstDns], and [SystemProxySelector] via the [sharedBase] client.
 *
 * Strictly satisfies the zero per-request `OkHttpClient.newBuilder().build()` invariant:
 * every client variant (including no-redirect and no-cookie variants) is constructed once here.
 */
internal class RavenOkHttpClientVariants(
    sharedBase: OkHttpClient,
    val httpCache: Cache?,
    cookieJar: SiteCookieJar,
    mediaRedirectCache: MediaRedirectCache,
    siteRegistryProvider: () -> SiteRegistry,
    sessionStoreProvider: () -> SiteSessionStore,
    imageDispatcher: okhttp3.Dispatcher = sharedBase.dispatcher,
) {
    private val publicHttp = PublicHttpTransport(sharedBase, httpCache != null, sessions = sessionStoreProvider)

    // Update and backup requests use the same transport pool but carry no site session or decorators.
    val externalApiClient: OkHttpClient = sharedBase.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .followSslRedirects(false)
        .addInterceptor(publicHttp)
        .build()

    val externalDownloadClient: OkHttpClient = externalApiClient.newBuilder()
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .build()

    private val credentialGuard = CrossHostCredentialGuardInterceptor(siteRegistryProvider, sessionStoreProvider)
    private val mediaPublicHttp = PublicHttpTransport(sharedBase, httpCache != null, mediaRedirectCache, sessionStoreProvider)

    /**
     * Outermost application interceptor on every cookie-bearing client: captures the account
     * auth epoch before the call leaves so [SiteCookieJar.saveFromResponse] can reject a
     * `Set-Cookie` that races a logout (NET-09). Must stay FIRST in the interceptor list — OkHttp's
     * application chain (and therefore its cookie JarBridge callbacks) runs inside it.
     */
    private val cookieEpochGuard = SiteCookieEpochInterceptor(sessionStoreProvider, siteRegistryProvider)

    /** Standard HTML/document browsing client (5s connect, 12s read, 25s call, 32 MiB HTTP cache). */
    val pageClient: OkHttpClient = sharedBase.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .cookieJar(cookieJar)
        .cache(httpCache)
        .addInterceptor(cookieEpochGuard)
        .addInterceptor(SiteRequestHeaderInterceptor(SiteRequestKind.PAGE, siteRegistryProvider))
        .addInterceptor(publicHttp)
        .addNetworkInterceptor(credentialGuard)
        .build()

    val apiClient: OkHttpClient = sharedBase.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .cookieJar(cookieJar)
        .cache(httpCache)
        .addInterceptor(cookieEpochGuard)
        .addInterceptor(SiteRequestHeaderInterceptor(SiteRequestKind.API, siteRegistryProvider))
        .addInterceptor(publicHttp)
        .addNetworkInterceptor(credentialGuard)
        .build()

    /**
     * Gallery and cover image client with a 30s read stall timeout and no total call timeout.
     * Image caches belong to Coil and the gallery reader. Account cookies stay out of this client.
     */
    val imageClient: OkHttpClient = sharedBase.newBuilder()
        .dispatcher(imageDispatcher)
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .cookieJar(CookieJar.NO_COOKIES)
        .cache(null)
        .addInterceptor(SiteRequestHeaderInterceptor(SiteRequestKind.IMAGE, siteRegistryProvider))
        .addInterceptor(SiteImageTransportUnwrapInterceptor(siteRegistryProvider))
        .addInterceptor(publicHttp)
        .addNetworkInterceptor(SiteImageRedirectGuard)
        .addNetworkInterceptor(credentialGuard)
        .build()

    /**
     * Streaming & download media client: no call timeout, 30s read timeout, no HTTP cache,
     * integrated [MediaRedirectCache] (application + network interceptors) and `<video>` fetch shape.
     *
     * [SiteRequestHeaderInterceptor] attaches origin-scoped `Referer`, `User-Agent`, and
     * `extraMediaHeaders` before [MediaRedirectCache] can rewrite a request to a CDN URL.
     */
    val mediaClient: OkHttpClient = sharedBase.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .cookieJar(cookieJar)
        .cache(null)
        .addInterceptor(cookieEpochGuard)
        .addInterceptor(SiteRequestHeaderInterceptor(SiteRequestKind.MEDIA, siteRegistryProvider))
        .addInterceptor(mediaRedirectCache.interceptor)
        .addInterceptor(mediaPublicHttp)
        .addNetworkInterceptor(mediaRedirectCache.networkInterceptor)
        .addNetworkInterceptor(credentialGuard)
        .build()

    /**
     * Dedicated LAN DLNA/UPnP casting client: strictly no redirects, no cookies, direct LAN
     * socket (`Proxy.NO_PROXY`), short timeouts, and zero site header decoration.
     */
    val lanClient: OkHttpClient = sharedBase.newBuilder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .callTimeout(8, TimeUnit.SECONDS)
        .cookieJar(CookieJar.NO_COOKIES)
        .cache(null)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .proxy(Proxy.NO_PROXY)
        .build()

    /**
     * Fast mirror & connectivity probe client: short timeouts (3s/4s/5s), zero cookies,
     * no cache, no automatic redirects, no retry on connection failure.
     */
    val probeClient: OkHttpClient = sharedBase.newBuilder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.SECONDS)
        .cookieJar(CookieJar.NO_COOKIES)
        .cache(null)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .addInterceptor(SiteRequestHeaderInterceptor(SiteRequestKind.PROBE, siteRegistryProvider))
        .addInterceptor(publicHttp)
        .build()

    val pageNoRetryClient: OkHttpClient = pageClient.newBuilder()
        .retryOnConnectionFailure(false)
        .cache(null)
        .build()

    val apiNoRetryClient: OkHttpClient = apiClient.newBuilder()
        .retryOnConnectionFailure(false)
        .cache(null)
        .build()

    val pageNoRedirectClient: OkHttpClient = pageNoRetryClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    val apiNoRedirectClient: OkHttpClient = apiNoRetryClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .addNetworkInterceptor(SiteSingleExchangeGuard)
        .build()

    val pageNoCookieClient: OkHttpClient = pageClient.newBuilder()
        .cookieJar(CookieJar.NO_COOKIES)
        .build()

    val pageNoCookieNoRedirectClient: OkHttpClient = pageNoRedirectClient.newBuilder()
        .cookieJar(CookieJar.NO_COOKIES)
        .build()

    val apiNoCookieClient: OkHttpClient = apiClient.newBuilder()
        .cookieJar(CookieJar.NO_COOKIES)
        .build()

    val apiNoCookieNoRedirectClient: OkHttpClient = apiNoRedirectClient.newBuilder()
        .cookieJar(CookieJar.NO_COOKIES)
        .build()

    val imageNoRetryClient: OkHttpClient = imageClient.newBuilder()
        .retryOnConnectionFailure(false)
        .build()

    val imageNoRedirectClient: OkHttpClient = imageNoRetryClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    val mediaNoRetryClient: OkHttpClient = mediaClient.newBuilder()
        .retryOnConnectionFailure(false)
        .build()

    val mediaNoCookieNoRetryClient: OkHttpClient = mediaNoRetryClient.newBuilder()
        .cookieJar(CookieJar.NO_COOKIES)
        .build()

    val mediaNoRedirectClient: OkHttpClient = mediaNoRetryClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    val mediaNoCookieClient: OkHttpClient = mediaClient.newBuilder()
        .cookieJar(CookieJar.NO_COOKIES)
        .build()

    val mediaNoCookieNoRedirectClient: OkHttpClient = mediaNoRedirectClient.newBuilder()
        .cookieJar(CookieJar.NO_COOKIES)
        .build()

    val pageNoCookieNoRetryClient: OkHttpClient = pageNoRetryClient.newBuilder()
        .cookieJar(CookieJar.NO_COOKIES)
        .build()

    val apiNoCookieNoRetryClient: OkHttpClient = apiNoRetryClient.newBuilder()
        .cookieJar(CookieJar.NO_COOKIES)
        .build()

    val probeFollowRedirectsClient: OkHttpClient = probeClient.newBuilder()
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    companion object {
        const val HTTP_CACHE_SIZE_BYTES: Long = 32L * 1024 * 1024
    }
}
