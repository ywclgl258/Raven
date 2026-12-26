package com.raven.app.sites.gallery

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SitePlugin
import java.net.URI

internal data class PhotoRule(
    val host: String,
    val name: String,
    val searchable: Boolean,
    val item: String?,
    val link: String?,
    val thumb: String?,
    val container: String?,
    val image: String?,
    val pager: String?,
    val jsonTitle: String?,
    val archive: String?,
    val contentPager: String?,
)

private val templates = mapOf(
    SiteId.COSBLAY to ::buildCosblayConfig,
    SiteId.FOURKHD to ::buildFourKhdConfig,
    SiteId.FOURKUP to ::buildFourKupConfig,
    SiteId.EVERIA to ::buildEveriaConfig,
)

internal object RustRuleEngine {
    data class Card(val href: String, val title: String, val cover: String)
    data class Listing(val cards: List<Card>, val pager: List<String>)

    fun validateRule(bytes: ByteArray): PhotoRule = requireNotNull(RustParsers.request(262, { bytes(bytes) }) {
        PhotoRule(
            host = text(),
            name = text(),
            searchable = flag(),
            item = text().ifEmpty { null },
            link = text().ifEmpty { null },
            thumb = text().ifEmpty { null },
            container = text().ifEmpty { null },
            image = text().ifEmpty { null },
            pager = text().ifEmpty { null },
            jsonTitle = if (hasRemaining()) text().ifEmpty { null } else null,
            archive = if (hasRemaining()) text().ifEmpty { null } else null,
            contentPager = if (hasRemaining()) text().ifEmpty { null } else null,
        )
    })

    data class Album(val title: String?, val images: List<String>)

    fun jsonFeed(page: GalleryHttpPage, rule: PhotoRule, id: SiteId): Listing {
        val result = RustParsers.request(264, {
            int(2)
            text(page.location)
            text(page.html)
            text(requireNotNull(rule.item))
            text(requireNotNull(rule.jsonTitle))
            text(requireNotNull(rule.link))
            text(rule.thumb.orEmpty())
            text(rule.pager.orEmpty())
        }) {
            Listing(List(count(12)) { Card(text(), text(), text()) }, List(count(4)) { text() })
        }
        if (result == null) throw SiteException.ParseError("JSON 图库列表格式无效", id)
        return result
    }

    fun jsonAlbum(page: GalleryHttpPage, rule: PhotoRule, id: SiteId): Album {
        val result = RustParsers.request(264, {
            int(3)
            text(page.location)
            text(page.html)
            text(requireNotNull(rule.container))
            text(requireNotNull(rule.jsonTitle))
            text(rule.image.orEmpty())
        }) { Album(text().ifBlank { null }, List(count(4)) { text() }) }
        if (result == null) throw SiteException.ParseError("JSON 图库详情格式无效", id)
        return result
    }

    fun extractFeed(page: GalleryHttpPage, item: String, link: String, thumb: String, pager: String): Listing =
        requireNotNull(RustParsers.request(264, {
            int(0)
            text(page.location)
            text(page.html)
            text(item)
            text(link)
            text(thumb)
            text(pager)
        }) {
            Listing(List(count(12)) { Card(text(), text(), text()) }, List(count(4)) { text() })
        })

    fun extractDetail(page: GalleryHttpPage, container: String, image: String, allowedHost: String): List<String> =
        requireNotNull(RustParsers.request(264, {
            int(1)
            text(page.location)
            text(page.html)
            text(container)
            text(image)
            text(allowedHost)
        }) {
            List(count(4)) { text() }
        })
}

/** Built-in templates preserve their routes. New sites use numeric /<id>.html posts. */
fun photoRulePlugin(id: SiteId, bytes: ByteArray, http: HttpClientAdapter): SitePlugin {
    require(id != SiteId.EVERIA) { "The dated archive requires the rust-rules engine" }
    return rustPhotoRulePlugin(id, bytes, http)
}

/** The catalog selects rust-rules. Operation 262 validates the data-only projection. */
fun rustPhotoRulePlugin(id: SiteId, bytes: ByteArray, http: HttpClientAdapter): SitePlugin {
    val rule = RustRuleEngine.validateRule(bytes)
    val (host, name, searchable) = rule
    val template = templates[id]?.invoke() ?: buildCosblayConfig()
    val original = template.descriptor
    val builtIn = id in templates
    require((id == SiteId.EVERIA) == EVERIA_RULE_MEDIA.matchesHost(host))
    require(!builtIn || (!searchable && rule.jsonTitle == null))
    require(if (builtIn) host == original.defaultHost else !id.isKnown)
    val descriptor = if (builtIn) original else original.copy(
        id = id, displayName = name, shortName = name, defaultHost = host,
        sections = original.sections.take(1),
        searchScopes = if (searchable) listOf(SearchScope.ALL) else emptyList(),
        capabilities = if (searchable) original.capabilities + SiteCapability.SEARCH else original.capabilities - SiteCapability.SEARCH,
        networkProfile = original.networkProfile.copy(
            referer = "https://$host/", mediaReferer = "https://$host/", mediaDomains = setOf(host),
        ),
    )
    val cards = template.cardSpec
    val images = template.imageSpec as ImageExtractionSpec.DomImages
    val config = template.copy(
        descriptor = descriptor,
        restrictMediaHosts = true,
        routeScheme = if (builtIn) template.routeScheme else PhotoRouteScheme.WordPressPath(categoryQueryParam = null),
        cardSpec = if (rule.jsonTitle != null) cards else cards.copy(
            itemSelectors = rule.item?.let(::listOf) ?: cards.itemSelectors,
            linkSelectors = rule.link?.let(::listOf) ?: cards.linkSelectors,
            thumbSelectors = rule.thumb?.let(::listOf) ?: cards.thumbSelectors,
            pagerLinkSelector = rule.pager ?: cards.pagerLinkSelector,
            primaryContainerSelector = rule.archive ?: cards.primaryContainerSelector,
        ),
        imageSpec = if (rule.jsonTitle != null) images else images.copy(
            containerSelectors = rule.container?.let(::listOf) ?: images.containerSelectors,
            imageSelector = rule.image ?: if (builtIn) images.imageSelector else "img",
            allowedUrlSubstrings = if (builtIn) images.allowedUrlSubstrings else emptySet(),
            contentPageLinkSelector = rule.contentPager ?: images.contentPageLinkSelector,
        ),
    )
    val isolated = object : HttpClientAdapter {
        private fun owns(url: String) = URI.create(url).run { scheme == "https" && rawAuthority == descriptor.defaultHost }

        override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
            require(request.siteId == id && owns(request.url))
            val response = http.execute(
                request.copy(allowCookies = false, followRedirects = false, sessionScope = RequestSessionScope.ISOLATED),
            )
            require(response.finalUrl.isBlank() || owns(response.finalUrl))
            return response
        }
    }
    // Keep dated URLs, native metadata, content pagination and stateless reader
    // addresses on the same 222/223/236 path as the bundled plugin.
    if (id == SiteId.EVERIA) return EveriaSitePlugin(WordPressPhotoEngine(config, isolated))
    return WordPressPhotoEngine(config, isolated, rustRule = rule)
}
