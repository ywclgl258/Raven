package com.raven.app.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.NaturalSortComparator
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.media.download.BatchEnqueueProgress
import com.raven.app.core.media.download.DownloadNetworkPolicy
import com.raven.app.core.media.reader.GalleryAudit
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


enum class DownloadStatusTab(val label: String) {
    ALL("全部"),
    IN_PROGRESS("进行中"),
    COMPLETED("已完成"),
    ATTENTION("需处理");

    fun matches(status: DownloadStatus): Boolean = when (this) {
        ALL -> true
        IN_PROGRESS -> status.isInProgressBucket()
        COMPLETED -> status == DownloadStatus.COMPLETED
        ATTENTION -> status.needsAttention()
    }
}

enum class DownloadKindFilter(val label: String, val kind: DownloadKind?) {
    ALL("全部类型", null),
    VIDEO("视频", DownloadKind.VIDEO),
    COMIC("漫画", DownloadKind.COMIC),
    PHOTO("写真", DownloadKind.PHOTO),
}

enum class DownloadSort(val label: String) {
    RECENT("最近更新"),
    NEWEST("最近加入"),
    OLDEST("最早加入"),
    TITLE("标题 A–Z"),
    SIZE("大小 · 从大到小"),
    PROGRESS("进度 · 从高到低"),
    QUEUE("下载队列优先级");

    companion object {
        fun fromPreference(raw: String): DownloadSort = entries.firstOrNull { it.name == raw } ?: RECENT
    }
}

enum class DownloadGroupMode(val label: String) {
    NONE("不分组"),
    CUSTOM("自定义分组"),
    TAG("按标签分组"),
    SITE("按站点分组"),
    KIND("按类型分组");

    companion object {
        fun fromPreference(raw: String): DownloadGroupMode = entries.firstOrNull { it.name == raw } ?: NONE
    }
}

data class DownloadTagOption(
    val key: String,
    val slug: String,
    val label: String,
    val namespace: String,
    val count: Int,
)

data class DownloadTagNamespace(
    val key: String,
    val label: String,
    val tagCount: Int,
)

data class DownloadGroupSummary(
    val name: String,
    val itemCount: Int,
    val completedCount: Int,
    val totalBytes: Long,
)

data class DownloadSection(
    val key: String,
    val title: String,
    val subtitle: String? = null,
    val items: List<DownloadItem>,
    val isCollapsed: Boolean = false,
)

data class IntegrityAuditDialogState(
    val item: DownloadItem,
    val isChecking: Boolean = false,
    val isRepairing: Boolean = false,
    val audit: GalleryAudit? = null,
    val errorMessage: String? = null,
)

data class DownloadsUiState(
    val selectedTab: DownloadStatusTab = DownloadStatusTab.ALL,
    val searchQuery: String = "",
    val kindFilter: DownloadKindFilter = DownloadKindFilter.ALL,
    val siteFilter: SiteId? = null,
    val groupFilter: String? = null,
    val filtersExpanded: Boolean = false,
    val sort: DownloadSort = DownloadSort.RECENT,
    val groupMode: DownloadGroupMode = DownloadGroupMode.NONE,
    val tagMatchAll: Boolean = false,
    val selectedTagKeys: Set<String> = emptySet(),
    val selectedTagNamespace: String? = null,
    val availableTags: List<DownloadTagOption> = emptyList(),
    val visibleTags: List<DownloadTagOption> = emptyList(),
    val tagNamespaces: List<DownloadTagNamespace> = emptyList(),
    val sections: List<DownloadSection> = emptyList(),
    val groupSummaries: List<DownloadGroupSummary> = emptyList(),
    val allItems: List<DownloadItem> = emptyList(),
    val allCount: Int = 0,
    val inProgressCount: Int = 0,
    val completedCount: Int = 0,
    val pinnedCompletedCount: Int = 0,
    val cleanableCompletedCount: Int = 0,
    val cleanableCompletedBytes: Long = 0L,
    val attentionCount: Int = 0,
    val activeTransferCount: Int = 0,
    val pausedCount: Int = 0,
    val failedCount: Int = 0,
    val totalCompletedBytes: Long = 0L,
    val isCleaningCompleted: Boolean = false,
    val items: List<DownloadItem> = emptyList(),
    val siteOptions: List<SiteFilterOption> = emptyList(),
    val siteLabels: Map<SiteId, String> = emptyMap(),
    val availableGroups: List<String> = emptyList(),
    val networkPolicy: DownloadNetworkPolicy = DownloadNetworkPolicy(),
    val batchProgress: BatchEnqueueProgress = BatchEnqueueProgress(),
    val showBatchBanner: Boolean = false,
    val selectionMode: Boolean = false,
    val selectedIds: Set<String> = emptySet(),
    val integrityState: IntegrityAuditDialogState? = null,
    val isSyncingDisk: Boolean = false,
    val message: String? = null,
) {
    val activeExtraFilterCount: Int
        get() {
            var count = 0
            if (kindFilter != DownloadKindFilter.ALL) count++
            if (siteFilter != null) count++
            if (!groupFilter.isNullOrBlank()) count++
            if (selectedTagKeys.isNotEmpty()) count++
            return count
        }

    fun countForTab(tab: DownloadStatusTab): Int = when (tab) {
        DownloadStatusTab.ALL -> allCount
        DownloadStatusTab.IN_PROGRESS -> inProgressCount
        DownloadStatusTab.COMPLETED -> completedCount
        DownloadStatusTab.ATTENTION -> attentionCount
    }
}

