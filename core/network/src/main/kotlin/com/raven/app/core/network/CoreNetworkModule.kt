package com.raven.app.core.network

import android.app.ActivityManager
import android.content.Context
import android.os.StatFs
import coil3.ImageLoader
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.security.SessionVault
import com.raven.app.core.sitespi.BackupMediaCdnPolicy
import com.raven.app.core.sitespi.ChallengeHtmlTransport
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.CoroutineScope
import okhttp3.ConnectionPool
import okhttp3.CookieJar
import okhttp3.Dispatcher
import okhttp3.Dns
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module
import org.koin.dsl.bind
import org.koin.dsl.module
import java.io.File
import java.net.ProxySelector
import java.util.concurrent.TimeUnit

/**
 * Koin DI module for `:core:network`.
 *
 * Provides shared coroutine dispatchers/scope, IPv4-first DNS, system proxy selector,
 * [NetworkMonitor], non-blocking [HostPacer], [MediaRedirectCache], encrypted [SiteCookieJar],
 * pre-built named [OkHttpClient] pool ([NetworkQualifiers.PAGE], [NetworkQualifiers.API],
 * [NetworkQualifiers.IMAGE], [NetworkQualifiers.MEDIA], [NetworkQualifiers.PROBE]),
 * [SiteHttpClient] (bound as [HttpClientAdapter]), single Coil 3 [ImageLoader], and [NetworkDiagnostics].
 *
 * Uses lazy `{ get<SiteRegistry>() }` providers so site plugins depending on [HttpClientAdapter]
 * initialize cleanly without circular DI cycles.
 */
