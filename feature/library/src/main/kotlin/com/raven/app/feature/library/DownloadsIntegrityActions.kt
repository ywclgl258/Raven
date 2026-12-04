package com.raven.app.feature.library

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class DownloadsIntegrityActions(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val downloadGateway: LibraryDownloadGateway,
    private val controls: MutableStateFlow<DownloadsControls>,
    private val feedback: LibraryActionFeedback,
) {
    private var inspectJob: Job? = null

    fun inspect(item: DownloadItem) {
        if (item.kind == DownloadKind.VIDEO) {
            feedback.show("完整性逐页校验仅适用于漫画与写真任务")
            return
        }
        inspectJob?.cancel()
        val checking = IntegrityAuditDialogState(item = item, isChecking = true)
        controls.update { it.copy(integrityState = checking) }
        inspectJob = scope.launch {
            val result = try {
                val audit = withContext(dispatchers.io) { downloadGateway.inspectIntegrity(item.id) }
                checking.copy(
                    isChecking = false,
                    audit = audit,
                    errorMessage = if (audit == null) "未找到本地图集记录，无法执行完整性检查" else null,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                checking.copy(isChecking = false, errorMessage = error.message ?: "检查完整性失败")
            }
            controls.update { if (it.integrityState == checking) it.copy(integrityState = result) else it }
        }
    }

    fun repair(item: DownloadItem) {
        val sheet = controls.value.integrityState ?: return
        if (sheet.item.id != item.id || sheet.isRepairing || sheet.isChecking) return
        val repairing = sheet.copy(isRepairing = true)
        controls.update { it.copy(integrityState = repairing) }
        scope.launch {
            try {
                val updated = withContext(dispatchers.io) { downloadGateway.repair(item.id) }
                val message = if (updated != null) "已将缺失或损坏页加入修复队列" else "未检测到可修复的任务"
                val prior = controls.getAndUpdate { current ->
                    if (current.integrityState === repairing) current.copy(integrityState = null) else current
                }
                if (prior.integrityState === repairing) feedback.show(message)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                controls.update { current ->
                    if (current.integrityState !== repairing) current
                    else current.copy(integrityState = sheet.copy(errorMessage = error.message ?: "触发修复失败"))
                }
            }
        }
    }

    fun dismiss() {
        inspectJob?.cancel()
        controls.update { it.copy(integrityState = null) }
    }
}
