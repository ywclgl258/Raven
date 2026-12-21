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
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SitePacingPolicy
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteSessionStore
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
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
private const val DEFAULT_RATE_LIMIT_COOLDOWN_MS: Long = SitePacingPolicy.DEFAULT_RATE_LIMIT_COOLDOWN_MS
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
    ) : this(
        okHttpPool = okHttpPool,
        hostPacer = hostPacer,
        sessionStore = sessionStore,
        networkMonitor = networkMonitor,
        rateLimitLog = rateLimitLog,
        siteRegistryProvider = { siteRegistry },
        dispatchers = dispatchers,
        errorReporter = errorReporter,
    )

    override fun currentRouteKey(urls: List<String>): String = networkMonitor.currentRouteKey(urls)

    override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse = execute(request, checkChallenge = null)

    private suspend fun execute(request: SiteHttpRequest, checkChallenge: Boolean?): SiteHttpResponse {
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
            kind = request.kind,
            descriptor = plugin?.descriptor,
            pacingPolicy = pacingPolicy,
            burstable = request.authEpoch == null &&
                (request.method == SiteHttpMethod.GET || request.method == SiteHttpMethod.HEAD),
        )

        // Re-check authEpoch in case session changed while waiting in HostPacer.
        verifyAuthEpoch(request.authEpoch, effectiveSiteId)

        val response = withContext(dispatchers.io) {
            try {
                currentCoroutineContext()[AccountDispatchGuard]?.check()
                executeSiteCallCancellable(
                    okHttpPool, request, httpUrl.toString(), sessionStore,
                    signed = effectiveSiteId in registry.catalog.value.signedOrigins,
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (se: SiteException) {
                if (plugin != null) errorReporter?.recordSiteFailure(plugin, se, httpUrl.host)
                throw se
            } catch (e: Exception) {
                if (logging) {
                    Log.w(NET_LOG_TAG, "✗ ${SystemClock.elapsedRealtime() - startedAt}ms $safeUrl :: ${e.javaClass.simpleName}: ${LogRedactor.redact(e.message.orEmpty())}")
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

        val action = responsePlan(response.code, checkChallenge, plugin != null && errorReporter != null)
        if (action.penalize) {
            val retryLabel = response.retryAfterSeconds?.let { "${it}s" } ?: "default"
            rateLimitLog.record(httpUrl.host, "HTTP 429 (Retry-After=$retryLabel)")
            val cooldownMs = rateLimitCooldownMs(httpUrl.host, response.retryAfterSeconds, pacingPolicy)
            hostPacer.penalize(httpUrl.host, cooldownMs)
            if (logging) {
                Log.w(NET_LOG_TAG, "Host ${httpUrl.host} cooling down for ${cooldownMs}ms after HTTP 429")
            }
            RavenLog.w(NET_LOG_TAG, "HTTP 429 host=${httpUrl.host} cooldown=${cooldownMs}ms Retry-After=$retryLabel")
        }

        if (action.raise || action.report) {
            val error = SiteHttpErrorMapper.errorFor(action, response, request.siteId)
            if (error != null) {
                if (action.report && plugin != null && errorReporter != null) {
                    errorReporter.recordSiteFailure(
                        plugin, error, httpUrl.host, response.finalUrl.toHttpUrlOrNull()?.host, response.code,
                    )
                }
                if (action.raise) throw error
            }
        }

        return response
    }

    internal fun rateLimitCooldownMs(
        host: String,
        retryAfterSeconds: Long?,
        pacingPolicy: SitePacingPolicy = SitePacingPolicy.Default,
    ): Long {
        RustParsers.request(43, {
            long(pacingPolicy.rateLimitCooldownMs)
            flag(retryAfterSeconds != null)
            retryAfterSeconds?.let { long(it) }
        }) {
            long().also { require(it in 0..MAX_RATE_LIMIT_COOLDOWN_MS) }
        }?.let { return it }
        val defaultMs = pacingPolicy.rateLimitCooldownMs.takeIf { it > 0L } ?: DEFAULT_RATE_LIMIT_COOLDOWN_MS
        val serverMs = retryAfterSeconds?.coerceIn(0L, MAX_RATE_LIMIT_COOLDOWN_MS / 1_000L)?.times(1_000L)
        return (serverMs ?: defaultMs).coerceAtMost(MAX_RATE_LIMIT_COOLDOWN_MS)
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
