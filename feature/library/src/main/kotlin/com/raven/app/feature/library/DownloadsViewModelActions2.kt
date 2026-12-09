package com.raven.app.feature.library

import com.raven.app.core.media.reader.UpscaleTarget
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadStatus
import kotlinx.coroutines.flow.map

/**
 * DownloadsViewModel actions as same-package extensions; call sites are unchanged.
 */

internal fun DownloadsViewModel.dismissIntegritySheet() = integrityActions.dismiss()

internal fun DownloadsViewModel.startUpscale(items: List<DownloadItem>) {
        val targets = items
            .filter { it.isUpscalableGallery() && it.status == DownloadStatus.COMPLETED }
            .map { UpscaleTarget(it.siteId, it.mediaId, it.url, it.title) }
        val service = offlineUpscale ?: return
        if (!service.start(targets)) {
            feedback.show(service.progress.value.message ?: "无法开始超分")
        }
    }

internal fun DownloadsViewModel.cancelUpscale() = offlineUpscale?.cancel()
