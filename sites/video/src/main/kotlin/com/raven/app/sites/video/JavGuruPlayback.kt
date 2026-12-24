package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.ExternalPlayerLink
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.model.withSourceId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.JsExtractor
import com.raven.app.core.sitespi.PlaybackSourceState
import com.raven.app.core.sitespi.withPlaybackSources
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.pageUriOrNull
import com.raven.app.core.sitespi.safeArray
import com.raven.app.core.sitespi.safePrimitiveContent
import com.raven.app.core.sitespi.safeString
import java.io.IOException
import kotlin.io.encoding.Base64
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

internal class JavGuruPlayback(private val site: SiteDescriptor) {
    private val search = "${site.baseUrl}/searcho/"

    fun resolve(http: HttpClientAdapter, doc: Document, detail: VideoDetail, sourceId: String? = null): Flow<VideoDetail> {
        val buttons = doc.select("a#wp-btn-iframe[data-localize], a.wp-btn-iframe__shortcode[data-localize]")
            .asSequence()
            .filter { it.attr("data-localize").isNotBlank() && it.attr("href").trim().lowercase() in pickerTargets }
            .filter { it.closest("[download], [disabled], [aria-disabled=true], [hidden], [aria-hidden=true], .ad, .ads") == null }
            .mapNotNull { button ->
                val code = playerButton.matchEntire(button.text().trim())?.groupValues?.get(1) ?: return@mapNotNull null
                val mirror = mirrors[code.uppercase()] ?: return@mapNotNull null
                mirror to button.attr("data-localize").trim()
            }.groupBy({ it.first }, { it.second })
        if (buttons.isEmpty()) return flowOf(detail)
        val picker = ExternalPlayerLink("原站选源 · ${buttons.keys.joinToString("、")}", detail.item.url, site.displayName)
        val picked = detail.copy(externalPlayers = listOf(picker))
        if (detail.streams.isNotEmpty()) return flowOf(picked)
        val localized = loaderCandidates(doc, buttons.values.flatten().toSet())
        val loaders = buttons.filterKeys { sourceId == null || it.name == sourceId }.mapNotNull { (mirror, ids) ->
            val loader = ids.distinct().firstNotNullOfOrNull { id ->
                localized[id]?.firstOrNull { url -> validLoader(url, mirror.key) }
            } ?: return@mapNotNull null
            mirror to loader
        }.toMap()
        val states = buttons.keys.associate { mirror ->
            mirror.name to if (mirror in loaders) PlaybackSourceState.CHECKING else PlaybackSourceState.EXTERNAL
        }
        return discover(JavGuruMedia(site, http), picked, loaders, states)
    }

    private fun discover(
        media: JavGuruMedia,
        detail: VideoDetail,
        loaders: Map<GuruMirror, String>,
        statuses: Map<String, PlaybackSourceState>,
    ) = flow {
        coroutineScope {
            val pending = loaders.mapValuesTo(mutableMapOf()) { (mirror, url) ->
                async { mirror to resolveMirror(media, mirror, url) }
            }
            val states = statuses.toMutableMap()
            val ready = mutableMapOf<GuruMirror, List<VideoStream>>()
            while (pending.isNotEmpty()) {
                val (mirror, result) = select<Pair<GuruMirror, Probe>> {
                    pending.values.forEach { it.onAwait { result -> result } }
                }
                pending.remove(mirror)
                states[mirror.name] = result.state
                if (result.streams.isNotEmpty()) ready[mirror] = result.streams
                if (ready.isNotEmpty()) {
                    val streams = loaders.keys.flatMap { ready[it].orEmpty() }
                    emit(detail.copy(streams = streams).withPlaybackSources(states))
                }
            }
            if (ready.isEmpty()) emit(detail.withPlaybackSources(states))
        }
    }

    private data class Probe(
        val state: PlaybackSourceState,
        val streams: List<VideoStream> = emptyList(),
    )

