package com.raven.app.tools.sitecanary

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.SitePlugin
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable

@Serializable
internal data class CanaryReport(val sites: List<SiteResult>)

@Serializable
internal data class SiteResult(val siteId: String, val durationMs: Long, val probes: List<ProbeResult>)

@Serializable
internal data class ProbeResult(
    val stage: String,
    val outcome: String,
    val durationMs: Long,
    val http: List<HttpObservation>,
    val siteException: String? = null,
    val reason: String? = null,
)

@Serializable
internal data class HttpObservation(val host: String, val status: Int)

private class ProbeBudgetExceeded : CancellationException("Canary request budget exhausted")

internal class ProbeTrace(val descriptor: SiteDescriptor) : AbstractCoroutineContextElement(Key) {
    var usedAlternateQuery = false
    private var requests = 0
    private val responses = mutableListOf<HttpObservation>()

    @Synchronized
    fun reserveRequest() {
        if (requests >= MAX_REQUESTS_PER_PROBE) {
            throw ProbeBudgetExceeded()
        }
        requests++
    }

    @Synchronized
    fun record(host: String, status: Int) {
        responses += HttpObservation(host, status)
    }

    @Synchronized
    fun snapshot(): List<HttpObservation> = responses.toList()

    companion object Key : CoroutineContext.Key<ProbeTrace> {
        private const val MAX_REQUESTS_PER_PROBE = 24
    }
}

