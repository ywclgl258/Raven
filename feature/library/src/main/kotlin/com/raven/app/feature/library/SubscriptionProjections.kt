package com.raven.app.feature.library

import com.raven.app.core.common.ContentFilter
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.TagSubscription
import com.raven.app.core.model.UpdateInboxItem

internal fun deriveSubscriptionGroups(
    subscriptions: List<TagSubscription>,
    inbox: List<UpdateInboxItem>,
    eligibleSiteIds: Set<SiteId>,
): List<SubscriptionGroup> {
    val unreadBySource = inbox.filter { it.sourceKind == InboxSourceKind.TAG_SUBSCRIPTION && !it.isRead }
        .groupingBy { it.sourceId }.eachCount()
    return subscriptions.groupBy { it.scope to it.slug }.map { (key, rows) ->
        val (scope, slug) = key
        val sortedRows = rows.sortedWith(
            compareBy<TagSubscription> { it.siteId.value }.thenBy { it.sortOrder }.thenBy { it.label },
        )
        val siteIds = sortedRows.mapTo(linkedSetOf()) { it.siteId }
        val sourceIds = sortedRows.mapTo(linkedSetOf()) { SubscriptionSyncRunner.subscriptionSourceId(it) }
        val coverage = when {
            siteIds.size <= 1 -> SubscriptionCoverage.SINGLE
            eligibleSiteIds.size > 1 && siteIds.containsAll(eligibleSiteIds) -> SubscriptionCoverage.ALL
            else -> SubscriptionCoverage.MULTI
        }
        SubscriptionGroup(
            key = "${scope.name}:$slug",
            slug = slug,
            label = sortedRows.firstOrNull { it.label.isNotBlank() }?.label ?: slug,
            scope = scope,
            coverage = coverage,
            subscriptions = sortedRows,
            siteCount = siteIds.size,
            unreadCount = sourceIds.sumOf { unreadBySource[it] ?: 0 },
        )
    }.sortedWith(
        compareBy<SubscriptionGroup> { group -> group.subscriptions.minOf { it.sortOrder } }
            .thenBy { it.label.lowercase() }
            .thenBy { it.scope.name }
            .thenBy { it.slug },
    )
}

internal fun filterInboxEntries(
    entries: List<UpdateInboxItem>,
    blockedBySite: Map<SiteId, List<String>>,
    cachedTagsByKey: Map<String, List<TagRef>>,
    tagDictionary: TagDictionary,
): List<UpdateInboxItem> {
    if (entries.isEmpty() || blockedBySite.isEmpty()) return entries
    val globalTerms = blockedBySite[SiteId.GLOBAL].orEmpty()
    return entries.filter { entry ->
        val siteTerms = blockedBySite[entry.item.siteId].orEmpty()
        val effectiveTerms = when {
            globalTerms.isEmpty() -> siteTerms
            siteTerms.isEmpty() -> globalTerms
            else -> globalTerms + siteTerms
        }
        effectiveTerms.isEmpty() || ContentFilter.isAllowed(
            item = entry.item,
            blockedTerms = effectiveTerms,
            tagDictionary = tagDictionary,
            extraTags = cachedTagsByKey[entry.item.compositeKey].orEmpty(),
        )
    }
}
