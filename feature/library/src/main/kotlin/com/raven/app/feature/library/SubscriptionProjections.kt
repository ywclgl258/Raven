package com.raven.app.feature.library

import com.raven.app.core.common.TagDisplayText
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagSubscription
import com.raven.app.core.model.UpdateInboxItem

/** Display label for a subscription row: tag scopes strip `#` and use Simplified Chinese; names stay verbatim. */
internal fun subscriptionDisplayLabel(sub: TagSubscription): String {
    val raw = sub.label.ifBlank { sub.slug }
    return if (sub.scope == SearchScope.TAG) TagDisplayText.display(raw) else raw
}

/** Historical inbox rows persist raw labels; tag-scope source labels are normalized at display time. */
internal fun inboxEntryWithDisplayLabel(entry: UpdateInboxItem): UpdateInboxItem {
    if (entry.sourceKind != InboxSourceKind.TAG_SUBSCRIPTION) return entry
    val scope = entry.sourceId.split(':').getOrNull(1)
    return if (scope == SearchScope.TAG.name) entry.copy(sourceLabel = TagDisplayText.display(entry.sourceLabel)) else entry
}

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
            label = sortedRows.firstOrNull { it.label.isNotBlank() }?.let(::subscriptionDisplayLabel)
                ?: if (scope == SearchScope.TAG) TagDisplayText.display(slug) else slug,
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
