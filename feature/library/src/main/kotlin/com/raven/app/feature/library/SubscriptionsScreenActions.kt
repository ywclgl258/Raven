package com.raven.app.feature.library

import androidx.compose.runtime.Stable
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.UpdateInboxItem

/**
 * Immutable event sink for the subscriptions and global inbox screens. Built once at each screen
 * entry so child composables never receive the ViewModel.
 */
@Stable
internal class SubscriptionsScreenActions(
    val selectSubscriptionSite: (SiteId?) -> Unit,
    val clearMessage: () -> Unit,
    val checkSubscriptionGroup: (SubscriptionGroup) -> Unit,
    val refreshAllUpdates: () -> Unit,
    val createSubscriptionGroup: (String, String, SubscriptionCoverage, Set<SiteId>) -> Unit,
    val updateSubscriptionGroup: (SubscriptionGroup, String, SubscriptionCoverage, Set<SiteId>) -> Unit,
    val deleteSubscriptionGroup: (SubscriptionGroup) -> Unit,
    val deleteSavedSearch: (SavedSearch) -> Unit,
    val clearGroupEditorError: () -> Unit,
    val completeSubscriptionsTutorial: () -> Unit,
    val skipAllTutorials: () -> Unit,
    val updateInboxSearchQuery: (String) -> Unit,
    val setInboxUnreadOnly: (Boolean) -> Unit,
    val selectInboxSourceFilter: (InboxSourceFilter) -> Unit,
    val selectInboxSiteFilter: (SiteId?) -> Unit,
    val markAllRead: () -> Unit,
    val markRead: (String) -> Unit,
    val markUnread: (String) -> Unit,
    val deleteInboxItem: (UpdateInboxItem) -> Unit,
)

/** Builds the immutable action sink for the subscriptions/inbox screens; call inside `remember`. */
internal fun subscriptionsScreenActions(viewModel: SubscriptionsViewModel): SubscriptionsScreenActions =
    SubscriptionsScreenActions(
        selectSubscriptionSite = viewModel::selectSubscriptionSite,
        clearMessage = viewModel::clearMessage,
        checkSubscriptionGroup = viewModel::checkSubscriptionGroup,
        refreshAllUpdates = { viewModel.refreshAllUpdates() },
        createSubscriptionGroup = { slug, label, coverage, siteIds ->
            viewModel.createSubscriptionGroup(slug, label, coverage, siteIds)
        },
        updateSubscriptionGroup = { group, label, coverage, siteIds ->
            viewModel.updateSubscriptionGroup(group, label, coverage, siteIds)
        },
        deleteSubscriptionGroup = viewModel::deleteSubscriptionGroup,
        deleteSavedSearch = viewModel::deleteSavedSearch,
        clearGroupEditorError = viewModel::clearGroupEditorError,
        completeSubscriptionsTutorial = viewModel::completeSubscriptionsTutorial,
        skipAllTutorials = viewModel::skipAllTutorials,
        updateInboxSearchQuery = viewModel::updateInboxSearchQuery,
        setInboxUnreadOnly = viewModel::setInboxUnreadOnly,
        selectInboxSourceFilter = viewModel::selectInboxSourceFilter,
        selectInboxSiteFilter = viewModel::selectInboxSiteFilter,
        markAllRead = viewModel::markAllRead,
        markRead = viewModel::markRead,
        markUnread = viewModel::markUnread,
        deleteInboxItem = viewModel::deleteInboxItem,
    )

/** Builds the immutable action sink for the series-follow workbench; call inside `remember`. */
internal fun seriesFollowActions(workbench: SeriesFollowWorkbenchViewModel): SeriesFollowActions =
    SeriesFollowActions(
        cacheUnread = workbench::cacheUnread,
        setAutoDownload = workbench::setAutoDownload,
        markRead = workbench::markRead,
        unfollow = workbench::unfollow,
        clearMessage = { workbench.message.value = null },
    )

/** Immutable event sink for the series-follow workbench cards. */
@Stable
internal class SeriesFollowActions(
    val cacheUnread: (SeriesFollowRow) -> Unit,
    val setAutoDownload: (com.raven.app.core.model.SeriesFollow, Boolean) -> Unit,
    val markRead: (String) -> Unit,
    val unfollow: (com.raven.app.core.model.SeriesFollow) -> Unit,
    val clearMessage: () -> Unit,
)
