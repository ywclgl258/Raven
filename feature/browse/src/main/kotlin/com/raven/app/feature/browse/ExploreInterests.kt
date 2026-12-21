package com.raven.app.feature.browse

import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.datastore.DiscoveryInterest
import com.raven.app.core.database.datastore.DiscoveryScope
import com.raven.app.core.database.domain.LikeRecommendationEngine
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.SmartRecommendationCard
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ExploreInterestState(
    val selection: DiscoveryInterest? = null,
    val selectionLabel: String? = null,
    val cards: List<SmartRecommendationCard> = emptyList(),
    val canChoose: Boolean = false,
    val tags: List<TagRef> = emptyList(),
)

internal data class DiscoveryCandidate(val item: MediaItem, val sectionId: String? = null)

/** A bounded view of Home data already delivered to the UI. No disk or network access. */
class DiscoveryHomeFeed {
    private val recent = MutableStateFlow<List<DiscoveryCandidate>>(emptyList())
    internal val candidates = recent.asStateFlow()

    internal fun publish(home: HomeUiState, visibility: PrivateLibraryVisibility?) {
        val site = home.activeSite
        if (home.isIncognito || site == null || home.authGateRequired || visibility?.allowsSite(site.id) == false) {
            recent.value = emptyList()
            return
        }
        if (home.isLoading) return
        val restricted = site.sections.filter { it.requiresAuth }.mapTo(mutableSetOf()) { it.id }
        recent.value = buildList {
            if (restricted.isEmpty()) addAll(home.heroItems.map(::DiscoveryCandidate))
            home.sections.asSequence().filter { it.seeAllRequest?.section !in restricted }.take(8).forEach { section ->
                section.items.take(16).forEach { add(DiscoveryCandidate(it, section.seeAllRequest?.section)) }
            }
            if (home.primaryFeedRequest?.section !in restricted) {
                home.primaryItems.take(50).forEach { add(DiscoveryCandidate(it, home.primaryFeedRequest?.section)) }
            }
        }.filter { visibility.allowsPublic(it.item) }
    }
}

// Selection drives retries; only a declared, visible fallback changes what an interest describes.
internal val ExploreUiState.interestKind
    get() = requestedSectionSpec?.fallbackMediaKind?.takeIf { kind ->
        isBrowsing && requestedSectionSpec.mediaKind == effectiveMediaKind && items.firstOrNull()?.kind == kind
    } ?: effectiveMediaKind

internal val ExploreUiState.interestSection: SiteSectionSpec?
    get() = selectedSectionSpec ?: requestedSectionSpec?.takeIf { it.fallbackMediaKind == interestKind }

internal fun SiteSectionSpec.interestLabel(kind: MediaKind): String =
    if (fallbackMediaKind == kind) "$title · ${kind.displayLabel()}" else title

internal class ExploreInterests(private val registry: SiteRegistry) {
    private var visited = emptyList<DiscoveryCandidate>()

    fun state(
        explore: ExploreUiState,
        settings: AppSettings,
        visibility: PrivateLibraryVisibility?,
        interest: DiscoveryInterest?,
        home: List<DiscoveryCandidate>,
    ): ExploreInterestState {
        val scope = explore.activeSite?.let { DiscoveryScope(it.id, explore.interestKind) }
        val canChoose = scope != null && isPublic(scope, settings, visibility)
        val chosenSection = explore.interestSection
        val isPublicResult = canChoose && (chosenSection ?: explore.requestedSectionSpec)?.requiresAuth != true
        val results = if (isPublicResult) explore.items.take(80).filter { visibility.allowsPublic(it) } else emptyList()
        visited = buildList {
            addAll(results.map { DiscoveryCandidate(it, chosenSection?.id) })
            addAll(visited.filter { !settings.isDiscoveryPrivate(it.item.siteId) && visibility.allowsPublic(it.item) })
        }.distinctBy { it.item.browseKey to it.sectionId }.take(160)
        if (settings.isIncognitoForSite(scope?.siteId) || (scope != null && scope.siteId in settings.hiddenSiteIds)) {
            return ExploreInterestState()
        }
        val saved = interest?.takeIf { isPublic(it.scope, settings, visibility) }
        val site = saved?.let { registry.get(it.scope.siteId)?.descriptor }
        val section = saved?.sectionId?.let { id -> site?.sections?.firstOrNull { it.id == id && !it.requiresAuth && !it.isDirectory } }
        val label = saved?.tag?.label?.takeIf { it.isNotBlank() } ?: section?.interestLabel(saved.scope.kind) ?: site?.let {
            "${it.displayName} · ${saved.scope.kind.displayLabel()}"
        }
        val cards = if (saved?.enabled == true && site != null && label != null && (saved.sectionId == null || section != null)) {
            val candidates = home.filter { visibility.allowsPublic(it.item) && !settings.isDiscoveryPrivate(it.item.siteId) }
            val overlaps = candidates.mapTo(mutableSetOf()) { it.item.discoveryWorkKey() }
            rankDiscoveryInterests(saved, visited + candidates, overlaps, site.displayName, label)
        } else {
            emptyList()
        }
        val tags = results.asSequence().flatMap { it.tags }
            .filter { it.discoveryTagKey() != null }.distinctBy { it.discoveryTagKey() }.take(12).toList()
        return ExploreInterestState(saved, label, cards, canChoose, tags)
    }

