package com.raven.app.core.sitespi

import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteNetworkProfile

private val publicCapabilities = setOf(
    SiteCapability.FEED, SiteCapability.EXPLORE, SiteCapability.SEARCH, SiteCapability.ADVANCED_SEARCH,
    SiteCapability.DIRECTORY, SiteCapability.TAGS, SiteCapability.AUTHORS, SiteCapability.CHARACTERS,
    SiteCapability.COMMENTS, SiteCapability.RELATED, SiteCapability.LANGUAGE_FILTER,
    SiteCapability.STREAM_QUALITIES, SiteCapability.DUAL_MEDIA, SiteCapability.PREVIEW_ONLY,
    SiteCapability.LISTING_TAGS, SiteCapability.SERVER_EXCLUDE_TAGS,
)

/** Signed identity for a site with no local implementation. Inactive sites retain only this identity. */
class CatalogSite(override val descriptor: SiteDescriptor) : SitePlugin {
    init {
        with(descriptor) {
            require(!id.isKnown && id.value != "worker" && id.value.matches(Regex("[a-z0-9][a-z0-9_-]{0,39}")))
            require(listOf(displayName, shortName).all { name ->
                name.isNotBlank() && name.length <= 48 && name.none(Char::isISOControl)
            })
            require(primaryKind in supportedKinds && SiteCapability.FEED in capabilities)
            require(publicCapabilities.containsAll(capabilities))
            require(mirrorHosts.isEmpty() && nativeTagSettingsUrl == null)
            require(sections.none { it.requiresAuth || (it.mediaKind != null && it.mediaKind !in supportedKinds) })
            require(validatedOriginHost(baseUrl) == defaultHost)
            val root = defaultHost.removePrefix("www.")
            require('.' in root)
            val profile = networkProfile
            require(profile == SiteNetworkProfile(apiHosts = profile.apiHosts, mediaDomains = profile.mediaDomains))
            (profile.apiHosts + profile.mediaDomains).forEach { host ->
                require(validatedOriginHost("https://$host") == host)
                require(host == root || host.endsWith(".$root"))
            }
        }
    }

    fun verifyImplementation(plugin: SitePlugin) {
        require(plugin.descriptor == descriptor && plugin.authProvider == AuthProvider.None)
        require(plugin.feedSource != null)
        require(!descriptor.hasCapability(SiteCapability.SEARCH) || plugin.searchSource != null)
        require(!descriptor.hasCapability(SiteCapability.DIRECTORY) || plugin.directorySource != null)
        val kinds = descriptor.supportedKinds
        require(kinds.none { it.isGallery } || plugin.gallerySource != null)
        require(kinds.none { it.isVideo || it.isAudio } || plugin.videoSource != null)
        require(kinds.none { it.isNovel } || plugin.novelSource != null)
        require(kinds.none { it.isSerialComic } || plugin.seriesSource != null)
    }
}
