package com.raven.app.core.network

import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteSessionStore
import okhttp3.CookieJar

/**
 * Pre-built [RavenHttpClient] variants for [RavenOkHttpPool], sharing ONE [RavenHttpCache],
 * [Ipv4FirstDns], [SystemProxySelector], and [PeerTracker] via the [sharedBase] client.
 *
 * Every client variant (including no-redirect and no-cookie variants) is constructed once here;
 * every actual socket, TLS handshake, and HTTP stream executes in Rust via `NativeHttpBridge`.
 */
internal class RavenOkHttpClientVariants(
    sharedBase: RavenHttpClient,
    val httpCache: RavenHttpCache?,
    cookieJar: SiteCookieJar,
    mediaRedirectCache: MediaRedirectCache,
    siteRegistryProvider: () -> SiteRegistry,
    sessionStoreProvider: () -> SiteSessionStore,
) {
    val externalApiClient: RavenHttpClient = sharedBase.copy(
        connectTimeoutMillis = 5_000,
        readTimeoutMillis = 15_000,
        callTimeoutMillis = 25_000,
        followSslRedirects = false,
        cookieJar = CookieJar.NO_COOKIES,
        cache = null,
    )

    val externalDownloadClient: RavenHttpClient = externalApiClient.copy(
        readTimeoutMillis = 30_000,
        callTimeoutMillis = 0,
    )

    val pageClient: RavenHttpClient = sharedBase.copy(
        connectTimeoutMillis = 5_000,
        readTimeoutMillis = 12_000,
        callTimeoutMillis = 25_000,
        cookieJar = cookieJar,
        cache = httpCache,
        defaultKind = SiteRequestKind.PAGE,
        cookieEpochGuard = true,
        credentialGuard = true,
        siteRegistryProvider = siteRegistryProvider,
        sessionStoreProvider = sessionStoreProvider,
    )

    val apiClient: RavenHttpClient = sharedBase.copy(
        connectTimeoutMillis = 5_000,
        readTimeoutMillis = 15_000,
        callTimeoutMillis = 25_000,
        cookieJar = cookieJar,
        cache = httpCache,
        defaultKind = SiteRequestKind.API,
        cookieEpochGuard = true,
        credentialGuard = true,
        siteRegistryProvider = siteRegistryProvider,
        sessionStoreProvider = sessionStoreProvider,
    )

    val imageClient: RavenHttpClient = sharedBase.copy(
        connectTimeoutMillis = 5_000,
        readTimeoutMillis = 30_000,
        callTimeoutMillis = 0,
        cookieJar = CookieJar.NO_COOKIES,
        cache = null,
        defaultKind = SiteRequestKind.IMAGE,
        unwrapImages = true,
        imageRedirectGuard = true,
        credentialGuard = true,
        siteRegistryProvider = siteRegistryProvider,
        sessionStoreProvider = sessionStoreProvider,
    )

    val mediaClient: RavenHttpClient = sharedBase.copy(
        connectTimeoutMillis = 5_000,
        readTimeoutMillis = 30_000,
        callTimeoutMillis = 0,
        cookieJar = cookieJar,
        cache = null,
        defaultKind = SiteRequestKind.MEDIA,
        mediaRedirectCache = mediaRedirectCache,
        cookieEpochGuard = true,
        credentialGuard = true,
        siteRegistryProvider = siteRegistryProvider,
        sessionStoreProvider = sessionStoreProvider,
    )

    val lanClient: RavenHttpClient = sharedBase.copy(
        connectTimeoutMillis = 3_000,
        readTimeoutMillis = 5_000,
        callTimeoutMillis = 8_000,
        cookieJar = CookieJar.NO_COOKIES,
        cache = null,
        followRedirects = false,
        followSslRedirects = false,
        retryOnConnectionFailure = false,
        proxy = java.net.Proxy.NO_PROXY,
        lanMode = true,
    )

    val probeClient: RavenHttpClient = sharedBase.copy(
        connectTimeoutMillis = 3_000,
        readTimeoutMillis = 4_000,
        callTimeoutMillis = 5_000,
        cookieJar = CookieJar.NO_COOKIES,
        cache = null,
        followRedirects = false,
        followSslRedirects = false,
        retryOnConnectionFailure = false,
        defaultKind = SiteRequestKind.PROBE,
        siteRegistryProvider = siteRegistryProvider,
        sessionStoreProvider = sessionStoreProvider,
    )

    val pageNoRetryClient: RavenHttpClient = pageClient.copy(retryOnConnectionFailure = false, cache = null)
    val apiNoRetryClient: RavenHttpClient = apiClient.copy(retryOnConnectionFailure = false, cache = null)
    val pageNoRedirectClient: RavenHttpClient = pageNoRetryClient.copy(followRedirects = false, followSslRedirects = false)
    val apiNoRedirectClient: RavenHttpClient = apiNoRetryClient.copy(
        followRedirects = false,
        followSslRedirects = false,
        singleExchangeGuard = true,
    )
    val pageNoCookieClient: RavenHttpClient = pageClient.copy(cookieJar = CookieJar.NO_COOKIES)
    val pageNoCookieNoRedirectClient: RavenHttpClient = pageNoRedirectClient.copy(cookieJar = CookieJar.NO_COOKIES)
    val apiNoCookieClient: RavenHttpClient = apiClient.copy(cookieJar = CookieJar.NO_COOKIES)
    val apiNoCookieNoRedirectClient: RavenHttpClient = apiNoRedirectClient.copy(cookieJar = CookieJar.NO_COOKIES)
    val imageNoRetryClient: RavenHttpClient = imageClient.copy(retryOnConnectionFailure = false)
    val imageNoRedirectClient: RavenHttpClient = imageNoRetryClient.copy(followRedirects = false, followSslRedirects = false)
    val mediaNoRetryClient: RavenHttpClient = mediaClient.copy(retryOnConnectionFailure = false)
    val mediaNoCookieNoRetryClient: RavenHttpClient = mediaNoRetryClient.copy(cookieJar = CookieJar.NO_COOKIES)
    val mediaNoRedirectClient: RavenHttpClient = mediaNoRetryClient.copy(followRedirects = false, followSslRedirects = false)
    val mediaNoCookieClient: RavenHttpClient = mediaClient.copy(cookieJar = CookieJar.NO_COOKIES)
    val mediaNoCookieNoRedirectClient: RavenHttpClient = mediaNoRedirectClient.copy(cookieJar = CookieJar.NO_COOKIES)
    val pageNoCookieNoRetryClient: RavenHttpClient = pageNoRetryClient.copy(cookieJar = CookieJar.NO_COOKIES)
    val apiNoCookieNoRetryClient: RavenHttpClient = apiNoRetryClient.copy(cookieJar = CookieJar.NO_COOKIES)
    val probeFollowRedirectsClient: RavenHttpClient = probeClient.copy(followRedirects = true, followSslRedirects = true)

    companion object {
        const val HTTP_CACHE_SIZE_BYTES: Long = 32L * 1024L * 1024L
    }
}
