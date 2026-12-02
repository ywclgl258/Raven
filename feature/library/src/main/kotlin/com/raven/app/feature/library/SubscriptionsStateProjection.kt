package com.raven.app.feature.library

import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.TagSubscription
import com.raven.app.core.model.UpdateInboxItem
import com.raven.app.core.sitespi.SiteRegistry

internal data class SubscriptionsRepoSnapshot(
    val subscriptions: List<TagSubscription>,
    val savedSearches: List<SavedSearch>,
    val inbox: List<UpdateInboxItem>,
    val blockedBySite: Map<SiteId, List<String>>,
    val cachedTagsByKey: Map<String, List<TagRef>>,
)

internal fun SubscriptionsRepoSnapshot.toUiState(
    ctrl: SubscriptionsControls,
    policy: PrivateLibraryVisibility?,
    tagDictionary: TagDictionary,
    siteRegistry: SiteRegistry,
    eligibleSiteIds: Set<SiteId>,
    visibleTagSites: List<SiteFilterOption>,
    showTutorial: Boolean,
): SubscriptionsUiState {
    val allSubs = if (policy == null) subscriptions else subscriptions.filter { policy.allowsSite(it.siteId) }
    val visibleSearches = if (policy == null) savedSearches else savedSearches.filter { saved ->
        saved.siteIds.isEmpty() || saved.siteIds.any { policy.allowsSite(it) }
    }
    val visibleInbox = if (policy == null) inbox else inbox.filter { policy.allowsMedia(it.item.siteId, it.item.id) }
    val allInbox = filterInboxEntries(visibleInbox, blockedBySite, cachedTagsByKey, tagDictionary)
    val sortedSubs = allSubs.sortedWith(compareBy<TagSubscription> { it.siteId.value }.thenBy { it.sortOrder })
    val activeSiteFilter = ctrl.selectedSiteId
    val sortedInbox = allInbox.sortedByDescending { it.discoveredAt }
    val allGroups = deriveSubscriptionGroups(sortedSubs, sortedInbox, eligibleSiteIds)
    val visibleGroups = if (activeSiteFilter == null) allGroups else allGroups.filter { activeSiteFilter in it.siteIds }
    val tagFeed = sortedInbox.filter { entry ->
        entry.sourceKind == InboxSourceKind.TAG_SUBSCRIPTION &&
            (activeSiteFilter == null || entry.item.siteId == activeSiteFilter)
    }
    val allPresentSites = buildList {
        allSubs.forEach { add(it.siteId) }
        allInbox.forEach { add(it.item.siteId) }
        visibleSearches.forEach { search -> search.siteIds.forEach { add(it) } }
        if (activeSiteFilter != null) add(activeSiteFilter)
    }
    return SubscriptionsUiState(
        selectedTab = ctrl.selectedTab,
        selectedSiteId = activeSiteFilter,
        subscriptionGroups = allGroups,
        visibleSubscriptionGroups = visibleGroups,
        onlineTagSearchSites = visibleTagSites,
        savedSearches = visibleSearches,
        aggregatedTagFeed = tagFeed,
        inboxItems = filterInbox(sortedInbox, ctrl, siteRegistry),
        inboxUnreadOnly = ctrl.inboxUnreadOnly,
        inboxSourceFilter = ctrl.inboxSourceFilter,
        inboxSiteFilter = ctrl.inboxSiteFilter,
        inboxSearchQuery = ctrl.inboxSearchQuery,
        totalInboxCount = sortedInbox.size,
        unreadCount = sortedInbox.count { !it.isRead },
        unreadTagCount = sortedInbox.count { !it.isRead && it.sourceKind == InboxSourceKind.TAG_SUBSCRIPTION },
        unreadSavedSearchCount = sortedInbox.count { !it.isRead && it.sourceKind == InboxSourceKind.SAVED_SEARCH },
        unreadSeriesCount = sortedInbox.count { !it.isRead && it.sourceKind == InboxSourceKind.SERIES_FOLLOW },
        subscriptionSiteOptions = siteRegistry.buildSiteFilterOptions(allSubs.map { it.siteId }),
        inboxSiteOptions = siteRegistry.buildSiteFilterOptions(allInbox.map { it.item.siteId }),
        siteLabels = allPresentSites.distinct().associateWith { siteRegistry.displayNameFor(it) },
        refreshProgress = ctrl.refreshProgress,
        checkingSourceIds = ctrl.refreshingSourceIds + ctrl.groupChecks.values.flatten(),
        showSubscriptionsTutorial = showTutorial,
        message = ctrl.message,
        isSavingGroup = ctrl.isSavingGroup,
        groupSaveError = ctrl.groupSaveError,
        groupSaveToken = ctrl.groupSaveToken,
    )
}

private fun filterInbox(
    inbox: List<UpdateInboxItem>,
    controls: SubscriptionsControls,
    siteRegistry: SiteRegistry,
): List<UpdateInboxItem> {
    val query = controls.inboxSearchQuery.trim()
    return inbox.filter { entry ->
        val matchesUnread = !controls.inboxUnreadOnly || !entry.isRead
        val matchesSource = controls.inboxSourceFilter.kind == null || entry.sourceKind == controls.inboxSourceFilter.kind
        val matchesSite = controls.inboxSiteFilter == null || entry.item.siteId == controls.inboxSiteFilter
        val matchesQuery = query.isEmpty() ||
            entry.item.title.contains(query, ignoreCase = true) ||
            entry.sourceLabel.contains(query, ignoreCase = true) ||
            entry.item.siteId.value.contains(query, ignoreCase = true) ||
            siteRegistry.displayNameFor(entry.item.siteId).contains(query, ignoreCase = true)
        matchesUnread && matchesSource && matchesSite && matchesQuery
    }
}