val coreNetworkModule: Module = module {
    single<AppDispatchers> { DefaultAppDispatchers() }
    single { ApplicationScope(dispatchers = get()) } bind CoroutineScope::class
    single<CoroutineScope>(NetworkQualifiers.APPLICATION_SCOPE) { get<ApplicationScope>() }

    single { ConfigurableDohDns(context = androidContext()) }
    single {
        val doh = get<ConfigurableDohDns>()
        Ipv4FirstDns(delegate = doh).also { dns ->
            doh.setOnPresetChanged {
                dns.invalidateAll()
                getOrNull<NetworkMonitor>()?.invalidateRoute()
            }
        }
    } bind Dns::class
    single { SiteRotationMonitor() }
    single { ImageLoadStats() }
    single { MirrorLatencyWeightedSelector() }
    single { BackupMediaCdnPolicy { get<NetworkMonitor>().backupMediaCdnEnabled.value } }
    single { SystemProxySelector() } bind ProxySelector::class
    single { RateLimitLog() }
    single { PeerTracker() }
    single { HostPacer() }

    single { ConnectionPool(24, 5, TimeUnit.MINUTES) }
    single<Dispatcher> { RavenOkHttpPool.createTunedDispatcher() }

    single {
        MediaRedirectCache(
            eligible = { url -> get<SiteRegistry>().isRegisteredSiteHost(url.host) },
            rateLimitLog = get(),
            // Signed CDN URLs are minted per account: bind each entry to the owning account and the
            // epoch it was resolved under so a logout/login can never replay the old account's URL.
            accountResolver = { url -> get<SiteRegistry>().findForHost(url.host)?.id },
            credentialEpochProvider = { accounts -> get<SessionVault>().authEpoch(accounts) },
        )
    }

    single {
        SiteCookieJar(
            sessionStore = get(),
            siteRegistryProvider = { get<SiteRegistry>() },
        ).apply {
            // Account switch / logout invalidates every media URL minted for that account.
            onAccountChanged = { accountId ->
                // Signed media URLs and personalized PAGE/API bodies from the previous account
                // must never be replayed after a login/logout/import.
                get<MediaRedirectCache>().invalidateForSite(accountId)
                get<RavenOkHttpPool>().evictHttpCache()
            }
        }
    } bind CookieJar::class

    // Plugins mutate credentials directly through SiteSessionStore (login / import / logout), so the
    // vault's epoch is the authoritative signal: every move drops account-derived caches. The app
    // resolves this binding at startup to attach the listener without Koin eager-init AndroidContext
    // requirements in JVM graph tests.
    single {
        SessionCacheInvalidationBinding(
            sessionVault = get(),
            mediaRedirectCache = get(),
            okHttpPool = get(),
        )
    }

    single {
        val redirectCache = get<MediaRedirectCache>()
        val dns = get<Dns>()
        NetworkMonitor(
            context = androidContext(),
            proxySelector = get(),
            connectionPool = get(),
        ).apply {
            addRouteInvalidationListener {
                redirectCache.clear()
                (dns as? Ipv4FirstDns)?.invalidateAll()
                getOrNull<SiteConnectionWarmer>()?.invalidateAll()
            }
        }
    }

    single {
        RavenOkHttpPool(
            cacheDir = File(androidContext().cacheDir, "http"),
            networkMonitor = get(),
            connectionPool = get(),
            dispatcher = get(),
            dns = get(),
            proxySelector = get(),
            cookieJar = get(),
            mediaRedirectCache = get(),
            peerTracker = get(),
            siteRegistryProvider = { get<SiteRegistry>() },
            sessionStoreProvider = { get<SiteSessionStore>() },
        )
    }

    single<RavenHttpClient>(NetworkQualifiers.PAGE) { get<RavenOkHttpPool>().pageClient }
    single<RavenHttpClient>(NetworkQualifiers.API) { get<RavenOkHttpPool>().apiClient }
    single<RavenHttpClient>(NetworkQualifiers.IMAGE) { get<RavenOkHttpPool>().imageClient }
    single<RavenHttpClient>(NetworkQualifiers.MEDIA) { get<RavenOkHttpPool>().mediaClient }
    single<RavenHttpClient>(NetworkQualifiers.PROBE) { get<RavenOkHttpPool>().probeClient }
    single<RavenHttpClient>(NetworkQualifiers.LAN) { get<RavenOkHttpPool>().lanClient }

    single {
        SiteHttpClient(
            okHttpPool = get(),
            hostPacer = get(),
            sessionStore = get(),
            networkMonitor = get(),
            rateLimitLog = get(),
            siteRegistryProvider = { get<SiteRegistry>() },
            dispatchers = get(),
            errorReporter = getOrNull(),
            rotationMonitor = get(),
        )
    }

    // Challenge-aware wrapper: lazy session invalidation + optional WebView HTML fallback.
    // The transport binding is contributed by :feature:settings and resolved lazily so JVM tools
    // and tests that load only :core:network simply get `null`.
    single<HttpClientAdapter> {
        ChallengeFallbackHttpClient(
            delegate = get<SiteHttpClient>(),
            sessionStore = get(),
            siteRegistryProvider = { get<SiteRegistry>() },
            transportProvider = { getOrNull<ChallengeHtmlTransport>() },
        )
    }

    single {
        val context = androidContext()
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memoryCacheBytes = RavenImageLoaderFactory.resolveMemoryCacheBytes(
            memoryClassMb = activityManager?.memoryClass ?: 0,
            isLowRamDevice = activityManager?.isLowRamDevice ?: true,
        )
        // Size the cache from space already free, excluding reclaimable app caches.
        val availableBytes = try {
            StatFs(context.cacheDir.path).availableBytes
        } catch (error: IllegalArgumentException) {
            RavenLog.w("ImageCache", "Cannot query cache storage, using minimum budget", error)
            0L
        }
        val diskCacheBytes = RavenImageLoaderFactory.resolveDiskCacheBytes(availableBytes)
        RavenImageLoaderFactory(
            context = context,
            imageHttpClient = get(NetworkQualifiers.IMAGE),
            originCalls = get<RavenOkHttpPool>()::siteOriginCalls,
            siteRegistryProvider = { get<SiteRegistry>() },
            memoryCacheBytes = memoryCacheBytes,
            diskCacheBytes = diskCacheBytes,
            imageLoadStats = get(),
        )
    }

    single<ImageLoader> { get<RavenImageLoaderFactory>().create() }

    single {
        SiteConnectionWarmer(
            dns = get(),
            networkMonitor = get(),
            probeClient = get(NetworkQualifiers.PROBE),
            siteRegistryProvider = { get<SiteRegistry>() },
            dispatchers = get(),
        )
    }

    single {
        NetworkDiagnostics(
            httpClient = get(),
            networkMonitor = get(),
            proxySelector = get(),
            peerTracker = get(),
            hostPacer = get(),
            mediaRedirectCache = get(),
            siteRegistryProvider = { get<SiteRegistry>() },
            rotationMonitor = get(),
            dohDns = get(),
            imageLoadStats = get(),
            weightedSelector = get(),
        )
    }
}
