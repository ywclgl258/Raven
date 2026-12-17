package com.raven.app.feature.browse

import com.raven.app.core.common.SearchQueryCandidate
import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchQueryRewriter
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SearchScope
import com.raven.app.core.sitespi.SearchSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/** Outcome of one fuzzy fallback attempt; [page] is the matched page when a candidate hit. */
internal data class SearchFallbackOutcome(
    val page: FeedPage,
    val effectiveRequest: FeedRequest?,
    val fallbackHint: String?,
)

/** Result of a fallback run; [attempted] is true when at least one rewritten candidate was issued. */
internal data class SearchFallbackRun(
    val outcome: SearchFallbackOutcome?,
    val attempted: Boolean,
    val failed: Boolean = false,
)

/** Per-mode attempt budget: one rewritten candidate cross-site, two single-site. */
internal enum class SearchFallbackMode(val attempts: Int) {
    CROSS_SITE(1),
    SINGLE_SITE(2),
}

/**
 * Issues one rewritten search request. Cross-site passes the shared semaphore-bound executor,
 * single-site the IO dispatcher, so the fallback never widens the concurrency budget.
 */
internal typealias SearchFallbackExecutor = suspend (SearchSource, FeedRequest) -> FeedPage?

/**
 * Layer-1 schedule shared by [SingleSiteSearchRunner] and [CrossSiteSearchRunner]: reissues the
 * request with rewritten queries only after the exact search finished empty, bounded by [mode].
 */
internal class AdaptiveSearchFallback(
    private val tagDictionary: TagDictionary,
) {
    /** True when a zero-result exact search may be retried for this request. */
    fun isEligible(source: SearchSource, request: FeedRequest, profile: SearchQueryProfile): Boolean {
        if (!profile.enabled) return false
        if (request.query.isNullOrBlank()) return false
        if (request.scope !in ELIGIBLE_SCOPES) return false
        // Date-range filters legitimately narrow a result set; rewriting would hide that.
        if (request.advancedFilters.hasDateFilter) return false
        return !source.isDirectorySearch(request.scope)
    }

    /**
     * Runs the rewritten candidates in order until one hits; never throws on empty. Cross-site
     * also accepts an empty continuation page so paging can keep following the matched variant.
     * [SearchFallbackRun.attempted] distinguishes "no candidate was eligible or available" from
     * "a candidate ran but found nothing" so callers can decide whether to retry the original query.
     */
    suspend fun run(
        source: SearchSource,
        request: FeedRequest,
        profile: SearchQueryProfile,
        mode: SearchFallbackMode,
        execute: SearchFallbackExecutor,
    ): SearchFallbackRun {
        if (!isEligible(source, request, profile)) return SearchFallbackRun(outcome = null, attempted = false)
        val candidates = SearchQueryRewriter.candidates(request, profile, tagDictionary)
        if (candidates.isEmpty()) return SearchFallbackRun(outcome = null, attempted = false)
        var failed = false
        for (candidate in candidates.take(mode.attempts)) {
            coroutineContext.ensureActive()
            val page = attempt(source, candidate, execute)
            if (page == null) {
                failed = true
                continue
            }
            if (page.items.isNotEmpty() || (mode == SearchFallbackMode.CROSS_SITE && page.hasMore)) {
                return SearchFallbackRun(
                    outcome = SearchFallbackOutcome(page, candidate.request, candidate.label),
                    attempted = true,
                )
            }
        }
        return SearchFallbackRun(outcome = null, attempted = true, failed = failed)
    }

    private suspend fun attempt(
        source: SearchSource,
        candidate: SearchQueryCandidate,
        execute: SearchFallbackExecutor,
    ): FeedPage? = try {
        execute(source, candidate.request)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        // A failing candidate must not escalate into a user-visible error; the exact result stands.
        RavenLog.w("SearchFallback", "Rewritten query ${candidate.label} failed", error)
        null
    }

    private companion object {
        val ELIGIBLE_SCOPES = setOf(SearchScope.ALL, SearchScope.TAG, SearchScope.AUTHOR, SearchScope.CHARACTER)
    }
}
