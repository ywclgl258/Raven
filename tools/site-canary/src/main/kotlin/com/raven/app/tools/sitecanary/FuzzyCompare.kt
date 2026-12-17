package com.raven.app.tools.sitecanary

import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchQueryRewriter
import com.raven.app.core.common.SearchScriptHint
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Per-site outcome of the layer-1 fuzzy comparison (exact search vs rewritten search). */
@Serializable
internal data class FuzzySiteComparison(
    val siteId: String,
    val scriptHint: String,
    val query: String = "",
    val candidate: String? = null,
    val candidateLabel: String? = null,
    val exactItems: Int = 0,
    val exactOutcome: String = "",
    val exactRequests: Int = 0,
    val exactMs: Long = 0,
    val fuzzyItems: Int = 0,
    val fuzzyOutcome: String = "",
    val fuzzyRequests: Int = 0,
    val fuzzyMs: Long = 0,
    val relevantItems: Int = 0,
    val outcome: String,
    val note: String? = null,
)

/** Aggregated budget, relevance and latency metrics across the compared sites. */
@Serializable
internal data class FuzzyComparisonReport(
    val sites: List<FuzzySiteComparison>,
    val compared: Int,
    val skipped: Int,
    val exactHitSites: Int,
    val exactEmptySites: Int,
    val exactTimeoutSites: Int,
    val exactErrorSites: Int,
    val recoveredSites: Int,
    val stillEmptySites: Int,
    val recoveredByScriptSites: Int,
    val recoveredByDictionarySites: Int,
    val maxExtraHttpRequests: Int,
    val p95ExtraHttpRequests: Int,
    val overHttpBudgetSites: List<String>,
    val relevantRatio: Double,
    val relevantSites: Int,
    val exactP95Ms: Long,
    val fuzzyP95Ms: Long,
    val combinedP95Ms: Long,
)

/** One search attempt result: a page, a timeout or a site error. */
private sealed interface SearchAttempt {
    data class Success(val page: FeedPage) : SearchAttempt
    data object Timeout : SearchAttempt
    data class Failure(val reason: String) : SearchAttempt
}

/**
 * Live comparison between the exact search and the layer-1 rewritten search, using the same
 * rewriter, budget and ordering as the app. Reports request usage, relevance and latency.
 */
internal object FuzzyCompare {
    private const val STAGE_TIMEOUT_MS = 45_000L
    private const val LAYER1_SEARCH_CALLS = 1
    private const val HTTP_BUDGET_PER_SITE = 3

    suspend fun run(plugins: List<SitePlugin>): FuzzyComparisonReport {
        val slots = Semaphore(3)
        val results = coroutineScope {
            plugins.map { plugin -> async { slots.withPermit { compare(plugin) } } }.awaitAll()
        }
        return summarize(results)
    }