internal class CanaryRunner(
    private val plugins: List<SitePlugin>,
    private val stageTimeoutMs: Long = 45_000L,
    private val detailPlugin: (SitePlugin) -> SitePlugin = { it },
) {
    suspend fun run(): CanaryReport = coroutineScope {
        val slots = Semaphore(3)
        CanaryReport(plugins.map { plugin -> async { slots.withPermit { runSite(plugin) } } }.awaitAll())
    }

    private suspend fun runSite(plugin: SitePlugin): SiteResult {
        val started = TimeSource.Monotonic.markNow()
        val descriptor = plugin.descriptor
        if (descriptor.hasCapability(SiteCapability.AGE_CONFIRMATION)) {
            return SiteResult(plugin.id.value, 0, STAGES.map { skipped(it, "age-confirmation-required") })
        }
        if (descriptor.networkProfile.requiresAuthGate || plugin.authProvider.requiresAuthGate) {
            return SiteResult(plugin.id.value, 0, STAGES.map { skipped(it, "authentication-required", "AuthRequired") })
        }

        val home = measure("home", descriptor) {
            val source = plugin.feedSource ?: throw SiteException.Unsupported("No home feed", plugin.id)
            val feed = source.loadHome(descriptor.defaultLanguage)
            val items = buildList {
                addAll(feed.primaryFeedPage?.items.orEmpty())
                feed.sections.forEach { addAll(it.items) }
                addAll(feed.heroItems)
            }
            if (items.none { it.siteId == plugin.id && it.url.isNotBlank() }) {
                throw SiteException.ParseError("Home feed had no usable items", plugin.id)
            }
            items
        }
        val source = plugin.searchSource
        val search = if (source == null) {
            Measurement<List<MediaItem>>(skipped("search", "search-unavailable"))
        } else measure("search", descriptor) {
            val scope = SearchScope.ALL.takeIf(source.supportedScopes::contains) ?: source.supportedScopes.first()
            val query = when (descriptor.primaryKind) {
                MediaKind.VIDEO, MediaKind.COMIC, MediaKind.AUDIO -> "a"
                MediaKind.SERIAL_COMIC -> "我"
                MediaKind.PHOTO -> "cosplay"
                MediaKind.NOVEL -> "轻小说"
            }
            val request = FeedRequest(plugin.id, language = descriptor.defaultLanguage, query = query, scope = scope)
            val page = try {
                source.search(request)
            } catch (unsupported: SiteException.Unsupported) {
                if (descriptor.primaryKind != MediaKind.COMIC || query.length != 1) throw unsupported
                currentCoroutineContext()[ProbeTrace]?.usedAlternateQuery = true
                source.search(request.copy(query = "love"))
            }
            if (page.items.isEmpty() && (page.totalCount ?: 0) > 0) {
                throw SiteException.ParseError("Search reported hits without usable items", plugin.id)
            }
            page.items
        }
        val candidates = sequenceOf(home.value.orEmpty(), search.value.orEmpty()).flatten().filter {
            val supported = when {
                it.kind.isVideo || it.kind.isAudio -> plugin.videoSource != null
                it.kind.isNovel -> plugin.novelSource != null
                else -> plugin.gallerySource != null
            }
            supported && it.siteId == plugin.id && it.url.isNotBlank()
        }
        val sample = candidates.firstOrNull { it.kind == descriptor.primaryKind } ?: candidates.firstOrNull()
        val detail = if (sample == null) {
            skipped("detail", "no-public-item")
        } else {
            measure("detail", descriptor) { loadDetail(detailPlugin(plugin), sample) }.result
        }
        return SiteResult(plugin.id.value, started.elapsedNow().inWholeMilliseconds, listOf(home.result, search.result, detail))
    }

    private suspend fun loadDetail(plugin: SitePlugin, sample: MediaItem) {
        val item = when {
            sample.kind.isVideo || sample.kind.isAudio -> {
                val source = plugin.videoSource ?: throw SiteException.Unsupported("No video/audio detail source", plugin.id)
                val detail = source.loadVideoDetail(sample.url)
                if (detail.streams.isEmpty() && detail.externalPlayers.isEmpty()) {
                    throw SiteException.Unsupported("No playable source", plugin.id)
                }
                detail.item
            }
            sample.kind.isNovel -> {
                val source = plugin.novelSource ?: throw SiteException.Unsupported("No novel detail source", plugin.id)
                source.loadNovelDetail(sample.url).item
            }
            else -> {
                val source = plugin.gallerySource ?: throw SiteException.Unsupported("No gallery detail source", plugin.id)
                source.loadGalleryDetail(sample.url).item
            }
        }
        if (item.siteId != plugin.id || item.id.isBlank() || item.title.isBlank()) {
            throw SiteException.ParseError("Detail did not identify a usable item", plugin.id)
        }
    }

    private data class Measurement<T>(val result: ProbeResult, val value: T? = null)

    private suspend fun <T : Any> measure(
        stage: String,
        descriptor: SiteDescriptor,
        action: suspend () -> T,
    ): Measurement<T> {
        val trace = ProbeTrace(descriptor)
        val started = TimeSource.Monotonic.markNow()
        fun result(outcome: String, exception: SiteException? = null, reason: String? = null) = ProbeResult(
            stage, outcome, started.elapsedNow().inWholeMilliseconds, trace.snapshot(), exception?.javaClass?.simpleName, reason,
        )

        return try {
            val value = withTimeoutOrNull(stageTimeoutMs) { withContext(trace) { action() } }
            if (value == null) {
                Measurement(result("failed", SiteException.Network("Canary probe timed out", descriptor.id), "timeout"))
            } else {
                Measurement(result("passed", reason = "alternate-query".takeIf { trace.usedAlternateQuery }), value)
            }
        } catch (_: ProbeBudgetExceeded) {
            Measurement(result("skipped", reason = "request-budget-exhausted"))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: SiteException) {
            when {
                error is SiteException.Forbidden && error.isChallenge &&
                    SiteCapability.CHALLENGE_VERIFICATION in descriptor.capabilities ->
                    Measurement(result("skipped", error, "challenge-verification-required"))
                stage == "detail" && error is SiteException.AuthRequired ->
                    Measurement(result("skipped", error, "authentication-required"))
                stage == "detail" && error is SiteException.Unsupported ->
                    Measurement(result("skipped", error, "detail-unavailable"))
                else -> Measurement(result("failed", error))
            }
        } catch (error: Exception) {
            Measurement(result("failed", SiteException.ParseError("Plugin threw an unexpected exception", descriptor.id, error)))
        }
    }

    private fun skipped(stage: String, reason: String, exception: String? = null) =
        ProbeResult(stage, "skipped", 0, emptyList(), exception, reason)

    private companion object {
        val STAGES = listOf("home", "search", "detail")
    }
}
