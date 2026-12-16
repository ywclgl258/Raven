package com.raven.app.feature.library

import com.raven.app.core.model.DownloadItem
import kotlinx.coroutines.flow.update

/**
 * DownloadsViewModel actions as same-package extensions; call sites are unchanged.
 */

internal fun DownloadsViewModel.openMetadataEditor(item: DownloadItem) = metadataActions.open(item)

internal fun DownloadsViewModel.saveMetadata(tags: String, author: String) = metadataActions.save(tags, author)

internal fun DownloadsViewModel.dismissMetadataEditor() = metadataActions.dismiss()

internal fun DownloadsViewModel.selectTab(tab: DownloadStatusTab) {
        controls.update { it.copy(selectedTab = tab) }
    }

internal fun DownloadsViewModel.toggleTagMatchAll() {
        val next = !(controls.value.tagMatchAll ?: uiState.value.tagMatchAll)
        controls.update { it.copy(tagMatchAll = next) }
        persistLayout { preferencesRepository.downloads.setDownloadTagMatchAll(next) }
    }

internal fun DownloadsViewModel.selectSort(sort: DownloadSort) {
        controls.update { it.copy(sort = sort) }
        persistLayout { preferencesRepository.downloads.setDownloadSort(sort.name) }
    }

internal fun DownloadsViewModel.selectGroupMode(mode: DownloadGroupMode) {
        controls.update { it.copy(groupMode = mode) }
        persistLayout { preferencesRepository.downloads.setDownloadGroupMode(mode.name) }
    }

internal fun DownloadsViewModel.pauseAll() = batchActions.pauseAll()

internal fun DownloadsViewModel.resumeAll() = batchActions.resumeAll()

internal fun DownloadsViewModel.retryAllFailed() = batchActions.retryAllFailed()

internal fun DownloadsViewModel.batchPauseSelected() = batchActions.batchPauseSelected()

internal fun DownloadsViewModel.batchResumeSelected() = batchActions.batchResumeSelected()

internal fun DownloadsViewModel.batchRetrySelected() = batchActions.batchRetrySelected()

internal fun DownloadsViewModel.batchSetPinnedKeep(pinned: Boolean) = batchActions.batchSetPinnedKeep(pinned)

internal fun DownloadsViewModel.batchDeleteSelected(includePinned: Boolean = false) = batchActions.batchDeleteSelected(includePinned)

internal fun DownloadsViewModel.deleteCompletedDownloads(includePinned: Boolean = false) = batchActions.deleteCompletedDownloads(includePinned)

internal fun DownloadsViewModel.cancelBatchEnqueue() {
        downloadGateway.cancelBatch()
    }

internal fun DownloadsViewModel.batchSetGroup(groupName: String) = groupActions.batchSetGroup(groupName)

internal fun DownloadsViewModel.setGroup(id: String, groupName: String) = groupActions.setGroup(id, groupName)

internal fun DownloadsViewModel.createGroup(groupName: String, itemIds: Set<String>) = groupActions.createGroup(groupName, itemIds)

internal fun DownloadsViewModel.renameGroup(oldName: String, newName: String) = groupActions.renameGroup(oldName, newName)

internal fun DownloadsViewModel.clearGroup(groupName: String) = groupActions.clearGroup(groupName)

internal fun DownloadsViewModel.syncFromDisk() = transferActions.syncFromDisk()

internal fun DownloadsViewModel.pause(id: String) = transferActions.pause(id)

internal fun DownloadsViewModel.resume(id: String) = transferActions.resume(id)

internal fun DownloadsViewModel.retry(id: String) = transferActions.retry(id)

internal fun DownloadsViewModel.movePriority(id: String, delta: Int) = transferActions.movePriority(id, delta)

internal fun DownloadsViewModel.prioritize(id: String) = transferActions.prioritize(id)

internal fun DownloadsViewModel.cancelQueued(item: DownloadItem) = transferActions.cancelQueued(item)

internal fun DownloadsViewModel.togglePinnedKeep(item: DownloadItem) = transferActions.togglePinnedKeep(item)

internal fun DownloadsViewModel.delete(item: DownloadItem) = transferActions.delete(item)

internal fun DownloadsViewModel.inspectIntegrity(item: DownloadItem) = integrityActions.inspect(item)

internal fun DownloadsViewModel.repairGallery(item: DownloadItem) = integrityActions.repair(item)
