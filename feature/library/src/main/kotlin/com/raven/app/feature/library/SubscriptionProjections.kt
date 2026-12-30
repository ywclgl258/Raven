package com.raven.app.feature.library

import com.raven.app.core.common.RustParsers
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
    if (subscriptions.isEmpty()) return emptyList()
    return checkNotNull(
        RustParsers.request(733, {
            text("SUBSCRIPTION_GROUPS")
            strings(eligibleSiteIds.map { it.value })
            int(inbox.size)
            inbox.forEach { item ->
                flag(item.sourceKind == InboxSourceKind.TAG_SUBSCRIPTION)
                flag(item.isRead)
                text(item.sourceId)
            }
            int(subscriptions.size)
            subscriptions.forEach { sub ->
                text(sub.scope.name)
                text(sub.slug)
                text(sub.siteId.value)
                int(sub.sortOrder)
                text(sub.label)
                text(if (sub.label.isNotBlank()) subscriptionDisplayLabel(sub) else "")
                text(if (sub.scope == SearchScope.TAG) TagDisplayText.display(sub.slug) else sub.slug)
                text(SubscriptionSyncRunner.subscriptionSourceId(sub))
            }
        }) {
            val groupCount = count(Int.SIZE_BYTES * 8)
            List(groupCount) {
                val key = text()
                val scope = SearchScope.valueOf(text())
                val slug = text()
                val label = text()
                val coverage = when (int()) {
                    0 -> SubscriptionCoverage.SINGLE
                    1 -> SubscriptionCoverage.MULTI
                    2 -> SubscriptionCoverage.ALL
                    else -> error("Invalid subscription coverage code")
                }
                val siteCount = int()
                val unreadCount = int()
                val rows = indices(subscriptions.size).map { subscriptions[it] }
                SubscriptionGroup(
                    key = key,
                    slug = slug,
                    label = label,
                    scope = scope,
                    coverage = coverage,
                    subscriptions = rows,
                    siteCount = siteCount,
                    unreadCount = unreadCount,
                )
            }
        },
    ) { "Rust subscription groups (op 733) unavailable" }
}