    private suspend fun resolveMirror(
        media: JavGuruMedia,
        mirror: GuruMirror,
        loader: String,
    ): Probe = try {
        val streams = withTimeoutOrNull(15_000L) {
            val config = media.siteRequest(loader, SiteRequestKind.PAGE)
            val target = redirectUrl(VideoSiteSupport.ensureSuccess(config, site.id), mirror.key)
                ?: return@withTimeoutOrNull emptyList()
            // Read the redirect ourselves. A browser navigation would lose both the hop and its trust boundary.
            val redirect = media.siteRequest(target, SiteRequestKind.API)
            val embed = redirect.header("Location")?.takeIf { redirect.code == 302 }
                ?: return@withTimeoutOrNull emptyList()
            media.resolve(mirror, embed).map { it.withSourceId(mirror.name) }
        }
        if (streams.isNullOrEmpty()) mirror.unavailable(if (streams == null) "timeout" else "unavailable")
        else Probe(PlaybackSourceState.READY, streams)
    } catch (error: SiteException.RegionRestricted) {
        Probe(PlaybackSourceState.REGION_RESTRICTED)
    } catch (error: SiteException) {
        if (error is SiteException.Cancelled) throw error
        mirror.unavailable(error.javaClass.simpleName)
    } catch (error: IOException) {
        mirror.unavailable(error.javaClass.simpleName)
    } catch (error: IllegalArgumentException) {
        mirror.unavailable("invalid player data")
    }

    private fun GuruMirror.unavailable(reason: String): Probe {
        RavenLog.w("JavGuru", "$name unavailable ($reason)")
        return Probe(PlaybackSourceState.FAILED)
    }

    private fun loaderCandidates(doc: Document, ids: Set<String>) =
        doc.select("script:not([src])").asSequence().map { it.data() }.filter { "iframe_url" in it }
            .flatMap { script ->
                localize.findAll(script).filter { it.groupValues[1] in ids }.mapNotNull { match ->
                    decodeLoader(script, match)?.let { match.groupValues[1] to it }
                }
            }.groupBy({ it.first }, { it.second })

    private fun decodeLoader(script: String, match: MatchResult): String? = try {
        script.objectAt(match)?.safeString("iframe_url")?.takeIf { it.length in 1..8192 }
            ?.let { Base64.decode(it).decodeToString() }
    } catch (error: IllegalArgumentException) {
        RavenLog.w("JavGuru", "Invalid loader data (${error.javaClass.simpleName})")
        null
    }

    private fun validLoader(url: String, key: String): Boolean {
        val uri = site.pageUriOrNull(url) ?: return false
        if (!url.startsWith("$search?") || uri.rawFragment != null) return false
        val query = VideoSiteSupport.parseQueryParams(uri)
        val param = "${key}d"
        val token = query[param]?.singleOrNull() ?: return false
        return query.keys.all { it == param || it == "bg" } && tokenPart.matches(token)
    }

    private data class RedirectOutcome(val url: String?)

    internal fun redirectUrl(html: String, key: String): String? {
        RustParsers.request(426, {
            text(search)
            text(key)
            text(html)
        }) {
            RedirectOutcome(if (flag()) text() else null)
        }?.let { return it.url }

        val doc = Jsoup.parse(html)
        val cfg = doc.select("script:not([src])").firstNotNullOfOrNull {
            val script = it.data()
            script.objectAt(configAssignment.find(script), singleQuotes = true)
        } ?: return null
        if (cfg.safeString("base") != search || cfg.safeString("rtype") != key) return null
        val carrier = doc.getElementById(cfg.safeString("cid")) ?: return null
        val keys = cfg.safeArray("keys")?.map { it.safePrimitiveContent().orEmpty() } ?: return null
        if (keys.size != 3 || keys.distinct().size != 3 || !keys.all(dataAttribute::matches)) return null
        val parts = keys.map(carrier::attr)
        if (!parts.all(tokenPart::matches)) return null
        return "$search?${key}r=${parts.joinToString("").reversed()}"
    }

    private fun String.objectAt(match: MatchResult?, singleQuotes: Boolean = false): JsonObject? {
        val raw = JsExtractor.extractBalanced(this, match?.range?.last ?: return null) ?: return null
        return json.parseToJsonElement(if (singleQuotes) raw.replace('\'', '"') else raw) as? JsonObject
    }

    private companion object {
        val mirrors = GuruMirror.entries.associateBy { it.name }
        val playerButton = Regex("""STREAM\s*([A-Z]{2})""", RegexOption.IGNORE_CASE)
        val pickerTargets = setOf("", "#", "javascript:;", "javascript:void(0)", "javascript:void(0);")
        val json = Json { isLenient = true }
        val localize = Regex("""\bvar\s+(\w+)\s*=\s*\{""")
        val configAssignment = Regex("""\bwindow\.cfg\s*=\s*\{""")
        val dataAttribute = Regex("""data-[a-zA-Z0-9_-]{1,64}""")
        val tokenPart = Regex("""[a-zA-Z0-9]{1,256}""")
    }
}
