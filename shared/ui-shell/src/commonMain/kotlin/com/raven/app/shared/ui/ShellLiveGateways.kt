package com.raven.app.shared.ui

import androidx.compose.runtime.staticCompositionLocalOf
import com.raven.app.shared.bridge.RavenCoreBridge
import com.raven.app.shared.bridge.port.VideoMediaRequest
import com.raven.app.shared.bridge.port.VideoSubtitleTrack
import com.raven.app.shared.browse.model.BrowseCardItem
import com.raven.app.shared.browse.model.BrowseSiteTab
import com.raven.app.shared.reader.model.ReaderChapterItem
import com.raven.app.shared.reader.model.ReaderPageItem
import com.raven.app.shared.reader.model.ReaderWorkDetail
import com.raven.app.shared.reader.state.ReaderGateway
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Lightweight lazy catalog of available site plugins injected into [RavenV2Shell]. */
class RavenLazyPluginCatalog(
    val sites: List<BrowseSiteTab>,
    val ensureLoaded: suspend (String) -> Unit,
)

/** Provides a platform-supplied lazy WASM plugin catalog without expanding [RavenV2Shell] parameters. */
val LocalRavenPluginCatalog = staticCompositionLocalOf<RavenLazyPluginCatalog?> { null }

/** Live [ReaderGateway] backed by Rust `raven-plugin-host` via [RavenCoreBridge]. */
internal class BridgeReaderGateway(
    private val bridge: RavenCoreBridge,
    private val ensurePluginLoaded: suspend (String) -> Unit,
    private val selectedProvider: () -> BrowseCardItem?,
) : ReaderGateway {
    override suspend fun loadWork(siteId: String, workId: String, chapterId: String?): ReaderWorkDetail {
        val card = selectedProvider()
        val targetUrl = card?.url.orEmpty()
        if (targetUrl.isBlank() || siteId == "sample-echo") {
            return fallbackDetail(siteId, workId, chapterId, card)
        }
        return try {
            ensurePluginLoaded(siteId)
            val detail = bridge.pluginLoadGalleryDetail(siteId, targetUrl)
            val pages = detail.pages.map { ref ->
                val direct = ref.thumbnailUrl?.takeIf(String::isNotBlank) ?: ref.pageUrl
                ReaderPageItem(index = ref.index, url = direct)
            }
            val resolvedPages = if (pages.isNotEmpty()) pages else listOfNotNull(
                detail.item.coverUrl.takeIf(String::isNotBlank)?.let { ReaderPageItem(0, it) },
            )
            ReaderWorkDetail(
                siteId = siteId,
                workId = detail.item.id.ifBlank { workId },
                title = detail.item.title.ifBlank { card?.title ?: workId },
                chapters = listOf(
                    ReaderChapterItem(
                        id = "default",
                        title = detail.item.title.ifBlank { "正文" },
                        order = 0,
                        pageCount = resolvedPages.size,
                    ),
                ),
                activeChapterId = chapterId ?: "default",
                pages = resolvedPages,
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            fallbackDetail(siteId, workId, chapterId, card)
        }
    }

    override suspend fun loadChapterPages(siteId: String, workId: String, chapterId: String): List<ReaderPageItem> =
        loadWork(siteId, workId, chapterId).pages

    override suspend fun saveProgress(siteId: String, workId: String, chapterId: String, pageIndex: Int) = Unit

    private fun fallbackDetail(
        siteId: String,
        workId: String,
        chapterId: String?,
        card: BrowseCardItem?,
    ): ReaderWorkDetail {
        val cover = card?.coverUrl.orEmpty()
        val title = card?.title ?: workId
        val pages = if (cover.isNotBlank()) listOf(ReaderPageItem(index = 0, url = cover)) else emptyList()
        return ReaderWorkDetail(
            siteId = siteId,
            workId = workId,
            title = title,
            chapters = listOf(ReaderChapterItem(id = "default", title = title, order = 0, pageCount = pages.size)),
            activeChapterId = chapterId ?: "default",
            pages = pages,
        )
    }
}

/** Resolves a live [VideoMediaRequest] from the site's WASM plugin, falling back to [card.url]. */
internal suspend fun resolveLiveVideoRequest(
    bridge: RavenCoreBridge,
    ensurePluginLoaded: suspend (String) -> Unit,
    card: BrowseCardItem,
): VideoMediaRequest {
    if (card.url.isBlank() || card.siteId == "sample-echo") {
        return VideoMediaRequest(streamUrl = card.url, title = card.title, siteId = card.siteId)
    }
    return try {
        ensurePluginLoaded(card.siteId)
        val detail = bridge.pluginLoadVideoDetail(card.siteId, card.url)
        val bestStream = detail.streams.maxByOrNull { it.qualityHeight ?: 0 } ?: detail.streams.firstOrNull()
        val streamUrl = bestStream?.url?.takeIf(String::isNotBlank) ?: card.url
        val headers = decodeHeadersJson(bestStream?.headersJson.orEmpty())
        val subtitles = detail.subtitles.mapIndexed { index, sub ->
            VideoSubtitleTrack(
                id = "sub-$index",
                label = sub.label,
                language = sub.language,
                url = sub.url,
                external = true,
            )
        }
        VideoMediaRequest(
            streamUrl = streamUrl,
            title = detail.item.title.ifBlank { card.title },
            headers = headers,
            subtitles = subtitles,
            siteId = card.siteId,
        )
    } catch (ce: CancellationException) {
        throw ce
    } catch (_: Exception) {
        VideoMediaRequest(streamUrl = card.url, title = card.title, siteId = card.siteId)
    }
}

private fun decodeHeadersJson(raw: String): Map<String, String> {
    if (raw.isBlank() || raw == "{}") return emptyMap()
    return runCatching {
        val obj = Json.parseToJsonElement(raw) as? JsonObject ?: return emptyMap()
        obj.mapValues { (_, v) -> v.jsonPrimitive.content }
    }.getOrDefault(emptyMap())
}
