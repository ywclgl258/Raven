package com.raven.app.core.network

import android.os.SystemClock
import android.util.Log

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.common.log.LogRedactor
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AccountDispatchGuard
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.MirrorProbePlan
import com.raven.app.core.sitespi.MirrorProbeResponse
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SitePacingPolicy
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteSessionStore
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext

/**
 * Production implementation of [HttpClientAdapter] (`:core:site-spi`).
 *
 * - Runs [HostPacer] in the suspend coroutine layer BEFORE dispatching OkHttp calls (zero `Thread.sleep`).
 * - Verifies `request.authEpoch` against [SiteSessionStore] before and after execution so stale
 *   authenticated requests (e.g. Iwara subscriptions after logout/login) abort cleanly.
 * - Routes through pre-built shared clients in [RavenOkHttpPool] (incl. [MediaRedirectCache] on
 *   `MEDIA` requests and strict host-scoped headers/cookies).
 * - Maps transport & TLS errors to typed [SiteException] (`TlsError`, `Network`, `Cancelled`)
 *   while returning [SiteHttpResponse] for HTTP status inspection by site plugins, and provides
 *   [executeChecked] for full HTTP-status -> [SiteException] throwing semantics.
 */
private const val NET_LOG_TAG: String = "RavenNet"
private const val MAX_RATE_LIMIT_COOLDOWN_MS: Long = 15L * 60L * 1_000L

