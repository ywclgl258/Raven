package com.raven.app.feature.library

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class SubscriptionRefreshActions(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val subscriptionRepository: SubscriptionRepository,
    private val syncRunner: SubscriptionSyncRunner,
    private val controls: MutableStateFlow<SubscriptionsControls>,
) {
    private var refreshJob: Job? = null

    fun checkSubscriptionGroup(group: SubscriptionGroup) {
        val sourceIds = group.sourceIds
        if (sourceIds.isEmpty()) return
        scope.launch(dispatchers.io) {
            controls.update { it.copy(checkingSourceIds = it.checkingSourceIds + sourceIds) }
            try {
                val summary = syncRunner.syncTags(group.subscriptions, forceRefresh = true)
                controls.update { it.copy(message = groupCheckMessage(group.label, summary)) }
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Throwable) {
                controls.update {
                    it.copy(message = "检查「${group.label}」失败：${error.message ?: "请稍后重试"}")
                }
            } finally {
                controls.update { it.copy(checkingSourceIds = it.checkingSourceIds - sourceIds) }
            }
        }
    }

    fun refreshAllUpdates(
        includeTags: Boolean,
        includeSavedSearches: Boolean,
        includeSeries: Boolean,
        siteFilter: SiteId?,
    ) {
        if (controls.value.refreshProgress.isRefreshing) return
        refreshJob?.cancel()
        refreshJob = scope.launch(dispatchers.io) {
            val totalSources = countSources(includeTags, includeSavedSearches, includeSeries, siteFilter)
            if (totalSources == 0) {
                controls.update { it.copy(message = "暂无可检查的订阅或追更作品") }
                return@launch
            }
            controls.update {
                it.copy(refreshProgress = InboxRefreshProgress(isRefreshing = true, totalSources = totalSources))
            }
            try {
                val summary = syncRunner.syncAll(
                    includeTags = includeTags,
                    includeSavedSearches = includeSavedSearches,
                    includeSeries = includeSeries,
                    siteFilter = siteFilter,
                    onSourceStarted = { sourceId ->
                        controls.update { it.copy(checkingSourceIds = it.checkingSourceIds + sourceId) }
                    },
                    onSourceFinished = ::recordProgressTick,
                    forceRefresh = true,
                )
                controls.update {
                    it.copy(
                        refreshProgress = it.refreshProgress.copy(isRefreshing = false),
                        checkingSourceIds = emptySet(),
                        message = summary.toStatusMessage(),
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Throwable) {
                controls.update { it.copy(message = "检查更新失败：${error.message ?: "请稍后重试"}") }
            } finally {
                controls.update {
                    it.copy(refreshProgress = it.refreshProgress.copy(isRefreshing = false), checkingSourceIds = emptySet())
                }
            }
        }
    }

    private suspend fun countSources(
        includeTags: Boolean,
        includeSavedSearches: Boolean,
        includeSeries: Boolean,
        siteFilter: SiteId?,
    ): Int {
        val tagCount = if (includeTags) {
            subscriptionRepository.observeAllSubscriptions().first().count { siteFilter == null || it.siteId == siteFilter }
        } else 0
        val savedCount = if (includeSavedSearches) {
            subscriptionRepository.observeSavedSearches().first().count { siteFilter == null || siteFilter in it.siteIds }
        } else 0
        val seriesCount = if (includeSeries) {
            subscriptionRepository.observeSeriesFollows().first().count { siteFilter == null || it.siteId == siteFilter }
        } else 0
        return tagCount + savedCount + seriesCount
    }

    private fun recordProgressTick(sourceId: String, outcome: SourceCheckOutcome) {
        controls.update { current ->
            val progress = current.refreshProgress
            current.copy(
                checkingSourceIds = current.checkingSourceIds - sourceId,
                refreshProgress = progress.copy(
                    completedSources = progress.completedSources + 1,
                    newlyDiscoveredCount = progress.newlyDiscoveredCount + outcome.newlyDiscovered,
                    baselinedSourceCount = progress.baselinedSourceCount + if (outcome.establishedBaseline) 1 else 0,
                    failedSourceCount = progress.failedSourceCount + if (outcome.failed) 1 else 0,
                ),
            )
        }
    }
}

private fun groupCheckMessage(label: String, summary: SubscriptionSyncSummary): String = buildString {
    when {
        summary.totalSources > 0 && summary.failedSourceCount == summary.totalSources ->
            append("检查「$label」更新失败，请稍后重试")
        summary.newlyDiscoveredCount > 0 ->
            append("「$label」发现 ${summary.newlyDiscoveredCount} 条新内容")
        summary.baselinedSourceCount > 0 ->
            append("已为「$label」建立基线，后续新发布将自动提醒")
        else -> append("「$label」暂无新内容")
    }
    if (summary.failedSourceCount > 0 && summary.failedSourceCount < summary.totalSources) {
        append("（${summary.failedSourceCount} 个站点检查失败）")
    }
}
