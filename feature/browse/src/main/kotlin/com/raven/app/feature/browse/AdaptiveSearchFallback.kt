package com.raven.app.feature.browse

import com.raven.app.core.common.SearchQueryCandidate
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchQueryRewriter
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SearchScope
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/** Outcome of one fuzzy fallback attempt; [page] is the exact-search page when nothing matched. */
internal data class SearchFallbackOutcome(
    val page: FeedPage,
    val effectiveRequest: FeedRequest?,
    val fallbackHint: String?,
)

/** Per-mode attempt budget: the first candidate only is retried cross-site, two single-site. */
internal enum class SearchFallbackMode(val attempts: Int) {
    CROSS_SITE(1),
    SINGLE_SITE(2),
}

/**
 * Layer-1 schedule shared by [SingleSiteSearchRunner] and [CrossSiteSearchRunner]: reissues the
 * request with rewritten queries only after the exact search finished empty, bounded by [mode].
 */
internal class AdaptiveSearchFallback(
    private val sessionStore: SiteSessionStore?,
    private val tagDictionary: TagDictionary,
) {
    /** True when a zero-result exact search may be retried for this request. */
    fun isEligible(source: SearchSource, request: FeedRequest, profile: SearchQueryProfile): Boolean {
        if (!profile.enabled) return false
        if (request.query.isNullOrBlank()) return false
        if (request.scope !in ELIGIBLE_SCOPES) return false
        return !source.isDirectorySearch(request.scope)
    }

    /** Runs the rewritten candidates in order until one returns items; never throws on empty. */
    suspend fun resolve(
        plugin: SitePlugin,
        source: SearchSource,
        request: FeedRequest,
        profile: SearchQueryProfile,
        mode: SearchFallbackMode,
        epoch: Long,
    ): SearchFallbackOutcome? {
        if (!isEligible(source, request, profile)) return null
        val candidates = SearchQueryRewriter.candidates(request, profile, tagDictionary)
        if (candidates.isEmpty()) return null
        for (candidate in candidates.take(mode.attempts)) {
            coroutineContext.ensureActive()
            val page = attempt(plugin, source, candidate, epoch) ?: return null
            if (page.items.isNotEmpty()) {
                return SearchFallbackOutcome(page, candidate.request, candidate.label)
            }
        }
        return null
    }

    private suspend fun attempt(
        plugin: SitePlugin,
        source: SearchSource,
        candidate: SearchQueryCandidate,
        epoch: Long,
    ): FeedPage? = try {
        sessionStore.searchAtEpoch(plugin, epoch, source, candidate.request)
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
