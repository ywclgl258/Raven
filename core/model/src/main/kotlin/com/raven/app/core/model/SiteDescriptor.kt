package com.raven.app.core.model

import java.util.Locale
import kotlinx.serialization.Serializable

@Serializable
data class SiteNetworkProfile(
    val userAgent: String = DEFAULT_MOBILE_UA,
    val referer: String = "",
    val mediaReferer: String = "",
    val apiBase: String = "",
    val apiHosts: Set<String> = emptySet(),
    val mediaDomains: Set<String> = emptySet(),
    val pageIntervalMs: Long = 400L,
    val imageIntervalMs: Long = 150L,
    val disableFeedSnapshot: Boolean = false,
    val requiresAuthGate: Boolean = false,
    /** Allows reusing a user-verified challenge session through a headless WebView when OkHttp is rejected. */
    val useBrowserChallengeHtml: Boolean = false,
    /**
     * Allows same-origin `GET`/`POST` [SiteRequestKind.API] requests (in addition to `PAGE` HTML)
     * to reuse the verified browser challenge transport without requiring DOM expansion.
     */
    val useBrowserChallengeApi: Boolean = false,
) {
    companion object {
        const val DEFAULT_MOBILE_UA: String =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36"
        const val DESKTOP_WINDOWS_UA: String =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"
        const val RAVEN_API_UA: String = "Raven/1.0 (Android)"
    }
}

/**
 * Immutable declarative descriptor of a site plugin.
 * Carries everything routing, network, UI switcher, and search layers need without hard-coding site IDs.
 */
@Serializable
data class SiteDescriptor(
    val id: SiteId,
    val displayName: String,
    val shortName: String = displayName,
    val primaryKind: MediaKind,
    val supportedKinds: Set<MediaKind> = setOf(primaryKind),
    val defaultHost: String,
    val mirrorHosts: List<String> = emptyList(),
    val capabilities: Set<SiteCapability> = emptySet(),
    val accessNote: String? = null,
    val feedSorts: List<FeedSort> = listOf(FeedSort.NEWEST),
    val defaultLanguage: ComicLanguage = ComicLanguage.ALL,
    val sections: List<SiteSectionSpec> = emptyList(),
    val searchScopes: List<SearchScope> = listOf(SearchScope.ALL),
    val supportedFilters: Set<AdvancedFilterField> = emptySet(),
    val networkProfile: SiteNetworkProfile = SiteNetworkProfile(),
    val nativeTagSettingsUrl: String? = null,
    val featuredSectionIds: List<String> = emptyList(),
) {
    val baseUrl: String get() = if (defaultHost.isBlank()) "" else "https://$defaultHost"

    val allHosts: List<String>
        get() = buildList {
            if (defaultHost.isNotBlank()) add(defaultHost.lowercase(Locale.ROOT))
            mirrorHosts.forEach { host ->
                val normalized = host.trim().lowercase(Locale.ROOT)
                if (normalized.isNotBlank() && normalized !in this) add(normalized)
            }
        }

    val hasAccountWatchLater: Boolean
        get() = sections.any { it.requiresAuth && it.accountList == SiteAccountList.WATCH_LATER }

    fun hasCapability(capability: SiteCapability): Boolean = capability in capabilities

    fun matchesHost(hostname: String): Boolean {
        val candidate = hostname.trim().lowercase(Locale.ROOT)
        if (candidate.isEmpty()) return false
        return allHosts.any { known ->
            val bare = known.removePrefix("www.")
            candidate == known || candidate == bare || candidate == "www.$bare"
        }
    }

    fun matchesRequestHost(hostname: String): Boolean {
        val candidate = hostname.trim().lowercase(Locale.ROOT)
        if (candidate.isEmpty()) return false
        return matchesHost(candidate) || networkProfile.apiHosts.any { it.equals(candidate, ignoreCase = true) }
    }

    fun matchesMediaHost(hostname: String): Boolean {
        val candidate = hostname.trim().lowercase(Locale.ROOT)
        if (candidate.isEmpty()) return false
        if (matchesRequestHost(candidate)) return true
        return networkProfile.mediaDomains.any { domain ->
            val norm = domain.trim().lowercase(Locale.ROOT)
            candidate == norm || candidate.endsWith(".$norm")
        }
    }
}