private data class DownloadsControls(
    val selectedTab: DownloadStatusTab = DownloadStatusTab.ALL,
    val searchQuery: String = "",
    val kindFilter: DownloadKindFilter = DownloadKindFilter.ALL,
    val siteFilter: SiteId? = null,
    val groupFilter: String? = null,
    val filtersExpanded: Boolean = false,
    val sort: DownloadSort? = null,
    val groupMode: DownloadGroupMode? = null,
    val tagMatchAll: Boolean? = null,
    val selectedTagKeys: Set<String> = emptySet(),
    val selectedTagNamespace: String? = null,
    val collapsedSectionKeys: Set<String> = emptySet(),
    val selectionMode: Boolean = false,
    val selectedIds: Set<String> = emptySet(),
    val dismissedBatchSignature: String? = null,
    val integrityState: IntegrityAuditDialogState? = null,
    val isSyncingDisk: Boolean = false,
    val message: String? = null,
    val isCleaningCompleted: Boolean = false,
)

private data class DownloadsSources(
    val downloads: List<DownloadItem>,
    val networkPolicy: DownloadNetworkPolicy,
    val batchProgress: BatchEnqueueProgress,
    val controls: DownloadsControls,
)

/**
 * Wrapper passed through Koin `parametersOf(...)` to avoid `@JvmInline value class` boxing issues.
 */
data class DownloadsParams(
    val initialSiteId: SiteId? = null,
)

