package com.raven.app.feature.library

import com.raven.app.core.common.sortedByNaturalName
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.media.download.BatchEnqueueProgress
import com.raven.app.core.media.download.DownloadNetworkPolicy
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.SiteRegistry
import java.util.Locale

internal data class DownloadsSources(
    val downloads: List<DownloadItem>,
    val networkPolicy: DownloadNetworkPolicy,
    val batchProgress: BatchEnqueueProgress,
    val controls: DownloadsControls,
)

private val whitespaceRegex = Regex("\\s+")

internal fun batchErrorSignature(progress: BatchEnqueueProgress): String =
    "${progress.total}:${progress.processed}:${progress.added}:${progress.errors.joinToString("|")}"

internal fun DownloadsSources.toUiState(
    cachedTags: Map<String, List<TagRef>>,
    settings: AppSettings,
    tagDictionary: TagDictionary,
    siteRegistry: SiteRegistry,
): DownloadsUiState {
    val ctrl = controls
    val tagQuery = ctrl.searchQuery.trim().lowercase(Locale.ROOT)
    val queryTerms = tagQuery.split(whitespaceRegex).filter(String::isNotEmpty)
    val groups = downloads.mapNotNull { it.groupName.trim().takeIf(String::isNotEmpty) }
        .distinct().sortedByNaturalName { it }
    val sort = ctrl.sort ?: DownloadSort.fromPreference(settings.downloadView.sort)
    val groupMode = ctrl.groupMode ?: DownloadGroupMode.fromPreference(settings.downloadView.groupMode)
    val tagMatchAll = ctrl.tagMatchAll ?: settings.downloadView.tagMatchAll
    val tagIndex = buildTagIndex(downloads, cachedTags, tagDictionary)
    val availableTags = tagIndex.options
    val optionsByKey = availableTags.associateBy(DownloadTagOption::key)
    val activeTagKeys = ctrl.selectedTagKeys.filterTo(linkedSetOf()) { it in optionsByKey }
    val activeGroup = ctrl.groupFilter?.takeIf { it in groups }
    val tagNamespaces = availableTags.groupBy { it.namespace }.map { (namespace, options) ->
        DownloadTagNamespace(namespace, downloadTagNamespaceLabel(namespace), options.size)
    }.sortedWith(compareByDescending<DownloadTagNamespace> { it.tagCount }.thenBy { it.label })
    val activeTagNamespace = ctrl.selectedTagNamespace?.takeIf { namespace -> tagNamespaces.any { it.key == namespace } }
    val visibleTags = availableTags.filter { tag ->
        (activeTagNamespace == null || tag.namespace == activeTagNamespace) &&
            (tagQuery.isEmpty() || tag.label.lowercase(Locale.ROOT).contains(tagQuery) ||
                tag.slug.contains(tagQuery) || tag.namespace.contains(tagQuery))
    }.take(24)

    val projection = nativeProjection(groups, activeGroup, tagIndex, activeTagKeys, tagMatchAll)
        ?: kotlinProjection(groups, activeGroup, tagIndex, activeTagKeys, tagMatchAll)
    val filtered = if (queryTerms.isEmpty()) projection.candidates else projection.candidates.filter { item ->
        val siteLabel = siteRegistry.displayNameFor(item.siteId)
        val itemTags = tagIndex.tagsByItemId[item.id].orEmpty()
        val searchableText = buildString {
            append(item.title.lowercase(Locale.ROOT))
            append(' ').append(item.groupName.lowercase(Locale.ROOT))
            append(' ').append(siteLabel.lowercase(Locale.ROOT))
            append(' ').append(item.siteId.value.lowercase(Locale.ROOT))
            append(' ').append(item.url.lowercase(Locale.ROOT))
            item.quality?.let { append(' ').append(it.lowercase(Locale.ROOT)) }
            itemTags.forEach { tag ->
                append(' ').append(tag.label.lowercase(Locale.ROOT))
                append(' ').append(tag.slug)
                append(' ').append(tag.namespace)
            }
        }
        queryTerms.all(searchableText::contains)
    }
    val sorted = sortDownloads(filtered, sort)
    val sections = buildDownloadSections(sorted, groupMode, activeTagKeys, tagIndex, ctrl.collapsedSectionKeys, siteRegistry)
    val visibleIds = sorted.mapTo(HashSet()) { it.id }
    val validSelection = if (ctrl.selectionMode) ctrl.selectedIds.filterTo(LinkedHashSet()) { it in visibleIds } else emptySet()
    val showBatchBanner = batchProgress.isRunning ||
        (batchProgress.errors.isNotEmpty() && ctrl.dismissedBatchSignature != batchErrorSignature(batchProgress))
    return DownloadsUiState(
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
        tagsByItemId = tagIndex.tagsByItemId,
        sections = sections,
        groupSummaries = projection.summaries,
        allItems = sortDownloads(downloads, DownloadSort.RECENT),
        allCount = projection.total,
        inProgressCount = projection.active + projection.paused,
        completedCount = projection.completed,
        pinnedCompletedCount = projection.pinned,
        cleanableCompletedCount = projection.completed - projection.pinned,
        cleanableCompletedBytes = projection.cleanableBytes,
        attentionCount = projection.attention,
        activeTransferCount = projection.active,
        pausedCount = projection.paused,
        failedCount = projection.failed,
        totalCompletedBytes = projection.completedBytes,
        items = sorted,
        siteOptions = siteRegistry.buildSiteFilterOptions(downloads.map { it.siteId }),
        siteLabels = downloads.associate { it.siteId to siteRegistry.displayNameFor(it.siteId) },
        availableGroups = groups,
        networkPolicy = networkPolicy,
        batchProgress = batchProgress,
        showBatchBanner = showBatchBanner,
        selectionMode = ctrl.selectionMode,
        selectedIds = validSelection,
        integrityState = ctrl.integrityState,
        isCleaningCompleted = ctrl.isCleaningCompleted,
        isSyncingDisk = ctrl.isSyncingDisk,
        hasStorageError = projection.storageError,
    )
}
