package com.raven.app.sites.gallery

import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.validatedOriginHost
import java.net.URI
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.jsoup.Jsoup

private val fields = setOf("engine", "host", "name", "item", "link", "thumb", "container", "image", "pager", "search")
private val simpleSelector = Regex("""[a-zA-Z0-9_.#-]+(?: [a-zA-Z0-9_.#-]+){0,4}""")

private val templates = mapOf(
    SiteId.COSBLAY to ::buildCosblayConfig,
    SiteId.FOURKHD to ::buildFourKhdConfig,
    SiteId.FOURKUP to ::buildFourKupConfig,
)

/** Built-in templates preserve their routes. New sites use numeric /<id>.html posts. */
fun photoRulePlugin(id: SiteId, bytes: ByteArray, http: HttpClientAdapter): SitePlugin {
    val json = Json.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence = true))
    require(json is JsonObject && fields.containsAll(json.keys))
    val values = json.mapValues { (_, value) ->
        require(value is JsonPrimitive && value.isString)
        value.content
    }
    require(values["engine"] == "wordpress-photo-v1")
    val host = requireNotNull(values["host"])
    require(validatedOriginHost("https://$host") == host)
    val name = requireNotNull(values["name"])
    require(name.isNotBlank() && name.length <= 48 && name.none(Char::isISOControl))
    val template = templates[id]?.invoke() ?: buildCosblayConfig()
    val original = template.descriptor
    val builtIn = id in templates
    val searchable = "search" in values
    require(!searchable || (!builtIn && values["search"] == "s"))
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
        cardSpec = cards.copy(
            itemSelectors = values.selector("item")?.let(::listOf) ?: cards.itemSelectors,
            linkSelectors = values.selector("link")?.let(::listOf) ?: cards.linkSelectors,
            thumbSelectors = values.selector("thumb")?.let(::listOf) ?: cards.thumbSelectors,
            pagerLinkSelector = values.selector("pager") ?: cards.pagerLinkSelector,
        ),
        imageSpec = images.copy(
            containerSelectors = values.selector("container")?.let(::listOf) ?: images.containerSelectors,
            imageSelector = values.selector("image") ?: if (builtIn) images.imageSelector else "img",
            allowedUrlSubstrings = if (builtIn) images.allowedUrlSubstrings else emptySet(),
        ),
    )
    val isolated = object : HttpClientAdapter {
        override suspend fun execute(request: SiteHttpRequest) = with(URI.create(request.url)) {
            require(scheme == "https" && rawAuthority == descriptor.defaultHost && request.siteId == id)
            http.execute(request.copy(allowCookies = false, followRedirects = false, sessionScope = RequestSessionScope.ISOLATED))
        }
    }
    return WordPressPhotoEngine(config, isolated)
}

private fun Map<String, String>.selector(key: String): String? = get(key)?.also {
    require(it.length <= 96 && simpleSelector.matches(it))
    Jsoup.parse("").select(it)
}