class DownloadsViewModel(
    private val downloadGateway: LibraryDownloadGateway,
    private val siteRegistry: SiteRegistry,
    private val dispatchers: AppDispatchers,
    private val mediaTagCacheRepository: MediaTagCacheRepository,
    private val preferencesRepository: PreferencesRepository,
    private val tagDictionary: TagDictionary = TagDictionary.default,
    initialSiteId: SiteId? = null,
) : ViewModel() {

    private val controls = MutableStateFlow(DownloadsControls(siteFilter = initialSiteId))
    private var inspectJob: Job? = null

    private val sources = combine(
        downloadGateway.downloads,
        downloadGateway.networkPolicy,
        downloadGateway.batchProgress,
        controls,
    ) { downloads, policy, batchProgress, ctrl ->
        DownloadsSources(downloads, policy, batchProgress, ctrl)
    }

    val uiState: StateFlow<DownloadsUiState> = combine(
        sources,
        mediaTagCacheRepository.observeAllTags(),
        preferencesRepository.settings,
    ) { source, cachedTags, settings ->
        val ctrl = source.controls
        val allDownloads = source.downloads
        val queryTerms = ctrl.searchQuery.trim().lowercase(Locale.ROOT)
            .split(WHITESPACE_REGEX)
            .filter(String::isNotEmpty)
        val groups = allDownloads
            .mapNotNull { it.groupName.trim().takeIf(String::isNotEmpty) }
            .distinct()
            .sortedWith(NaturalSortComparator)
        val sort = ctrl.sort ?: DownloadSort.fromPreference(settings.downloadView.sort)
        val groupMode = ctrl.groupMode ?: DownloadGroupMode.fromPreference(settings.downloadView.groupMode)
        val tagMatchAll = ctrl.tagMatchAll ?: settings.downloadView.tagMatchAll

        val tagIndex = buildTagIndex(allDownloads, cachedTags, tagDictionary)
        val availableTags = tagIndex.options
        val optionsByKey = availableTags.associateBy(DownloadTagOption::key)
        val activeTagKeys = ctrl.selectedTagKeys.filterTo(linkedSetOf()) { it in optionsByKey }
        val activeGroup = ctrl.groupFilter?.takeIf { it in groups }
        val tagNamespaces = availableTags
            .groupBy { it.namespace }
            .map { (namespace, options) ->
                DownloadTagNamespace(
                    key = namespace,
                    label = downloadTagNamespaceLabel(namespace),
                    tagCount = options.size,
                )
            }
            .sortedWith(compareByDescending<DownloadTagNamespace> { it.tagCount }.thenBy { it.label })
        val activeTagNamespace = ctrl.selectedTagNamespace?.takeIf { namespace ->
            tagNamespaces.any { it.key == namespace }
        }
        val tagQuery = ctrl.searchQuery.trim().lowercase(Locale.ROOT)
        val visibleTags = availableTags.filter { tag ->
            (activeTagNamespace == null || tag.namespace == activeTagNamespace) &&
                (tagQuery.isEmpty() || tag.label.lowercase(Locale.ROOT).contains(tagQuery) ||
                    tag.slug.contains(tagQuery) || tag.namespace.contains(tagQuery))
        }.take(24)

        val filtered = allDownloads.filter { item ->
            val siteLabel = siteRegistry.displayNameFor(item.siteId)
            val itemTags = tagIndex.tagsByItemId[item.id].orEmpty()
            val matchesTab = ctrl.selectedTab.matches(item.status)
            val matchesKind = ctrl.kindFilter.kind == null || item.kind == ctrl.kindFilter.kind
            val matchesSite = ctrl.siteFilter == null || item.siteId == ctrl.siteFilter
            val matchesGroup = activeGroup == null || item.groupName.trim() == activeGroup
            val matchesTags = activeTagKeys.isEmpty() || if (tagMatchAll) {
                itemTags.mapTo(HashSet()) { it.key }.containsAll(activeTagKeys)
            } else {
                itemTags.any { it.key in activeTagKeys }
            }
            val searchableText = buildString {
                append(item.title.lowercase(Locale.ROOT))
                append(' ').append(item.groupName.lowercase(Locale.ROOT))
                append(' ').append(siteLabel.lowercase(Locale.ROOT))
                append(' ').append(item.siteId.value.lowercase(Locale.ROOT))
                item.quality?.let { append(' ').append(it.lowercase(Locale.ROOT)) }
                itemTags.forEach { tag ->
                    append(' ').append(tag.label.lowercase(Locale.ROOT))
                    append(' ').append(tag.slug)
                    append(' ').append(tag.namespace)
                }
            }
            val matchesQuery = queryTerms.all(searchableText::contains)

            matchesTab && matchesKind && matchesSite && matchesGroup && matchesTags && matchesQuery
        }
        val sorted = sortDownloads(filtered, sort)
        val sections = buildDownloadSections(
            sortedItems = sorted,
            groupMode = groupMode,
            selectedTagKeys = activeTagKeys,
            tagIndex = tagIndex,
            collapsedSectionKeys = ctrl.collapsedSectionKeys,
            siteRegistry = siteRegistry,
        )
        val groupSummaries = groups.map { name ->
            val members = allDownloads.filter { it.groupName.trim() == name }
            DownloadGroupSummary(
                name = name,
                itemCount = members.size,
                completedCount = members.count { it.status == DownloadStatus.COMPLETED },
                totalBytes = members.sumOf { downloadBytes(it) },
            )
        }

        // 站点入口进入时，统计和批量操作必须都限定在该站点，而不是默默作用于全局。
        val scopedDownloads = if (ctrl.siteFilter == null) allDownloads else allDownloads.filter { it.siteId == ctrl.siteFilter }
        val completedScoped = scopedDownloads.filter { it.status == DownloadStatus.COMPLETED }
        val pinnedCompleted = completedScoped.count { it.pinnedKeep }
        val cleanableCompleted = completedScoped.filterNot { it.pinnedKeep }
        val visibleIds = sorted.mapTo(HashSet()) { it.id }
        val validSelection = if (ctrl.selectionMode) ctrl.selectedIds.filterTo(LinkedHashSet()) { it in visibleIds } else emptySet()
        val batchSignature = batchErrorSignature(source.batchProgress)
        val showBatchBanner = source.batchProgress.isRunning ||
            (source.batchProgress.errors.isNotEmpty() && ctrl.dismissedBatchSignature != batchSignature)
        DownloadsUiState(
            selectedTab = ctrl.selectedTab,
            searchQuery = ctrl.searchQuery,
            kindFilter = ctrl.kindFilter,
            siteFilter = ctrl.siteFilter,
            groupFilter = activeGroup,
            filtersExpanded = ctrl.filtersExpanded,
            sort = sort,
            groupMode = groupMode,
            tagMatchAll = tagMatchAll,
            selectedTagKeys = activeTagKeys,
            selectedTagNamespace = activeTagNamespace,
            availableTags = availableTags,
            visibleTags = visibleTags,
            tagNamespaces = tagNamespaces,
            sections = sections,
            groupSummaries = groupSummaries,
            allItems = sortDownloads(allDownloads, DownloadSort.RECENT),
            allCount = scopedDownloads.size,
            inProgressCount = scopedDownloads.count { it.status.isInProgressBucket() },
            completedCount = completedScoped.size,
            pinnedCompletedCount = pinnedCompleted,
            cleanableCompletedCount = cleanableCompleted.size,
            cleanableCompletedBytes = cleanableCompleted.sumOf { downloadBytes(it) },
            attentionCount = scopedDownloads.count { it.status.needsAttention() },
            activeTransferCount = scopedDownloads.count { it.status.isActiveTransfer() },
            pausedCount = scopedDownloads.count { it.status == DownloadStatus.PAUSED },
            failedCount = scopedDownloads.count { it.status == DownloadStatus.FAILED },
            totalCompletedBytes = completedScoped.sumOf { downloadBytes(it) },
            items = sorted,
            siteOptions = siteRegistry.buildSiteFilterOptions(allDownloads.map { it.siteId }),
            siteLabels = allDownloads.associate { it.siteId to siteRegistry.displayNameFor(it.siteId) },
            availableGroups = groups,
            networkPolicy = source.networkPolicy,
            batchProgress = source.batchProgress,
            showBatchBanner = showBatchBanner,
            selectionMode = ctrl.selectionMode,
            selectedIds = validSelection,
            integrityState = ctrl.integrityState,
            isCleaningCompleted = ctrl.isCleaningCompleted,
            isSyncingDisk = ctrl.isSyncingDisk,
            message = ctrl.message,
        )
    }.flowOn(dispatchers.default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = DownloadsUiState(),
    )

    // ---- Filters, tags, presentation & tabs ----

    fun selectTab(tab: DownloadStatusTab) {
        controls.update { it.copy(selectedTab = tab) }
    }

    fun updateSearchQuery(query: String) {
        controls.update { it.copy(searchQuery = query) }
    }

    fun toggleFiltersExpanded() {
        controls.update { it.copy(filtersExpanded = !it.filtersExpanded) }
    }

    fun selectKindFilter(filter: DownloadKindFilter) {
        controls.update { it.copy(kindFilter = filter) }
    }

    fun selectSiteFilter(siteId: SiteId?) {
        controls.update { it.copy(siteFilter = siteId) }
    }

    fun selectGroupFilter(group: String?) {
        controls.update { it.copy(groupFilter = group?.trim()?.takeIf(String::isNotEmpty)) }
    }

    fun toggleTag(tagKey: String) {
        controls.update {
            val selected = if (tagKey in it.selectedTagKeys) it.selectedTagKeys - tagKey else it.selectedTagKeys + tagKey
            it.copy(selectedTagKeys = selected)
        }
    }

    fun selectTagNamespace(namespace: String?) {
        controls.update { it.copy(selectedTagNamespace = namespace) }
    }

    fun toggleTagMatchAll() {
        val next = !(controls.value.tagMatchAll ?: uiState.value.tagMatchAll)
        controls.update { it.copy(tagMatchAll = next) }
        viewModelScope.launch(dispatchers.io) {
            runCatching { preferencesRepository.setDownloadTagMatchAll(next) }
                .onFailure { error -> showPersistenceError(error) }
        }
    }

    fun clearTagFilters() {
        controls.update { it.copy(selectedTagKeys = emptySet(), selectedTagNamespace = null) }
    }

    fun selectSort(sort: DownloadSort) {
        controls.update { it.copy(sort = sort) }
        viewModelScope.launch(dispatchers.io) {
            runCatching { preferencesRepository.setDownloadSort(sort.name) }
                .onFailure { error -> showPersistenceError(error) }
        }
    }

    fun selectGroupMode(mode: DownloadGroupMode) {
        controls.update { it.copy(groupMode = mode) }
        viewModelScope.launch(dispatchers.io) {
            runCatching { preferencesRepository.setDownloadGroupMode(mode.name) }
                .onFailure { error -> showPersistenceError(error) }
        }
    }

    fun toggleSection(sectionKey: String) {
        controls.update {
            val collapsed = if (sectionKey in it.collapsedSectionKeys) {
                it.collapsedSectionKeys - sectionKey
            } else {
                it.collapsedSectionKeys + sectionKey
            }
            it.copy(collapsedSectionKeys = collapsed)
        }
    }

    fun resetExtraFilters() {
        controls.update {
            it.copy(
                kindFilter = DownloadKindFilter.ALL,
                siteFilter = null,
                groupFilter = null,
                selectedTagKeys = emptySet(),
                selectedTagNamespace = null,
                searchQuery = "",
            )
        }
    }

    // ---- Batch Controls ----

    /** Everything a batch action touches must match the site's visible scope, never the whole DB. */
    private fun scopedItems(): List<DownloadItem> {
        val scope = uiState.value.siteFilter
        return if (scope == null) uiState.value.allItems else uiState.value.allItems.filter { it.siteId == scope }
    }

    private fun scopeLabel(): String? = uiState.value.siteFilter?.let(siteRegistry::displayNameFor)

    fun pauseAll() {
        val targets = scopedItems().filter { it.status.isActiveTransfer() }
        if (targets.isEmpty()) {
            controls.update { it.copy(message = "当前没有进行中的下载") }
            return
        }
        viewModelScope.launch(dispatchers.io) {
            var paused = 0
            var failed = 0
            targets.forEach { item ->
                try {
                    downloadGateway.pause(item.id)
                    paused++
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    failed++
                }
            }
            val scope = scopeLabel()?.let { "「$it」 " }.orEmpty()
            controls.update {
                it.copy(
                    message = buildString {
                        append("已暂停 ${scope}$paused 项下载")
                        if (failed > 0) append("，$failed 项失败")
                    },
                )
            }
        }
    }

    fun resumeAll() {
        val targets = scopedItems().filter { it.status == DownloadStatus.PAUSED }
        if (targets.isEmpty()) {
            controls.update { it.copy(message = "当前没有已暂停的下载") }
            return
        }
        viewModelScope.launch(dispatchers.io) {
            var resumed = 0
            var failed = 0
            targets.forEach { item ->
                try {
                    downloadGateway.resume(item.id)
                    resumed++
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    failed++
                }
            }
            val scope = scopeLabel()?.let { "「$it」 " }.orEmpty()
            controls.update {
                it.copy(
                    message = buildString {
                        append("已继续 ${scope}$resumed 项下载")
                        if (failed > 0) append("，$failed 项失败")
                    },
                )
            }
        }
    }

    fun retryAllFailed() {
        val targets = scopedItems().filter { it.status.needsAttention() }
        if (targets.isEmpty()) {
            controls.update { it.copy(message = "当前没有可重试的需处理任务") }
            return
        }
        viewModelScope.launch(dispatchers.io) {
            var retried = 0
            var skipped = 0
            targets.forEach { item ->
                try {
                    if (downloadGateway.retryFailed(item.id)) {
                        retried += 1
                    } else {
                        skipped += 1
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    skipped += 1
                }
            }
            val scope = scopeLabel()?.let { "「$it」 " }.orEmpty()
            controls.update {
                it.copy(
                    message = when {
                        retried > 0 && skipped > 0 -> "已重新加入 ${scope}$retried 个需处理任务，$skipped 项暂时无法重试"
                        retried > 0 -> "已重新加入 ${scope}$retried 个需处理任务"
                        else -> "当前没有可重试的需处理任务"
                    },
                )
            }
        }
    }

    fun cancelBatchEnqueue() {
        downloadGateway.cancelBatch()
    }

    fun dismissBatchErrors() {
        val signature = batchErrorSignature(uiState.value.batchProgress)
        controls.update { it.copy(dismissedBatchSignature = signature) }
    }

    // ---- Multi-Selection & Batch Organization ----

    fun enterSelection(id: String) {
        controls.update { it.copy(selectionMode = true, selectedIds = it.selectedIds + id) }
    }

    fun toggleSelection(id: String) {
        controls.update { current ->
            val next = if (id in current.selectedIds) current.selectedIds - id else current.selectedIds + id
            current.copy(selectionMode = next.isNotEmpty() || current.selectionMode, selectedIds = next)
        }
    }

    fun selectRange(ids: Collection<String>) {
        if (ids.isEmpty()) return
        controls.update { it.copy(selectionMode = true, selectedIds = it.selectedIds + ids) }
    }

    fun selectAllVisible() {
        val allVisible = uiState.value.items.map { it.id }.toSet()
        if (allVisible.isEmpty()) return
        controls.update { it.copy(selectionMode = true, selectedIds = allVisible) }
    }

    fun clearSelection() {
        controls.update { it.copy(selectionMode = false, selectedIds = emptySet()) }
    }

    fun batchSetGroup(groupName: String) {
        val ids = uiState.value.selectedIds.toList()
        if (ids.isEmpty()) return
        val normalized = groupName.trim()
        val msg = if (normalized.isEmpty()) {
            "已清除 ${ids.size} 项的下载分组"
        } else {
            "已将 ${ids.size} 项归入分组「$normalized」"
        }
        updateGroupMembers(
            ids = ids,
            groupName = normalized,
            successMessage = msg,
            onCommitted = { clearSelection() },
        )
    }

    fun batchSetPinnedKeep(pinned: Boolean) {
        val ids = uiState.value.selectedIds.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch(dispatchers.io) {
            var updated = 0
            var failed = 0
            ids.forEach { id ->
                try {
                    downloadGateway.setPinnedKeep(id, pinned)
                    updated += 1
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    failed += 1
                }
            }
            controls.update {
                it.copy(
                    selectionMode = false,
                    selectedIds = emptySet(),
                    message = buildString {
                        append(if (pinned) "已标记保留 $updated 项下载" else "已取消保留 $updated 项下载")
                        if (failed > 0) append("，$failed 项失败")
                    },
                )
            }
        }
    }

    fun batchDeleteSelected(includePinned: Boolean = false) {
        val selected = uiState.value.items.filter { it.id in uiState.value.selectedIds }
        if (selected.isEmpty()) return
        val skippedPinned = if (includePinned) 0 else selected.count { it.pinnedKeep }
        val targets = if (includePinned) selected else selected.filterNot { it.pinnedKeep }
        if (targets.isEmpty()) {
            controls.update {
                it.copy(message = "已跳过 $skippedPinned 项标记保留的下载，当前没有可删除的选中项")
            }
            return
        }
        viewModelScope.launch(dispatchers.io) {
            var deleted = 0
            var failed = 0
            targets.forEach { item ->
                try {
                    downloadGateway.delete(item.id, item.localPath.orEmpty())
                    deleted += 1
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    failed += 1
                }
            }
            controls.update {
                it.copy(
                    selectionMode = false,
                    selectedIds = emptySet(),
                    message = buildString {
                        append("已删除 $deleted 项下载")
                        if (skippedPinned > 0) append("（已跳过 $skippedPinned 项标记保留的下载）")
                        if (failed > 0) append("，$failed 项删除失败")
                    },
                )
            }
        }
    }

    fun syncFromDisk() {
        var claimed = false
        controls.update { current ->
            if (current.isSyncingDisk) {
                current
            } else {
                claimed = true
                current.copy(isSyncingDisk = true)
            }
        }
        if (!claimed) return
        viewModelScope.launch(dispatchers.io) {
            try {
                val recovered = downloadGateway.syncFromDisk()
                controls.update {
                    it.copy(
                        isSyncingDisk = false,
                        message = "磁盘同步完成（校验 ${recovered.size} 条离线记录）",
                    )
                }
            } catch (ce: CancellationException) {
                controls.update { it.copy(isSyncingDisk = false) }
                throw ce
            } catch (e: Throwable) {
                controls.update {
                    it.copy(
                        isSyncingDisk = false,
                        message = e.message ?: "同步磁盘记录失败",
                    )
                }
            }
        }
    }

    // ---- Per-Item Controls ----

    fun pause(id: String) {
        viewModelScope.launch(dispatchers.io) {
            runCatching { downloadGateway.pause(id) }
                .onFailure { e -> controls.update { it.copy(message = e.message ?: "暂停失败") } }
        }
    }

    fun resume(id: String) {
        viewModelScope.launch(dispatchers.io) {
            runCatching { downloadGateway.resume(id) }
                .onFailure { e -> controls.update { it.copy(message = e.message ?: "继续失败") } }
        }
    }

    fun retry(id: String) {
        viewModelScope.launch(dispatchers.io) {
            runCatching { downloadGateway.retryFailed(id) }
                .onSuccess { ok ->
                    if (!ok) controls.update { it.copy(message = "任务暂时无法重试") }
                }
                .onFailure { e -> controls.update { it.copy(message = e.message ?: "重试失败") } }
        }
    }

    fun movePriority(id: String, delta: Int) {
        viewModelScope.launch(dispatchers.io) {
            runCatching { downloadGateway.movePriority(id, delta) }
                .onSuccess {
                    showQueueOrder()
                    controls.update { it.copy(message = "已调整队列优先级，并切换至队列排序") }
                }
                .onFailure { e -> controls.update { it.copy(message = e.message ?: "调整优先级失败") } }
        }
    }

    fun prioritize(id: String) {
        viewModelScope.launch(dispatchers.io) {
            runCatching { downloadGateway.prioritize(id) }
                .onSuccess {
                    showQueueOrder()
                    controls.update { it.copy(message = "已将任务置顶优先下载，并切换至队列排序") }
                }
                .onFailure { e -> controls.update { it.copy(message = e.message ?: "置顶失败") } }
        }
    }

    private fun showQueueOrder() {
        controls.update { it.copy(sort = DownloadSort.QUEUE) }
    }

    fun cancelQueued(item: DownloadItem) {
        if (!item.status.isInProgressBucket()) return
        viewModelScope.launch(dispatchers.io) {
            runCatching { downloadGateway.cancelQueued(item.id) }
                .onSuccess {
                    controls.update {
                        it.copy(message = "已取消排队「${item.title}」（保留已有缓存，可随时重试）")
                    }
                }
                .onFailure { e -> controls.update { it.copy(message = e.message ?: "取消排队失败") } }
        }
    }

    fun togglePinnedKeep(item: DownloadItem) {
        val nextPinned = !item.pinnedKeep
        viewModelScope.launch(dispatchers.io) {
            runCatching { downloadGateway.setPinnedKeep(item.id, nextPinned) }
                .onSuccess {
                    controls.update {
                        it.copy(
                            message = if (nextPinned) {
                                "已标记保留「${item.title}」，清理已完成时将自动跳过"
                            } else {
                                "已取消保留「${item.title}」"
                            },
                        )
                    }
                }
                .onFailure { e ->
                    controls.update { it.copy(message = e.message ?: "更新保留状态失败") }
                }
        }
    }

    fun setGroup(id: String, groupName: String) {
        viewModelScope.launch(dispatchers.io) {
            runCatching { downloadGateway.setGroup(id, groupName.trim()) }
                .onSuccess {
                    val trimmed = groupName.trim()
                    controls.update {
                        it.copy(
                            message = if (trimmed.isEmpty()) "已清除下载分组" else "已归入分组「$trimmed」",
                        )
                    }
                }
                .onFailure { e -> controls.update { it.copy(message = e.message ?: "设置分组失败") } }
        }
    }

    fun createGroup(groupName: String, itemIds: Set<String>) {
        val normalized = groupName.trim()
        val targets = uiState.value.allItems.filter { it.id in itemIds }
        if (normalized.isEmpty() || targets.isEmpty()) {
            controls.update { it.copy(message = "创建分组需要填写名称并至少选择一个下载项") }
            return
        }
        updateGroupMembers(targets.map { it.id }, normalized, "已创建分组「$normalized」，归入 ${targets.size} 项")
    }

    fun renameGroup(oldName: String, newName: String) {
        val normalized = newName.trim()
        val targets = uiState.value.allItems.filter { it.groupName.trim() == oldName }
        if (normalized.isEmpty() || targets.isEmpty()) {
            controls.update { it.copy(message = "请输入新的分组名称") }
            return
        }
        if (normalized == oldName) return
        val merges = uiState.value.availableGroups.any { it == normalized }
        updateGroupMembers(
            ids = targets.map { it.id },
            groupName = normalized,
            successMessage = if (merges) {
                "已将「$oldName」合并至「$normalized」"
            } else {
                "已将「$oldName」重命名为「$normalized」"
            },
            onCommitted = {
                controls.update {
                    it.copy(groupFilter = if (it.groupFilter == oldName) normalized else it.groupFilter)
                }
            },
        )
    }

    fun clearGroup(groupName: String) {
        val targets = uiState.value.allItems.filter { it.groupName.trim() == groupName }
        if (targets.isEmpty()) return
        updateGroupMembers(
            ids = targets.map { it.id },
            groupName = "",
            successMessage = "已移除分组「$groupName」，保留下载与缓存文件",
            onCommitted = {
                controls.update { it.copy(groupFilter = if (it.groupFilter == groupName) null else it.groupFilter) }
            },
        )
    }

    private fun updateGroupMembers(
        ids: List<String>,
        groupName: String,
        successMessage: String,
        onCommitted: () -> Unit = {},
    ) {
        viewModelScope.launch(dispatchers.io) {
            runCatching { downloadGateway.setGroupForItems(ids, groupName) }
                .onSuccess {
                    onCommitted()
                    controls.update { it.copy(message = successMessage) }
                }
                .onFailure { error ->
                    controls.update { it.copy(message = error.message ?: "批量更新分组失败") }
                }
        }
    }

    private fun showPersistenceError(error: Throwable) {
        controls.update { it.copy(message = "当前页面已生效，但保存排列偏好失败：${error.message ?: "未知错误"}") }
    }

    fun delete(item: DownloadItem) {
        viewModelScope.launch(dispatchers.io) {
            runCatching { downloadGateway.delete(item.id, item.localPath.orEmpty()) }
                .onSuccess { controls.update { it.copy(message = "已删除「${item.title}」") } }
                .onFailure { e -> controls.update { it.copy(message = e.message ?: "删除失败") } }
        }
    }

    fun deleteCompletedDownloads(includePinned: Boolean = false) {
        val completed = scopedItems().filter { it.status == DownloadStatus.COMPLETED }
        if (completed.isEmpty()) {
            controls.update { it.copy(message = "当前没有可清理的已完成下载") }
            return
        }
        val skippedPinned = if (includePinned) 0 else completed.count { it.pinnedKeep }
        val targets = if (includePinned) completed else completed.filterNot { it.pinnedKeep }
        if (targets.isEmpty()) {
            controls.update {
                it.copy(message = "已跳过 $skippedPinned 项标记保留的下载，当前没有可清理的已完成下载")
            }
            return
        }
        var claimed = false
        controls.update { current ->
            if (current.isCleaningCompleted) {
                current
            } else {
                claimed = true
                current.copy(isCleaningCompleted = true)
            }
        }
        if (!claimed) return
        viewModelScope.launch(dispatchers.io) {
            var deletedCount = 0
            var releasedBytes = 0L
            var failedCount = 0
            try {
                targets.forEach { item ->
                    try {
                        downloadGateway.delete(item.id, item.localPath.orEmpty())
                        deletedCount += 1
                        releasedBytes += downloadBytes(item)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        failedCount += 1
                    }
                }
                val scope = scopeLabel()?.let { "「$it」 " }.orEmpty()
                controls.update {
                    it.copy(
                        isCleaningCompleted = false,
                        message = completedCleanupMessage(
                            deletedCount = deletedCount,
                            releasedBytes = releasedBytes,
                            failedCount = failedCount,
                            skippedPinnedCount = skippedPinned,
                            scope = scope,
                        ),
                    )
                }
            } finally {
                controls.update { it.copy(isCleaningCompleted = false) }
            }
        }
    }

    // ---- Gallery Integrity Audit & Repair ----

    fun inspectIntegrity(item: DownloadItem) {
        if (item.kind == DownloadKind.VIDEO) {
            controls.update { it.copy(message = "完整性逐页校验仅适用于漫画与写真任务") }
            return
        }
        inspectJob?.cancel()
        val checking = IntegrityAuditDialogState(item = item, isChecking = true)
        controls.update { it.copy(integrityState = checking) }
        inspectJob = viewModelScope.launch {
            val result = try {
                val audit = withContext(dispatchers.io) { downloadGateway.inspectIntegrity(item.id) }
                checking.copy(
                    isChecking = false,
                    audit = audit,
                    errorMessage = if (audit == null) "未找到本地图集记录，无法执行完整性检查" else null,
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Exception) {
                checking.copy(isChecking = false, errorMessage = error.message ?: "检查完整性失败")
            }
            controls.update { if (it.integrityState == checking) it.copy(integrityState = result) else it }
        }
    }

    fun repairGallery(item: DownloadItem) {
        val sheet = controls.value.integrityState ?: return
        if (sheet.item.id != item.id || sheet.isRepairing || sheet.isChecking) return
        val repairing = sheet.copy(isRepairing = true)
        controls.update { it.copy(integrityState = repairing) }
        viewModelScope.launch {
            try {
                val updated = withContext(dispatchers.io) { downloadGateway.repair(item.id) }
                val message = if (updated != null) "已将缺失或损坏页加入修复队列" else "未检测到可修复的任务"
                controls.update { current ->
                    if (current.integrityState === repairing) current.copy(integrityState = null, message = message)
                    else current
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Exception) {
                controls.update { current ->
                    if (current.integrityState !== repairing) current
                    else current.copy(integrityState = sheet.copy(errorMessage = error.message ?: "触发修复失败"))
                }
            }
        }
    }

    fun dismissIntegritySheet() {
        inspectJob?.cancel()
        controls.update { it.copy(integrityState = null) }
    }

    fun clearMessage() {
        controls.update { it.copy(message = null) }
    }

}

private val WHITESPACE_REGEX = Regex("\\s+")

private fun batchErrorSignature(progress: BatchEnqueueProgress): String =
    "${progress.total}:${progress.processed}:${progress.added}:${progress.errors.joinToString("|")}"

private fun completedCleanupMessage(
    deletedCount: Int,
    releasedBytes: Long,
    failedCount: Int,
    skippedPinnedCount: Int = 0,
    scope: String = "",
): String {
    val skippedSuffix = if (skippedPinnedCount > 0) "（已跳过 $skippedPinnedCount 项标记保留的下载）" else ""
    return when {
        deletedCount > 0 && failedCount > 0 ->
            "已清理 ${scope}$deletedCount 个已完成下载，释放 ${RavenFormatters.formatByteSize(releasedBytes)}$skippedSuffix；$failedCount 项删除失败"
        deletedCount > 0 ->
            "已清理 ${scope}$deletedCount 个已完成下载，释放 ${RavenFormatters.formatByteSize(releasedBytes)}$skippedSuffix"
        else -> "未能清理已完成下载，请稍后重试"
    }
}
