package com.raven.app.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.repository.BlockedTermsRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.model.FeatureTutorialIds
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagSubscription
import com.raven.app.core.model.UpdateInboxItem
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class SubscriptionsViewModel(
    initialSiteId: SiteId? = null,
    private val subscriptionRepository: SubscriptionRepository,
    blockedTermsRepository: BlockedTermsRepository,
    private val preferencesRepository: PreferencesRepository,
    siteRegistry: SiteRegistry,
    private val dispatchers: AppDispatchers,
    clockMs: () -> Long = System::currentTimeMillis,
    tagDictionary: TagDictionary = TagDictionary.default,
    mediaTagCacheRepository: MediaTagCacheRepository? = null,
    syncRunner: SubscriptionSyncRunner = SubscriptionSyncRunner(
        subscriptionRepository = subscriptionRepository,
        blockedTermsRepository = blockedTermsRepository,
        preferencesRepository = preferencesRepository,
        siteRegistry = siteRegistry,
        dispatchers = dispatchers,
        clockMs = clockMs,
        tagDictionary = tagDictionary,
        mediaTagCacheRepository = mediaTagCacheRepository,
    ),
    private val privateLibrary: PrivateLibraryAccess? = null,
) : ViewModel() {
    private val visibilityFlow = privateLibrary?.observe() ?: flowOf<PrivateLibraryVisibility?>(null)
    private val onlineTagSearchSites = siteRegistry.allPlugins()
        .filter { it.searchSource != null && SearchScope.TAG in it.descriptor.searchScopes }
        .map { plugin ->
            SiteFilterOption(
                siteId = plugin.id,
                label = plugin.descriptor.shortName.ifBlank { plugin.descriptor.displayName },
                primaryKind = plugin.descriptor.primaryKind,
            )
        }
    private val onlineTagSearchSiteIds = onlineTagSearchSites.mapTo(linkedSetOf()) { it.siteId }

    private fun visibleOnlineTagSearchSites(policy: PrivateLibraryVisibility?): List<SiteFilterOption> =
        onlineTagSearchSites.filter { policy?.allowsSite(it.siteId) != false }

    private val controls = MutableStateFlow(SubscriptionsControls(selectedSiteId = initialSiteId))
    private val groupActions = SubscriptionGroupActions(
        viewModelScope, dispatchers, subscriptionRepository, siteRegistry, syncRunner, controls,
    ) { visibleOnlineTagSearchSites(privateLibrary?.snapshot(includeUnlocked = true)) }
    private val refreshActions = SubscriptionRefreshActions(
        viewModelScope, dispatchers, subscriptionRepository, syncRunner, controls,
    )

    private val cachedTagsFlow = mediaTagCacheRepository?.observeAllTags() ?: flowOf(emptyMap())
    internal val inbox = subscriptionRepository.observeInbox()
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), replay = 1)
    private val repoDataFlow = combine(
        subscriptionRepository.observeAllSubscriptions(),
        subscriptionRepository.observeSavedSearches(),
        inbox,
        blockedTermsRepository.observeAllGrouped(),
        cachedTagsFlow,
        ::SubscriptionsRepoSnapshot,
    )

    val uiState: StateFlow<SubscriptionsUiState> = combine(
        repoDataFlow,
        controls,
        preferencesRepository.settings,
        visibilityFlow,
    ) { repo, ctrl, appSettings, policy ->
        repo.toUiState(
            ctrl = ctrl,
            policy = policy,
            tagDictionary = tagDictionary,
            siteRegistry = siteRegistry,
            eligibleSiteIds = onlineTagSearchSiteIds,
            visibleTagSites = visibleOnlineTagSearchSites(policy),
            showTutorial = !appSettings.hasSeenTutorial(FeatureTutorialIds.SUBSCRIPTIONS_TAGS),
        )
    }.flowOn(dispatchers.default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = SubscriptionsUiState(selectedSiteId = initialSiteId),
    )

    fun selectTab(tab: SubscriptionsTab) {
        controls.update { it.copy(selectedTab = tab) }
    }

    fun completeSubscriptionsTutorial() {
        viewModelScope.launch(dispatchers.io) {
            preferencesRepository.markTutorialSeen(FeatureTutorialIds.SUBSCRIPTIONS_TAGS)
        }
    }

    fun skipAllTutorials() {
        viewModelScope.launch(dispatchers.io) {
            preferencesRepository.markTutorialsSeen(FeatureTutorialIds.ALL)
        }
    }

    fun selectSubscriptionSite(siteId: SiteId?) {
        controls.update { it.copy(selectedSiteId = siteId) }
    }

    fun setInboxUnreadOnly(unreadOnly: Boolean) {
        controls.update { it.copy(inboxUnreadOnly = unreadOnly) }
    }

    fun selectInboxSourceFilter(filter: InboxSourceFilter) {
        controls.update { it.copy(inboxSourceFilter = filter) }
    }

    fun selectInboxSiteFilter(siteId: SiteId?) {
        controls.update { it.copy(inboxSiteFilter = siteId) }
    }

    fun updateInboxSearchQuery(query: String) {
        controls.update { it.copy(inboxSearchQuery = query) }
    }

    fun clearMessage() {
        controls.update { it.copy(message = null) }
    }

    fun markRead(id: String) {
        viewModelScope.launch(dispatchers.io) {
            subscriptionRepository.markRead(id)
        }
    }

    fun markUnread(id: String) {
        viewModelScope.launch(dispatchers.io) {
            subscriptionRepository.markUnread(id)
        }
    }

    fun markAllRead() {
        val unreadIds = uiState.value.inboxItems.filterNot { it.isRead }.map { it.id }
        if (unreadIds.isEmpty()) return
        viewModelScope.launch(dispatchers.io) {
            subscriptionRepository.markRead(unreadIds)
            controls.update { it.copy(message = "已将当前筛选的 ${unreadIds.size} 条更新标为已读") }
        }
    }

    fun markAllTagUpdatesRead() {
        viewModelScope.launch(dispatchers.io) {
            subscriptionRepository.markAllReadBySourceKind(InboxSourceKind.TAG_SUBSCRIPTION)
            controls.update { it.copy(message = "标签订阅动态已全部标为已读") }
        }
    }

    fun deleteInboxItem(entry: UpdateInboxItem) {
        viewModelScope.launch(dispatchers.io) {
            libraryActionResult { subscriptionRepository.dismissInboxItem(entry) }
                .onFailure { error ->
                    controls.update { it.copy(message = "删除动态失败：${error.message ?: "请重试"}") }
                }
        }
    }

    fun createSubscriptionGroup(
        slug: String,
        label: String,
        coverage: SubscriptionCoverage,
        selectedSiteIds: Set<SiteId>,
    ) = groupActions.save(null, slug, label, coverage, selectedSiteIds)

    fun updateSubscriptionGroup(
        group: SubscriptionGroup,
        label: String,
        coverage: SubscriptionCoverage,
        selectedSiteIds: Set<SiteId>,
    ) = groupActions.save(group, group.slug, label, coverage, selectedSiteIds)

    fun deleteSubscriptionGroup(group: SubscriptionGroup) = groupActions.delete(group)

    fun deleteSavedSearch(saved: SavedSearch) {
        viewModelScope.launch(dispatchers.io) {
            libraryActionResult { subscriptionRepository.deleteSavedSearch(saved.id) }
                .onSuccess { controls.update { it.copy(message = "已删除保存的搜索「${saved.name}」") } }
                .onFailure { error ->
                    controls.update { it.copy(message = "删除保存的搜索失败：${error.message ?: "请重试"}") }
                }
        }
    }

    fun checkSubscriptionGroup(group: SubscriptionGroup) = refreshActions.checkSubscriptionGroup(group)

    fun clearGroupEditorError() {
        controls.update { it.copy(groupSaveError = null) }
    }

    fun refreshTagUpdates() = refreshAllUpdates(
        includeTags = true,
        includeSavedSearches = false,
        includeSeries = false,
        siteFilter = controls.value.selectedSiteId,
    )

    fun refreshAllUpdates(
        includeTags: Boolean = true,
        includeSavedSearches: Boolean = true,
        includeSeries: Boolean = true,
        siteFilter: SiteId? = null,
    ) = refreshActions.refreshAllUpdates(includeTags, includeSavedSearches, includeSeries, siteFilter)

    companion object {
        const val MAX_CONCURRENT_CHECKS: Int = SubscriptionSyncRunner.MAX_CONCURRENT_CHECKS

        fun subscriptionSourceId(sub: TagSubscription): String = SubscriptionSyncRunner.subscriptionSourceId(sub)

        fun inboxEntryId(
            sourceKind: InboxSourceKind,
            sourceId: String,
            itemCompositeKey: String,
        ): String = SubscriptionSyncRunner.inboxEntryId(sourceKind, sourceId, itemCompositeKey)
    }
}
