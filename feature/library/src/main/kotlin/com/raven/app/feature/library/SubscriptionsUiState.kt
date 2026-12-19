package com.raven.app.feature.library

import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagSubscription
import com.raven.app.core.model.UpdateInboxItem

enum class SubscriptionsTab(val label: String) {
    SETTINGS("订阅设置"),
    FEED("订阅动态"),
}

/** Site coverage of a logical subscription group derived from per-site [TagSubscription] rows. */
enum class SubscriptionCoverage(val label: String) {
    SINGLE("单站点"),
    MULTI("多站点"),
    ALL("全站点"),
}

data class SubscriptionGroup(
    val key: String,
    val slug: String,
    val label: String,
    val scope: SearchScope,
    val coverage: SubscriptionCoverage,
    val subscriptions: List<TagSubscription>,
    val siteCount: Int,
    val unreadCount: Int,
) {
    val siteIds: Set<SiteId> get() = subscriptions.mapTo(linkedSetOf()) { it.siteId }
    val sourceIds: Set<String> get() = subscriptions.mapTo(linkedSetOf()) { SubscriptionSyncRunner.subscriptionSourceId(it) }
}

enum class InboxSourceFilter(val label: String, val kind: InboxSourceKind?) {
    ALL("全部来源", null),
    TAG_SUBSCRIPTION("标签订阅", InboxSourceKind.TAG_SUBSCRIPTION),
    SAVED_SEARCH("保存的搜索", InboxSourceKind.SAVED_SEARCH),
    SERIES_FOLLOW("作品追更", InboxSourceKind.SERIES_FOLLOW),
}

data class InboxRefreshProgress(
    val isRefreshing: Boolean = false,
    val completedSources: Int = 0,
    val totalSources: Int = 0,
    val newlyDiscoveredCount: Int = 0,
    val baselinedSourceCount: Int = 0,
    val failedSourceCount: Int = 0,
)

data class SubscriptionsUiState(
    /** True only until the first real snapshot arrives so the inbox can show a gated skeleton. */
    val isLoading: Boolean = false,
    val selectedTab: SubscriptionsTab = SubscriptionsTab.SETTINGS,
    val selectedSiteId: SiteId? = null,
    val subscriptionGroups: List<SubscriptionGroup> = emptyList(),
    val visibleSubscriptionGroups: List<SubscriptionGroup> = emptyList(),
    val onlineTagSearchSites: List<SiteFilterOption> = emptyList(),
    val savedSearches: List<SavedSearch> = emptyList(),
    val aggregatedTagFeed: List<UpdateInboxItem> = emptyList(),
    val inboxItems: List<UpdateInboxItem> = emptyList(),
    val inboxUnreadOnly: Boolean = false,
    val inboxSourceFilter: InboxSourceFilter = InboxSourceFilter.ALL,
    val inboxSiteFilter: SiteId? = null,
    val inboxSearchQuery: String = "",
    val totalInboxCount: Int = 0,
    val unreadCount: Int = 0,
    val unreadTagCount: Int = 0,
    val unreadSavedSearchCount: Int = 0,
    val unreadSeriesCount: Int = 0,
    val subscriptionSiteOptions: List<SiteFilterOption> = emptyList(),
    val inboxSiteOptions: List<SiteFilterOption> = emptyList(),
    val siteLabels: Map<SiteId, String> = emptyMap(),
    val refreshProgress: InboxRefreshProgress = InboxRefreshProgress(),
    val checkingSourceIds: Set<String> = emptySet(),
    val showSubscriptionsTutorial: Boolean = false,
    val message: String? = null,
    /** Editor sheet state: keep it open while the write is in flight and surface inline errors. */
    val isSavingGroup: Boolean = false,
    val groupSaveError: String? = null,
    /** Increments after a successful save so the sheet can close on its own. */
    val groupSaveToken: Int = 0,
)

internal val SubscriptionsUiState.hasInboxFilters: Boolean
    get() = inboxSearchQuery.isNotBlank() || inboxUnreadOnly ||
        inboxSourceFilter != InboxSourceFilter.ALL || inboxSiteFilter != null

/** Wrapper passed through Koin `parametersOf(...)` to avoid `@JvmInline value class` boxing issues. */
data class SubscriptionsParams(val initialSiteId: SiteId? = null)

internal data class SubscriptionsControls(
    val selectedTab: SubscriptionsTab = SubscriptionsTab.SETTINGS,
    val selectedSiteId: SiteId? = null,
    val inboxUnreadOnly: Boolean = false,
    val inboxSourceFilter: InboxSourceFilter = InboxSourceFilter.ALL,
    val inboxSiteFilter: SiteId? = null,
    val inboxSearchQuery: String = "",
    val refreshingSourceIds: Set<String> = emptySet(),
    val groupChecks: Map<String, Set<String>> = emptyMap(),
    val refreshProgress: InboxRefreshProgress = InboxRefreshProgress(),
    val message: String? = null,
    val isSavingGroup: Boolean = false,
    val groupSaveError: String? = null,
    val groupSaveToken: Int = 0,
)