    private suspend fun compare(plugin: SitePlugin): FuzzySiteComparison {
        val descriptor = plugin.descriptor
        val source = plugin.searchSource
        val profile = source?.searchQueryProfile ?: SearchQueryProfile()
        val id = descriptor.id.value
        if (source == null) return skipped(id, profile, "no-search-source")
        if (descriptor.hasCapability(SiteCapability.AGE_CONFIRMATION)) {
            return skipped(id, profile, "age-confirmation-required")
        }
        if (descriptor.networkProfile.requiresAuthGate || plugin.authProvider.requiresAuthGate) {
            return skipped(id, profile, "authentication-required")
        }
        if (!profile.enabled) return skipped(id, profile, "profile-disabled")

        val query = comparisonQuery(profile.scriptHint)
        val scope = SearchScope.ALL.takeIf { source.supportedScopes.contains(it) } ?: source.supportedScopes.first()
        val request = FeedRequest(
            siteId = descriptor.id,
            language = descriptor.defaultLanguage,
            query = query,
            scope = scope,
        )
        val trace = ProbeTrace(descriptor)

        val exactStarted = TimeSource.Monotonic.markNow()
        val exact = attempt(source, request, trace)
        val exactMs = exactStarted.elapsedNow().inWholeMilliseconds
        val exactRequests = trace.issuedRequests()
        val exactItems = (exact as? SearchAttempt.Success)?.page?.items.orEmpty()
        if (exactItems.isNotEmpty()) {
            return FuzzySiteComparison(
                siteId = id,
                scriptHint = profile.scriptHint.name,
                query = query,
                exactItems = exactItems.size,
                exactOutcome = "hit",
                exactRequests = exactRequests,
                exactMs = exactMs,
                outcome = "exact-hit",
            )
        }
        if (exact !is SearchAttempt.Success) {
            return FuzzySiteComparison(
                siteId = id,
                scriptHint = profile.scriptHint.name,
                query = query,
                exactOutcome = if (exact is SearchAttempt.Timeout) "timeout" else "error",
                exactRequests = exactRequests,
                exactMs = exactMs,
                outcome = "exact-" + if (exact is SearchAttempt.Timeout) "timeout" else "error",
                note = (exact as? SearchAttempt.Failure)?.reason,
            )
        }

        val candidate = SearchQueryRewriter.candidates(request, profile, TagDictionary.default)
            .take(LAYER1_SEARCH_CALLS)
            .firstOrNull()
        if (candidate == null) {
            return FuzzySiteComparison(
                siteId = id,
                scriptHint = profile.scriptHint.name,
                query = query,
                exactOutcome = "empty",
                exactRequests = exactRequests,
                exactMs = exactMs,
                outcome = "no-candidate",
                note = "no rewrite candidate",
            )
        }

        val fuzzyStarted = TimeSource.Monotonic.markNow()
        val fuzzy = attempt(source, candidate.request, trace)
        val fuzzyMs = fuzzyStarted.elapsedNow().inWholeMilliseconds
        val fuzzyRequests = trace.issuedRequests() - exactRequests
        val fuzzyItems = (fuzzy as? SearchAttempt.Success)?.page?.items.orEmpty()
        val relevant = fuzzyItems.count { item -> isRelevant(item, candidate.request.query.orEmpty()) }
        return FuzzySiteComparison(
            siteId = id,
            scriptHint = profile.scriptHint.name,
            query = query,
            candidate = candidate.request.query,
            candidateLabel = candidate.label,
            exactItems = 0,
            exactOutcome = "empty",
            exactRequests = exactRequests,
            exactMs = exactMs,
            fuzzyItems = fuzzyItems.size,
            fuzzyOutcome = if (fuzzy is SearchAttempt.Success) "hit" else if (fuzzy is SearchAttempt.Timeout) "timeout" else "error",
            fuzzyRequests = fuzzyRequests,
            fuzzyMs = fuzzyMs,
            relevantItems = relevant,
            outcome = if (fuzzyItems.isNotEmpty()) "recovered" else "still-empty",
            note = (fuzzy as? SearchAttempt.Failure)?.reason,
        )
    }

