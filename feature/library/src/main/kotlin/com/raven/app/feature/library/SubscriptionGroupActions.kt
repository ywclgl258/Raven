package com.raven.app.feature.library

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.TagDisplayText
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagSubscription
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class SubscriptionGroupActions(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val subscriptionRepository: SubscriptionRepository,
    private val siteRegistry: SiteRegistry,
    private val syncRunner: SubscriptionSyncRunner,
    private val controls: MutableStateFlow<SubscriptionsControls>,
    private val visibleOnlineTagSearchSites: () -> List<SiteFilterOption>,
) {
    private val groupSaveMutex = Mutex()

    fun delete(group: SubscriptionGroup) {
        scope.launch(dispatchers.io) {
            group.subscriptions.forEach { unsubscribe(it) }
            controls.update { it.copy(message = "已删除订阅「${group.label}」") }
        }
    }

    fun save(
        existingGroup: SubscriptionGroup?,
        slug: String,
        label: String,
        coverage: SubscriptionCoverage,
        selectedSiteIds: Set<SiteId>,
    ) {
        val cleanSlug = (existingGroup?.slug ?: slug).trim()
        if (cleanSlug.isEmpty()) {
            controls.update { it.copy(groupSaveError = "标签 Slug 不能为空") }
            return
        }
        val rawLabel = label.trim().ifBlank { cleanSlug }
        val searchScope = existingGroup?.scope ?: SearchScope.TAG
        val cleanLabel = if (searchScope == SearchScope.TAG) TagDisplayText.display(rawLabel) else rawLabel
        controls.update { it.copy(isSavingGroup = true, groupSaveError = null) }
        scope.launch(dispatchers.io) {
            // Serialize edits while the sheet reports the save as in flight.
            groupSaveMutex.withLock {
                try {
                    val allRows = subscriptionRepository.observeAllSubscriptions().first()
                    val currentRows = existingGroup?.subscriptions
                        ?: allRows.filter { it.slug == cleanSlug && it.scope == searchScope }
                    val targetSiteIds = when (coverage) {
                        SubscriptionCoverage.ALL -> visibleOnlineTagSearchSites().mapTo(linkedSetOf()) { it.siteId }
                        SubscriptionCoverage.SINGLE -> selectedSiteIds.take(1).toSet()
                        SubscriptionCoverage.MULTI -> selectedSiteIds
                    }
                    val validationMessage = validateCoverage(coverage, targetSiteIds)
                    if (validationMessage != null) {
                        controls.update { it.copy(isSavingGroup = false, groupSaveError = validationMessage) }
                        return@launch
                    }
                    val currentSiteIds = currentRows.mapTo(linkedSetOf()) { it.siteId }
                    updateRows(currentRows, targetSiteIds, currentSiteIds, cleanSlug, cleanLabel, searchScope)
                    val action = when {
                        existingGroup != null -> "已更新订阅"
                        currentSiteIds.isNotEmpty() -> "已合并订阅"
                        else -> "已添加订阅"
                    }
                    controls.update {
                        it.copy(
                            isSavingGroup = false,
                            groupSaveError = null,
                            groupSaveToken = it.groupSaveToken + 1,
                            message = "$action「$cleanLabel」",
                        )
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (error: Throwable) {
                    controls.update {
                        it.copy(
                            isSavingGroup = false,
                            groupSaveError = "保存订阅失败：${error.message ?: "请稍后重试"}",
                        )
                    }
                }
            }
        }
    }

    private fun validateCoverage(coverage: SubscriptionCoverage, targets: Set<SiteId>): String? = when (coverage) {
        SubscriptionCoverage.ALL -> if (targets.isEmpty()) "当前没有支持在线标签搜索的站点" else null
        SubscriptionCoverage.SINGLE -> if (targets.isEmpty()) "请至少选择一个站点" else null
        SubscriptionCoverage.MULTI -> when (targets.size) {
            0 -> "请至少选择一个站点"
            1 -> "多站点订阅至少选择两个站点"
            else -> null
        }
    }

    private suspend fun updateRows(
        currentRows: List<TagSubscription>,
        targetSiteIds: Set<SiteId>,
        currentSiteIds: Set<SiteId>,
        slug: String,
        label: String,
        scope: SearchScope,
    ) {
        currentRows.filter { it.siteId !in targetSiteIds }.forEach { unsubscribe(it) }
        (targetSiteIds - currentSiteIds).forEach { siteId ->
            val baseUrl = siteRegistry.get(siteId)?.descriptor?.baseUrl.orEmpty()
            subscriptionRepository.subscribe(TagSubscription(siteId = siteId, slug = slug, label = label, url = baseUrl, scope = scope))
        }
        currentRows.filter { it.siteId in targetSiteIds && it.label != label }.forEach { sub ->
            subscriptionRepository.renameSubscription(siteId = sub.siteId, slug = sub.slug, scope = sub.scope, newLabel = label)
        }
    }

    private suspend fun unsubscribe(sub: TagSubscription) {
        subscriptionRepository.unsubscribe(sub.siteId, sub.slug, sub.scope)
        syncRunner.clearSourceBaseline(SubscriptionSyncRunner.subscriptionSourceId(sub))
    }
}
