package com.raven.app.feature.library

import android.net.Uri
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.model.MediaItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class LocalLibraryImports(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val localLibraryImporter: LocalLibraryImporter,
    private val state: () -> LocalImportState,
    private val updateState: ((LocalImportState) -> LocalImportState) -> Unit,
    private val refreshStorageInfo: () -> Unit = {},
    private val errorFallback: String = "请重试",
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

    fun importNovel(uri: Uri) = runImport("正在导入本地小说…") {
        // MIME for EPUB varies by provider, so branch on the resolved display-name extension.
        if (localLibraryImporter.novelExtension(uri) == "txt") {
            localLibraryImporter.importTxt(uri, "", ::updateProgress)
        } else {
            localLibraryImporter.importEpub(uri, "", ::updateProgress)
        }
    }

    private fun updateProgress(progress: String) {
        updateState { it.copy(progressMessage = progress) }
    }

    private var importJob: Job? = null
    private var retryImportAction: (suspend () -> MediaItem)? = null

    private fun runImport(
        startMessage: String,
        action: suspend () -> MediaItem,
    ) {
        if (importJob?.isActive == true || state().isImporting) return
        retryImportAction = action
        updateState { LocalImportState(isImporting = true, progressMessage = startMessage) }
        importJob = scope.launch {
            try {
                val item = withContext(dispatchers.io) { action() }
                retryImportAction = null
                refreshStorageInfo()
                updateState { LocalImportState(lastMessage = "已导入「${item.title}」") }
            } catch (ce: CancellationException) {
                updateState { LocalImportState(lastMessage = "已取消导入", canRetry = retryImportAction != null) }
                throw ce
            } catch (error: Throwable) {
                updateState {
                    LocalImportState(
                        lastMessage = "导入失败：${error.message ?: errorFallback}",
                        isError = true,
                        canRetry = retryImportAction != null,
                    )
                }
            }
        }
    }

    fun cancelImport() {
        importJob?.cancel()
    }

    fun retryImport() {
        val action = retryImportAction ?: return
        runImport(startMessage = "正在重试导入…", action = action)
    }
}

/** EPUB/TXT import entry point, split out to keep [LocalLibraryViewModel] within its line budget. */
internal fun LocalLibraryViewModel.importNovel(uri: Uri) = imports.importNovel(uri)
