package com.raven.app.feature.library

import android.net.Uri
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.model.MediaItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class LocalLibraryImports(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val localLibraryImporter: LocalLibraryImporter,
    private val controls: MutableStateFlow<LocalLibraryControls>,
    private val refreshStorageInfo: () -> Unit,
) {
    fun importArchive(uri: Uri) = runImport("正在导入 CBZ / ZIP 压缩包…") {
        localLibraryImporter.importArchive(uri, ::updateProgress)
    }

    fun importDirectory(treeUri: Uri) = runImport("正在扫描图片目录…") {
        localLibraryImporter.importDirectory(treeUri, ::updateProgress)
    }

    fun importVideo(uri: Uri) = runImport("正在导入本地视频…") {
        localLibraryImporter.importVideo(uri, ::updateProgress)
    }

    private fun updateProgress(progress: String) {
        controls.update { it.copy(importState = it.importState.copy(progressMessage = progress)) }
    }

    private var importJob: Job? = null
    private var retryImportAction: (suspend () -> MediaItem)? = null

    private fun runImport(
        startMessage: String,
        action: suspend () -> MediaItem,
    ) {
        if (controls.value.importState.isImporting) return
        retryImportAction = action
        importJob = scope.launch(dispatchers.io) {
            controls.update {
                it.copy(
                    importState = LocalImportState(
                        isImporting = true,
                        progressMessage = startMessage,
                        canRetry = false,
                    ),
                )
            }
            try {
                val item = action()
                retryImportAction = null
                refreshStorageInfo()
                controls.update {
                    it.copy(
                        importState = LocalImportState(
                            isImporting = false,
                            lastMessage = "已导入「${item.title}」",
                            isError = false,
                        ),
                    )
                }
            } catch (ce: CancellationException) {
                controls.update {
                    it.copy(
                        importState = LocalImportState(
                            isImporting = false,
                            lastMessage = "已取消导入",
                            isError = false,
                            canRetry = retryImportAction != null,
                        ),
                    )
                }
                throw ce
            } catch (error: Throwable) {
                controls.update {
                    it.copy(
                        importState = LocalImportState(
                            isImporting = false,
                            lastMessage = "导入失败：${error.message ?: "请重试"}",
                            isError = true,
                            canRetry = retryImportAction != null,
                        ),
                    )
                }
            }
        }
    }

    fun cancelImport() {
        importJob?.cancel()
        importJob = null
    }

    fun retryImport() {
        val action = retryImportAction ?: return
        runImport(startMessage = "正在重试导入…", action = action)
    }
}
