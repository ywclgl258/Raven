package com.raven.app.core.network

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.RequestSessionScope
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response

/**
 * Bounded 30-minute TTL LRU cache for site-origin -> CDN HTTP 302 media redirects
 * (e.g. KVS `/get-file` endpoints).
 *
 * - Application [interceptor]: rewrites eligible origin URLs directly to the cached CDN URL;
 *   if the CDN rejects with `403`, `404`, or `410` (expired token / anti-hotlink change),
 *   immediately invalidates the entry, logs to [rateLimitLog], and re-resolves via origin within
 *   the same OkHttp call.
 * - Network [networkInterceptor]: observes final redirected cross-host hops and backfills the
 *   cache on successful responses.
 *
 * Account isolation (non-negotiable): every entry records the account identity and the
 * [SiteSessionStore-like][credentialEpochProvider] auth epoch under which it was resolved. A cached
 * signed CDN URL minted for account A is NEVER replayed for account B or after a logout/login that
 * moved the epoch — the lookup degrades to a cache miss and re-resolves through origin. Without this,
 * a pending media request could resume playback of the previous account's signed stream, or a
 * logged-out user could keep streaming on a token the site already revoked.
 */
class MediaRedirectCache(
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val clockMs: () -> Long = System::currentTimeMillis,
    internal val eligible: (HttpUrl) -> Boolean,
    private val rateLimitLog: RateLimitLog? = null,
    /** Resolves the account identity owning [originUrl]; null = unpartitioned (tests / guests). */
    private val accountResolver: ((HttpUrl) -> SiteId?)? = null,
    /** Reads the current auth epoch for an account; used to invalidate stale signed URLs. */
    private val credentialEpochProvider: ((SiteId) -> Long)? = null,
) {
    internal data class ResolvedEntry(
        val targetUrl: HttpUrl,
        val expiresAtMs: Long,
        val accountId: SiteId? = null,
        val credentialEpoch: Long? = null,
    )

    internal data class RedirectOriginTag(
        val originUrl: String,
        val accountId: SiteId? = null,
        val dispatchEpoch: Long? = null,
    )

    private data class LookupHit(val entry: ResolvedEntry?)

    private data class CacheStats(val size: Int, val hits: Long, val misses: Long)

    private val cacheId: Long

    init {
        require(ttlMs > 0L) { "ttlMs must be positive" }
        require(maxEntries > 0) { "maxEntries must be positive" }
        cacheId = checkNotNull(RustParsers.request(624, {
            long(ttlMs)
            int(maxEntries)
        }) { long() })
    }

    data class LookupStats(val hits: Long, val misses: Long) {
        val hitRate: Double? get() = (hits + misses).takeIf { it > 0L }?.let { hits.toDouble() / it }
    }

    /** Counts eligible request lookups. A cached redirect can later be rejected by the CDN. */
    fun lookupStats(): LookupStats = stats().let { LookupStats(it.hits, it.misses) }

    val interceptor: Interceptor = Interceptor { chain -> interceptApplication(chain) }
    val networkInterceptor: Interceptor = Interceptor { chain -> interceptNetwork(chain) }

    /** Test/introspection view of the active entry for [originUrl] under its current account+epoch. */
    fun getCachedRedirect(originUrl: String): HttpUrl? {
        val url = originUrl.toHttpUrlOrNull() ?: return null
        val accountId = resolveAccount(url)
        return getActive(originUrl, accountId, accountId?.let { currentEpoch(it) })?.targetUrl
    }

    fun invalidate(originUrl: String) {
        checkNotNull(RustParsers.request(627, {
            long(cacheId)
            int(0)
            text(originUrl)
        }) { int() })
    }

    /**
     * Drops every entry minted for [siteId]'s account, so no signed URL from before a
     * logout / account switch can be replayed.
     */
    fun invalidateForSite(siteId: SiteId) {
        val accountId = siteId.accountId
        checkNotNull(RustParsers.request(627, {
            long(cacheId)
            int(2)
            text(accountId.value)
        }) { int() })
    }

    fun clear() {
        checkNotNull(RustParsers.request(627, {
            long(cacheId)
            int(3)
        }) { int() })
    }

    fun size(): Int = stats().size

    private fun stats(): CacheStats = checkNotNull(RustParsers.request(628, {
        long(cacheId)
        long(clockMs())
    }) {
        CacheStats(int(), long(), long())
    })

    internal fun interceptApplication(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val policy = original.tag(SiteRequestTag::class.java)?.siteRequest
        val lookup = lookupFor(original) ?: return chain.proceed(original)
        val key = original.url.toString()
        val accountId = lookup.accountId
        val epoch = lookup.epoch
        val tag = RedirectOriginTag(key, accountId, epoch)
        val directRequest = lookup.directRequest(original, tag)
        if (directRequest != null) {
            val directResponse = chain.proceed(directRequest)
            if (directResponse.isSuccessful) return directResponse
            val action = redirectDecision(
                directResponse.code, policy?.allowRetry != false,
                current = accountId == null || currentEpoch(accountId) == epoch,
                cancelled = chain.call().isCanceled(),
            )
            if (!action.invalidate) return directResponse
            rejectAndInvalidate(original.url, lookup, directResponse.code, log = action.refresh)
            if (!action.refresh) return directResponse
            directResponse.close()
        }
        val originRequest = original.newBuilder()
            .tag(RedirectOriginTag::class.java, tag)
            .build()
        return chain.proceed(originRequest)
    }

    internal fun interceptNetwork(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val response = chain.proceed(request)
        recordRedirect(request, response)
        return response
    }

    internal data class LookupResult(
        val accountId: SiteId?,
        val epoch: Long?,
        internal val entry: ResolvedEntry?,
    ) {
        fun directRequest(original: Request, tag: RedirectOriginTag? = null): Request? {
            val target = entry?.targetUrl ?: return null
            val builder = original.newBuilder().url(target)
            if (tag != null) builder.tag(RedirectOriginTag::class.java, tag)
            if (!target.host.equals(original.url.host, ignoreCase = true)) {
                original.headers.names().filter { CrossHostCredentialGuardInterceptor.isCredentialHeader(it) }
                    .forEach(builder::removeHeader)
            }
            return builder.build()
        }
    }

    internal fun lookupFor(request: Request): LookupResult? {
        val policy = request.tag(SiteRequestTag::class.java)?.siteRequest
        val lookup = checkNotNull(RustParsers.request(656, {
            text("MEDIA")
            text(request.method)
            flag(policy?.followRedirects != false)
            flag(policy?.sessionScope == RequestSessionScope.ISOLATED)
        }) { flag() }) { "Rust media redirect lookup unavailable" }
        val originUrl = request.url
        if (!lookup || !eligible(originUrl)) return null
        val accountId = resolveAccount(originUrl)
        val epoch = accountId?.let { currentEpoch(it) }
        val active = getActive(originUrl.toString(), accountId, epoch, countLookup = true)
        return LookupResult(accountId, epoch, active)
    }

    internal fun rejectAndInvalidate(originUrl: HttpUrl, lookup: LookupResult, rejectedCode: Int, log: Boolean) {
        lookup.entry?.let { removeIfMatching(originUrl.toString(), it) }
        if (log) {
            rateLimitLog?.record(originUrl.host, "CDN HTTP $rejectedCode，重新解析媒体地址")
        }
    }

    internal fun recordRedirect(request: okhttp3.Request, response: Response) {
        val originTag = request.tag(RedirectOriginTag::class.java)
        val originKey = originTag?.originUrl
        if (originKey != null && response.isSuccessful) {
            val origin = originKey.toHttpUrlOrNull()
            if (origin != null && !request.url.host.equals(origin.host, ignoreCase = true)) {
                val accountId = originTag.accountId
                val current = accountId?.let { currentEpoch(it) }
                if (accountId == null || originTag.dispatchEpoch == current) {
                    putIfAbsentOrExpired(originKey, request.url, accountId, current)
                }
            }
        }
    }

    private fun resolveAccount(url: HttpUrl): SiteId? =
        runCatching { accountResolver?.invoke(url) }.getOrNull()?.accountId

    private fun currentEpoch(accountId: SiteId): Long? =
        runCatching { credentialEpochProvider?.invoke(accountId) }.getOrNull()

    private fun getActive(key: String, accountId: SiteId?, epoch: Long?, countLookup: Boolean = false): ResolvedEntry? {
        val now = clockMs()
        val hit = checkNotNull(RustParsers.request(625, {
            long(cacheId)
            text(key)
            flag(accountId != null)
            text(accountId?.value.orEmpty())
            flag(epoch != null)
            long(epoch ?: 0L)
            long(now)
            flag(countLookup)
        }) {
            if (int() == 0) {
                LookupHit(null)
            } else {
                val target = text().toHttpUrlOrNull()
                val expiresAtMs = long()
                LookupHit(target?.let { ResolvedEntry(it, expiresAtMs, accountId, epoch) })
            }
        })
        return hit.entry
    }

    private fun putIfAbsentOrExpired(key: String, targetUrl: HttpUrl, accountId: SiteId?, epoch: Long?) {
        val now = clockMs()
        checkNotNull(RustParsers.request(626, {
            long(cacheId)
            text(key)
            text(targetUrl.toString())
            flag(accountId != null)
            text(accountId?.value.orEmpty())
            flag(epoch != null)
            long(epoch ?: 0L)
            long(now)
        }) { int() })
    }

    private fun removeIfMatching(key: String, expected: ResolvedEntry) {
        checkNotNull(RustParsers.request(627, {
            long(cacheId)
            int(1)
            text(key)
            text(expected.targetUrl.toString())
            flag(expected.accountId != null)
            text(expected.accountId?.value.orEmpty())
            flag(expected.credentialEpoch != null)
            long(expected.credentialEpoch ?: 0L)
        }) { int() })
    }

    companion object {
        const val DEFAULT_TTL_MS: Long = 30L * 60 * 1000L
        const val DEFAULT_MAX_ENTRIES: Int = 256
        val INVALIDATION_CODES: Set<Int> = setOf(403, 404, 410)
    }
}
