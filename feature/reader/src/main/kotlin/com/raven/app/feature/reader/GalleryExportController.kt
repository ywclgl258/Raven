package com.raven.app.feature.reader

import android.content.ContentResolver
import android.net.Uri
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.media.reader.ExportMode
import com.raven.app.core.media.reader.PreparedExport
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * CBZ export flow for the gallery detail page: prepares the archive from loaded page bytes, emits
 * the SAF save request, and commits the chosen target URI.
 *
 * Extracted from [GalleryDetailViewModel]; the ViewModel keeps thin delegates so its public API
 * and call sites stay unchanged.
 */
internal class GalleryExportController(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val siteId: SiteId,
    private val mediaId: String,
    private val descriptor: () -> SiteDescriptor?,
    private val preferences: PreferencesRepository,
    private val gateway: GalleryExportGateway,
    private val pageLoader: ReaderPageLoader,
    private val state: () -> GalleryDetailUiState,
    private val update: ((GalleryDetailUiState) -> GalleryDetailUiState) -> Unit,
    private val snackbar: (String) -> Unit,
    private val emitEvent: (GalleryDetailEvent.RequestSaveDocument) -> Boolean,
) {
    private var exportJob: Job? = null

    fun exportCbz(selectedPages: List<Int>? = null) {
        val snapshot = state()
        val detail = snapshot.detail ?: return
        if (snapshot.isExporting) return

        val pages = selectedPages?.takeIf { it.isNotEmpty() } ?: (1..detail.pageCount).toList()
        if (pages.isEmpty()) {
            snackbar("没有可导出的图页")
            return
        }

        exportJob?.cancel()
        exportJob = scope.launch(dispatchers.io) {
            update { it.copy(isExporting = true, exportStatusText = "正在准备导出 CBZ…") }
            var unclaimed: PreparedExport? = null
            try {
                val targetMediaId = detail.item.id.ifBlank { mediaId }
                val preferOriginal = if (descriptor()?.hasCapability(SiteCapability.ORIGINAL_IMAGES) == true) {
                    readerResult {
                        preferences.reader.observeEffectiveReaderPreferences(siteId, targetMediaId).first().preferOriginalImages
                    }.getOrDefault(false)
                } else {
                    false
                }
                val offlineOnly = snapshot.isLocal || snapshot.isOfflineComplete ||
                    snapshot.offlineOnly
                val prepared = gateway.prepare(
                    title = detail.item.title,
                    pages = pages,
                    mode = ExportMode.CBZ,
                    loadPageBytes = { pageIndex ->
                        pageLoader.loadOriginalBytes(
                            detail = detail,
                            pageIndex = pageIndex,
                            preferOriginal = preferOriginal,
                            offlineOnly = offlineOnly,
                            sourceRoot = snapshot.sourceRoot,
                        )
                    },
                    onProgress = { progressText ->
                        update { it.copy(exportStatusText = progressText) }
                    },
                )
                unclaimed = prepared
                val firstFile = prepared.files.firstOrNull()
                if (firstFile != null) {
                    update { it.copy(isExporting = false, exportStatusText = null) }
                    val accepted = emitEvent(
                        GalleryDetailEvent.RequestSaveDocument(
                            prepared = prepared,
                            suggestedFileName = firstFile.file.name,
                            mimeType = firstFile.mimeType,
                        ),
                    )
                    if (accepted) unclaimed = null
                } else {
                    update { it.copy(isExporting = false, exportStatusText = null) }
                    snackbar("导出文件为空")
                }
            } catch (ce: CancellationException) {
                update { it.copy(isExporting = false, exportStatusText = null) }
                throw ce
            } catch (error: Throwable) {
                update { it.copy(isExporting = false, exportStatusText = null) }
                snackbar(error.message?.takeIf(String::isNotBlank) ?: "导出 CBZ 失败")
            } finally {
                unclaimed?.let { gateway.discard(it) }
            }
        }
    }

    fun completeSafExport(
        prepared: PreparedExport,
        targetUri: Uri?,
        contentResolver: ContentResolver,
    ) {
        scope.launch(dispatchers.io) {
            if (targetUri == null) {
                runCatching { gateway.removeStagingFolder(prepared.folder) }
                snackbar("已取消导出")
                return@launch
            }
            update { it.copy(isExporting = true, exportStatusText = "正在写入目标文件…") }
            try {
                val outcome = gateway.saveToSaf(
                    prepared = prepared,
                    targetUri = targetUri,
                    isTree = false,
                    contentResolver = contentResolver,
                    onProgress = { text -> update { it.copy(exportStatusText = text) } },
                )
                update { it.copy(isExporting = false, exportStatusText = null) }
                snackbar("已成功导出 CBZ（${outcome.savedCount} 个文件）")
            } catch (ce: CancellationException) {
                update { it.copy(isExporting = false, exportStatusText = null) }
                throw ce
            } catch (error: Throwable) {
                update { it.copy(isExporting = false, exportStatusText = null) }
                snackbar(error.message?.takeIf(String::isNotBlank) ?: "保存 CBZ 失败")
            }
        }
    }
}