    private suspend fun attempt(source: SearchSource, request: FeedRequest, trace: ProbeTrace): SearchAttempt =
        withContext(trace) {
            val page = try {
                withTimeoutOrNull(STAGE_TIMEOUT_MS) { source.search(request) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                return@withContext SearchAttempt.Failure(error.javaClass.simpleName + ": " + error.message)
            }
            if (page == null) SearchAttempt.Timeout else SearchAttempt.Success(page)
        }

    /** A rewritten tag counts as relevant when a title or tag carries the candidate token. */
    private fun isRelevant(item: MediaItem, candidate: String): Boolean {
        val needle = candidate.trim().lowercase(Locale.ROOT)
        if (needle.isEmpty()) return false
        if (item.title.lowercase(Locale.ROOT).contains(needle)) return true
        return item.tags.any { tag ->
            tag.slug.lowercase(Locale.ROOT).contains(needle) || tag.label.lowercase(Locale.ROOT).contains(needle)
        }
    }

    private fun skipped(id: String, profile: SearchQueryProfile, reason: String) = FuzzySiteComparison(
        siteId = id,
        scriptHint = profile.scriptHint.name,
        outcome = "skipped",
        note = reason,
    )

    /**
     * Query deliberately written in the wrong shape for the backend: English sites get a truncated
     * English word, traditional sites get simplified input, simplified sites get traditional input.
     */
    private fun comparisonQuery(hint: SearchScriptHint): String = when (hint) {
        SearchScriptHint.ENGLISH_DOMINANT -> "stocking"
        SearchScriptHint.ZH_HANS -> "觸手"
        SearchScriptHint.ZH_HANT -> "触手"
        else -> "触手"
    }

    private fun summarize(sites: List<FuzzySiteComparison>): FuzzyComparisonReport {
        val compared = sites.count { it.outcome != "skipped" }
        val exactHit = sites.count { it.outcome == "exact-hit" }
        val exactEmpty = sites.count { it.outcome in setOf("no-candidate", "still-empty", "recovered") }
        val exactTimeout = sites.count { it.outcome == "exact-timeout" }
        val exactError = sites.count { it.outcome == "exact-error" }
        val recovered = sites.filter { it.outcome == "recovered" }
        val stillEmpty = sites.count { it.outcome == "still-empty" }
        val scriptRecovered = recovered.count { it.candidateLabel == "繁体词" || it.candidateLabel == "简体词" }
        val dictionaryRecovered = recovered.count { it.candidateLabel == "英文标签" || it.candidateLabel == "标签规范词" }
        val extraRequests = recovered.map { it.fuzzyRequests }
        val overBudget = recovered.filter { it.fuzzyRequests > HTTP_BUDGET_PER_SITE }
        val relevant = sites.sumOf { it.relevantItems }
        val fuzzyItems = sites.sumOf { it.fuzzyItems }
        val exactDurations = sites.filter { it.exactOutcome == "hit" || it.exactOutcome == "empty" }.map { it.exactMs }
        val fuzzyDurations = sites.filter { it.fuzzyOutcome == "hit" }.map { it.fuzzyMs }
        val combined = sites.filter { it.exactOutcome in setOf("hit", "empty") && it.fuzzyOutcome == "hit" }
            .map { it.exactMs + it.fuzzyMs }
        return FuzzyComparisonReport(
            sites = sites.sortedBy { it.siteId },
            compared = compared,
            skipped = sites.count { it.outcome == "skipped" },
            exactHitSites = exactHit,
            exactEmptySites = exactEmpty,
            exactTimeoutSites = exactTimeout,
            exactErrorSites = exactError,
            recoveredSites = recovered.size,
            stillEmptySites = stillEmpty,
            recoveredByScriptSites = scriptRecovered,
            recoveredByDictionarySites = dictionaryRecovered,
            maxExtraHttpRequests = extraRequests.maxOrNull() ?: 0,
            p95ExtraHttpRequests = percentileInt(extraRequests),
            overHttpBudgetSites = overBudget.map { it.siteId },
            relevantRatio = if (fuzzyItems == 0) 0.0 else relevant.toDouble() / fuzzyItems,
            relevantSites = recovered.count { it.relevantItems > 0 },
            exactP95Ms = percentile(exactDurations),
            fuzzyP95Ms = percentile(fuzzyDurations),
            combinedP95Ms = percentile(combined),
        )
    }

    private fun percentile(values: List<Long>): Long {
        if (values.isEmpty()) return 0L
        val sorted = values.sorted()
        val index = minOf(((sorted.size - 1) * 0.95).toInt(), sorted.lastIndex)
        return sorted[index]
    }

    private fun percentileInt(values: List<Int>): Int {
        if (values.isEmpty()) return 0
        val sorted = values.sorted()
        val index = minOf(((sorted.size - 1) * 0.95).toInt(), sorted.lastIndex)
        return sorted[index]
    }
}

/** CLI entry: writes the comparison JSON and prints the aggregated metrics. */
fun main() {
    val output = Path.of("build/fuzzy-comparison.json").toAbsolutePath()
    val report = CanaryHttpClient(canaryClient()).use { transport ->
        val registry = productionRegistry(transport)
        runBlocking { FuzzyCompare.run(registry.allPlugins()) }
    }
    Files.createDirectories(output.parent)
    val json = Json { prettyPrint = true }
    Files.writeString(output, json.encodeToString(FuzzyComparisonReport.serializer(), report) + "\n")
    println("requestTimeoutMs=" + (System.getProperty("raven.canary.requestTimeoutMs") ?: "default"))
    println("sites=" + report.sites.size + " compared=" + report.compared + " skipped=" + report.skipped)
    println("exact: hit=" + report.exactHitSites + " empty=" + report.exactEmptySites +
        " timeout=" + report.exactTimeoutSites + " error=" + report.exactErrorSites)
    println("fallback: recovered=" + report.recoveredSites + " (script=" + report.recoveredByScriptSites +
        " dictionary=" + report.recoveredByDictionarySites + ") stillEmpty=" + report.stillEmptySites)
    println("http budget: maxExtra=" + report.maxExtraHttpRequests + " p95Extra=" + report.p95ExtraHttpRequests +
        " over3=" + report.overHttpBudgetSites)
    println("relevance=" + String.format("%.1f", report.relevantRatio * 100) + "% sitesWithRelevant=" + report.relevantSites)
    println("p95: exact=" + report.exactP95Ms + "ms fuzzy=" + report.fuzzyP95Ms + "ms combined=" + report.combinedP95Ms + "ms")
    for (site in report.sites) {
        val note = site.note?.let { " (" + it + ")" } ?: ""
        println(
            site.siteId + " " + site.outcome +
                " exact=" + site.exactItems + "/" + site.exactOutcome + "/" + site.exactRequests + "req/" + site.exactMs + "ms" +
                " fuzzy=" + site.fuzzyItems + "/" + site.fuzzyOutcome + "/" + site.fuzzyRequests + "req/" + site.fuzzyMs + "ms" +
                " cand=" + (site.candidate ?: "-") + " rel=" + site.relevantItems + note,
        )
    }
}
