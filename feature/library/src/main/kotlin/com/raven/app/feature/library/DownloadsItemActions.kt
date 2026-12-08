package com.raven.app.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus

/** 下载条目动作语义：批量控制可见性、主操作分发与主操作文案。 */
internal fun DownloadsUiState.hasBatchControls(): Boolean =
    activeTransferCount > 0 || pausedCount > 0 || attentionCount > 0 || completedCount > 0

internal fun handleDownloadPrimaryAction(
    navigator: LibraryNavigator,
    item: DownloadItem,
    pause: (String) -> Unit,
    resume: (String) -> Unit,
    retry: (String) -> Unit,
) {
    when (item.status) {
        DownloadStatus.COMPLETED -> openDownloadedItem(navigator, item)
        DownloadStatus.DOWNLOADING,
        DownloadStatus.QUEUED,
        DownloadStatus.RETRY_WAIT -> pause(item.id)
        DownloadStatus.PAUSED -> resume(item.id)
        DownloadStatus.FAILED,
        DownloadStatus.CANCELLED -> retry(item.id)
    }
}

@Composable
internal fun DownloadItem.primaryActionLabel(): String = stringResource(
    when (status) {
        DownloadStatus.COMPLETED -> if (kind == DownloadKind.VIDEO) R.string.library_download_open_video else R.string.library_download_open_gallery
        DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED, DownloadStatus.RETRY_WAIT -> R.string.library_download_pause
        DownloadStatus.PAUSED -> R.string.library_download_resume
        DownloadStatus.FAILED, DownloadStatus.CANCELLED -> R.string.library_download_retry
    },
)