    fun isPublic(scope: DiscoveryScope, settings: AppSettings, visibility: PrivateLibraryVisibility?): Boolean {
        val plugin = registry.get(scope.siteId) ?: return false
        return !scope.siteId.isLocal && !settings.isDiscoveryPrivate(scope.siteId) && visibility?.restoring != true &&
            visibility?.allowsSite(scope.siteId) != false && !plugin.authProvider.requiresAuthGate &&
            !plugin.descriptor.networkProfile.requiresAuthGate && scope.kind in plugin.discoveryKinds()
    }
}

internal fun rankDiscoveryInterests(
    interest: DiscoveryInterest,
    candidates: List<DiscoveryCandidate>,
    homeKeys: Set<String>,
    siteLabel: String,
    label: String,
): List<SmartRecommendationCard> {
    if (!interest.enabled) return emptyList()
    val matches = nativeDiscoveryMatches(interest, candidates, homeKeys) ?: discoveryMatches(interest, candidates, homeKeys)
    return matches.map { SmartRecommendationCard(it.item, siteLabel, "兴趣命中 · $label", emptyList(), 0.0) }
}

internal fun nativeDiscoveryMatches(
    interest: DiscoveryInterest,
    candidates: List<DiscoveryCandidate>,
    homeKeys: Set<String>,
): List<DiscoveryCandidate>? {
    val tag = interest.tag?.discoveryTagKey()
    if (!interest.enabled || interest.tag != null && tag == null) return emptyList()
    return RustParsers.request(90, {
        text(interest.scope.siteId.value)
        text(interest.scope.kind.name)
        flag(interest.sectionId != null)
        interest.sectionId?.let(::text)
        flag(tag != null)
        if (tag != null) {
            text(tag.first)
            text(tag.second)
        }
        strings(homeKeys)
        int(candidates.size)
        for ((item, sectionId) in candidates) {
            text(item.siteId.value)
            text(item.kind.name)
            flag(sectionId != null)
            sectionId?.let(::text)
            flag(item.id.isNotBlank() && item.title.isNotBlank() && item.url.isNotBlank() && !item.isDirectoryEntryItem())
            text(item.discoveryWorkKey())
            if (tag != null) {
                int(item.tags.size)
                item.tags.forEach {
                    text(it.namespace)
                    text(it.slug)
                    text(it.label)
                }
            }
        }
    }) {
        indices(candidates.size).also { require(it.isEmpty() || it.size in 3..6) }.map(candidates::get)
    }
}

private fun discoveryMatches(
    interest: DiscoveryInterest,
    candidates: List<DiscoveryCandidate>,
    homeKeys: Set<String>,
): List<DiscoveryCandidate> {
    val selectedTag = interest.tag?.discoveryTagKey()
    val matches = candidates.asSequence()
        .filter { (item, sectionId) ->
            item.siteId == interest.scope.siteId && item.kind == interest.scope.kind &&
                item.id.isNotBlank() && item.title.isNotBlank() && item.url.isNotBlank() && !item.isDirectoryEntryItem() &&
                (interest.sectionId == null || sectionId == interest.sectionId) &&
                (interest.tag == null || selectedTag != null && item.tags.any { it.discoveryTagKey() == selectedTag })
        }
        .distinctBy { it.item.discoveryWorkKey() }
        .sortedBy { it.item.discoveryWorkKey() in homeKeys }
        .take(6)
        .toList()
    return matches.takeIf { it.size >= 3 }.orEmpty()
}

internal fun TagRef.discoveryTagKey(): Pair<String, String>? =
    LikeRecommendationEngine.canonicalTagKey(this)?.let { namespace.trim().lowercase() to it }

internal fun MediaItem.discoveryWorkKey(): String {
    if (!kind.isSerialComic) return browseKey
    val workId = sequenceOf(extra["comicId"], extra["seriesId"]).filterNotNull().firstOrNull { it.isNotBlank() } ?: id
    return "${siteId.value}:$workId"
}

private fun PrivateLibraryVisibility?.allowsPublic(item: MediaItem): Boolean =
    this?.allowsMedia(item.siteId, item.id) != false &&
        (!item.kind.isSerialComic || this?.allowsMedia(item.siteId, item.discoveryWorkKey().substringAfter(':')) != false)