class SiteHttpClient(
    private val okHttpPool: RavenOkHttpPool,
    private val hostPacer: HostPacer,
    private val sessionStore: SiteSessionStore,
    private val networkMonitor: NetworkMonitor,
    private val rateLimitLog: RateLimitLog,
    private val siteRegistryProvider: () -> SiteRegistry,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers(),
    private val errorReporter: SiteErrorReporter? = null,
    private val rotationMonitor: SiteRotationMonitor? = null,
) : HttpClientAdapter {

    constructor(
        okHttpPool: RavenOkHttpPool,
        hostPacer: HostPacer,
        sessionStore: SiteSessionStore,
        networkMonitor: NetworkMonitor,
        rateLimitLog: RateLimitLog,
        siteRegistry: SiteRegistry,
        dispatchers: AppDispatchers = DefaultAppDispatchers(),
        errorReporter: SiteErrorReporter? = null,
        rotationMonitor: SiteRotationMonitor? = null,
    ) : this(
        okHttpPool = okHttpPool,
        hostPacer = hostPacer,
        sessionStore = sessionStore,
        networkMonitor = networkMonitor,
        rateLimitLog = rateLimitLog,
        siteRegistryProvider = { siteRegistry },
        dispatchers = dispatchers,
        errorReporter = errorReporter,
        rotationMonitor = rotationMonitor,
    )

    override fun currentRouteKey(urls: List<String>): String = networkMonitor.currentRouteKey(urls)

    override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse = execute(request, checkChallenge = null)

    override suspend fun probePublicMirrors(
        plan: MirrorProbePlan,
        requests: List<SiteHttpRequest>,
        parseOp: Int,
        prefix: ByteArray,
        suffix: ByteArray,
    ): MirrorProbeResponse? {
        if (!RustParsers.available || currentCoroutineContext()[AccountDispatchGuard] != null) return null
        val site = requests.firstOrNull()?.siteId?.takeIf { it.isLive } ?: return null
        val registry = siteRegistryProvider()
        val plugin = registry.get(site) ?: return null
        if (plugin.authProvider !== AuthProvider.None || !plan.accepts(requests, plugin)) return null
        val urls = requests.map { it.url }
        val epoch = sessionStore.authEpoch(site.accountId)
        val challengeEpoch = sessionStore.challengeEpoch(site)
        fun current() = registry.get(site) === plugin && site !in registry.catalog.value.signedOrigins &&
            !sessionStore.hasSession(site) && sessionStore.getChallengeSession(site) == null &&
            sessionStore.challengeEpoch(site) == challengeEpoch &&
            sessionStore.authEpoch(site.accountId) == epoch && plan.routeKey == currentRouteKey(urls)
        if (!current()) return null
        // PROBE is the only kind exempt from HostPacer. PAGE/API still reserve
        // their start slots individually through execute().
        val result = withContext(dispatchers.io) {
            try {
                fetchMirrorProbes(plan, requests, parseOp, prefix, suffix, okHttpPool.peerTracker, ::current) { context ->
                    preparePublicProbes(context, requests, okHttpPool, sessionStore)
                }
            } catch (failure: IOException) {
                throw SiteHttpErrorMapper.fromThrowable(failure, site)
            }
        } ?: return null
        if (!current()) throw SiteException.Cancelled("探测期间网络或会话已变更", site)
        val host = plan.hosts[result.attempted.last()]
        handleResponse(result.page.response, site, host, plugin, null)
        return result
    }

    override suspend fun fetchAndParse(
        request: SiteHttpRequest,
        parseOp: Int,
        bodyMode: Int,
        parsePrefix: ByteArray,
        parseSuffix: ByteArray,
        parseArgument: Long,
        parseLimit: Int,
        parseAscending: Boolean,
    ): com.raven.app.core.sitespi.SiteParsedResponse? {
        val site = request.siteId ?: return null
        if (!RustParsers.available || !site.isLive || !request.isPublicParseCandidate()) return null
        val registry = siteRegistryProvider()
        if (registry.get(site) == null || site in registry.catalog.value.signedOrigins ||
            sessionStore.hasSession(site) || sessionStore.getChallengeSession(site) != null
        ) return null

        val parser = PublicStreamParser(
            parseOp, bodyMode, parsePrefix, parseSuffix, parseArgument, parseLimit, parseAscending,
        )
        val response = execute(request, checkChallenge = null, parser = parser)
        return com.raven.app.core.sitespi.SiteParsedResponse(response, parser.frame)
    }

    private suspend fun execute(
        request: SiteHttpRequest,
        checkChallenge: Boolean?,
        parser: PublicStreamParser? = null,
    ): SiteHttpResponse {
        val logging = Log.isLoggable(NET_LOG_TAG, Log.DEBUG)
        val startedAt = SystemClock.elapsedRealtime()
        val safeUrl = LogRedactor.redactUrl(request.url)
        if (logging) {
            Log.d(NET_LOG_TAG, "→ ${request.kind} ${request.method} $safeUrl")
        }
        val httpUrl = request.url.toHttpUrlOrNull()
            ?: throw SiteException.Network("无效的请求地址：$safeUrl", siteId = request.siteId)

        val registry = siteRegistryProvider()
        val plugin = registry.forRequest(request.siteId, httpUrl.host)
        val effectiveSiteId = request.siteId ?: plugin?.id
        val pacingPolicy = plugin?.pacingPolicy ?: SitePacingPolicy.Default

        verifyAuthEpoch(request.authEpoch, effectiveSiteId)

        // Suspend coroutine rate pacing BEFORE entering OkHttp (ZERO Thread.sleep!).
        hostPacer.paceForRequest(
            host = httpUrl.host,
            encodedPath = httpUrl.encodedPath,
            request = request,
            descriptor = plugin?.descriptor,
            pacingPolicy = pacingPolicy,
        )

        // Re-check authEpoch in case session changed while waiting in HostPacer.
        verifyAuthEpoch(request.authEpoch, effectiveSiteId)

        val response = withContext(dispatchers.io) {
            try {
                currentCoroutineContext()[AccountDispatchGuard]?.check()
                executeSiteCallCancellable(
                    okHttpPool, request, httpUrl.toString(), sessionStore,
                    signed = effectiveSiteId in registry.catalog.value.signedOrigins,
                    parser = parser,
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (se: SiteException) {
                if (plugin != null) errorReporter?.recordSiteFailure(plugin, se, httpUrl.host)
                throw se
            } catch (e: Exception) {
                if (logging) {
                    Log.d(NET_LOG_TAG, "✗ ${SystemClock.elapsedRealtime() - startedAt}ms $safeUrl :: ${e.javaClass.simpleName}: ${LogRedactor.redact(e.message.orEmpty())}")
                }
                RavenLog.w(NET_LOG_TAG, "✗ ${request.kind} ${request.method} $safeUrl :: ${e.javaClass.simpleName}", e)
                val error = SiteHttpErrorMapper.fromThrowable(e, effectiveSiteId)
                if (plugin != null) errorReporter?.recordSiteFailure(plugin, error, httpUrl.host)
                throw error
            }
        }
        if (logging) {
            Log.d(NET_LOG_TAG, "← ${response.code} ${SystemClock.elapsedRealtime() - startedAt}ms $safeUrl")
        }

        // Reject stale authenticated response if session epoch mutated in flight.
        verifyAuthEpoch(request.authEpoch, effectiveSiteId)

        handleResponse(response, request.siteId, httpUrl.host, plugin, checkChallenge)
        if (request.kind == SiteRequestKind.PAGE && response.code in 200..299 && plugin != null && effectiveSiteId != null) {
            val observed = rotationMonitor?.observe(
                siteId = effectiveSiteId,
                requestHost = httpUrl.host,
                finalUrl = response.finalUrl,
                knownHosts = plugin.hostRouter.candidateHosts(),
            )
            if (observed?.isKnownMirror == true) {
                plugin.hostRouter.reportHostSuccess(observed.toHost, currentRouteKey(listOf("https://${observed.toHost}")))
            }
        }
        return response
    }

    private suspend fun handleResponse(
        response: SiteHttpResponse,
        site: SiteId?,
        host: String,
        plugin: SitePlugin?,
        checkChallenge: Boolean?,
    ) {
        val action = responsePlan(response.code, checkChallenge, plugin != null && errorReporter != null)
        if (action.penalize) {
            val retryLabel = response.retryAfterSeconds?.let { "${it}s" } ?: "default"
            rateLimitLog.record(host, "HTTP 429 (Retry-After=$retryLabel)")
            val cooldownMs = rateLimitCooldownMs(host, response.retryAfterSeconds, plugin?.pacingPolicy ?: SitePacingPolicy.Default)
            hostPacer.penalize(host, cooldownMs)
            if (Log.isLoggable(NET_LOG_TAG, Log.DEBUG)) {
                Log.d(NET_LOG_TAG, "Host $host cooling down for ${cooldownMs}ms after HTTP 429")
            }
            RavenLog.w(NET_LOG_TAG, "HTTP 429 host=$host cooldown=${cooldownMs}ms Retry-After=$retryLabel")
        }

        if (action.raise || action.report) {
            val error = SiteHttpErrorMapper.errorFor(action, response, site)
            if (error != null) {
                if (action.report && plugin != null && errorReporter != null) {
                    errorReporter.recordSiteFailure(
                        plugin, error, host, response.finalUrl.toHttpUrlOrNull()?.host, response.code,
                    )
                }
                if (action.raise) throw error
            }
        }
    }

    internal fun rateLimitCooldownMs(
        host: String,
        retryAfterSeconds: Long?,
        pacingPolicy: SitePacingPolicy = SitePacingPolicy.Default,
    ): Long {
        return checkNotNull(RustParsers.request(43, {
            long(pacingPolicy.rateLimitCooldownMs)
            flag(retryAfterSeconds != null)
            retryAfterSeconds?.let { long(it) }
        }) {
            long().also { require(it in 0..MAX_RATE_LIMIT_COOLDOWN_MS) }
        }) { "Rust rate limit cooldown (op 43) unavailable" }
    }

    /**
     * Executes [request] and throws a typed [SiteException] (`RateLimited`, `AuthRequired`,
     * `Forbidden`, `NotFound`, `QuotaExceeded`, `Network`) if the HTTP response is non-2xx
     * (or an anti-bot challenge when [checkChallenge] is true).
     */
    suspend fun executeChecked(
        request: SiteHttpRequest,
        checkChallenge: Boolean = false,
    ): SiteHttpResponse = execute(request, checkChallenge)

    private fun verifyAuthEpoch(expectedEpoch: Long?, siteId: SiteId?) {
        if (expectedEpoch == null || siteId == null) return
        // Shared accounts (EH/EX) write to ONE bucket, so the guard must compare against the
        // account identity. Comparing EXHENTAI against its own (never-mutated) counter would
        // silently let a post-logout EX request through.
        val accountId = siteId.accountId
        val current = sessionStore.authEpoch(accountId)
        if (current != expectedEpoch) {
            throw SiteException.Cancelled(
                message = "会话状态已变更 (${accountId.value}: expected=$expectedEpoch, actual=$current)",
                siteId = siteId,
            )
        }
    }

    companion object {
        private const val MAX_TEXT_RESPONSE_BYTES: Long = 16L * 1024L * 1024L
        private const val MAX_BINARY_RESPONSE_BYTES: Long = 32L * 1024L * 1024L

        internal fun maxResponseBytesFor(kind: SiteRequestKind): Long = when (kind) {
            SiteRequestKind.IMAGE, SiteRequestKind.MEDIA -> MAX_BINARY_RESPONSE_BYTES
            SiteRequestKind.PAGE, SiteRequestKind.API, SiteRequestKind.PROBE -> MAX_TEXT_RESPONSE_BYTES
        }
    }
}
