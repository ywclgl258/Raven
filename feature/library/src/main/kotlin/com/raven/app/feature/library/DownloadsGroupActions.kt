package com.raven.app.feature.library

import com.raven.app.core.common.AppDispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class DownloadsGroupActions(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val downloadGateway: LibraryDownloadGateway,
    private val controls: MutableStateFlow<DownloadsControls>,
    private val uiState: StateFlow<DownloadsUiState>,
) {
    fun batchSetGroup(groupName: String) {
        val ids = uiState.value.selectedIds.toList()
        if (ids.isEmpty()) return
        val normalized = groupName.trim()
        val msg = if (normalized.isEmpty()) {
            "已清除 ${ids.size} 项的下载分组"
        } else {
            "已将 ${ids.size} 项归入分组「$normalized」"
        }
        updateGroupMembers(ids, normalized, msg) {
            controls.update { it.copy(selectionMode = false, selectedIds = emptySet()) }
        }
    }

    fun setGroup(id: String, groupName: String) {
        val trimmed = groupName.trim()
        scope.launch(dispatchers.io) {
            libraryActionResult { downloadGateway.setGroup(id, trimmed) }
                .onSuccess {
                    controls.update {
                        it.copy(message = if (trimmed.isEmpty()) "已清除下载分组" else "已归入分组「$trimmed」")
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
        scope.launch(dispatchers.io) {
            libraryActionResult { downloadGateway.setGroupForItems(ids, groupName) }
                .onSuccess {
                    onCommitted()
                    controls.update { it.copy(message = successMessage) }
                }
                .onFailure { error ->
                    controls.update { it.copy(message = error.message ?: "批量更新分组失败") }
                }
        }
    }
}
