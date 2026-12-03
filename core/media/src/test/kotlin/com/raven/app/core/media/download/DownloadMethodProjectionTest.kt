package com.raven.app.core.media.download

import com.raven.app.core.media.storage.DiskSidecarRecord
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.StorageLocation
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadMethodProjectionTest {
    @Test
    fun `standard and legacy sidecars cannot replace a pending original-image choice`() {
        val record = DiskSidecarRecord(kind = DownloadKind.COMIC, siteId = SiteId.EHENTAI, mediaId = "100", status = DownloadStatus.COMPLETED)
        val guard = DeletionGenerationGuard()
        val generation = guard.globalGeneration()
        val originalTask = DownloadItem(
            id = record.compositeDownloadId, siteId = record.siteId, mediaId = record.mediaId,
            url = "https://example.test/gallery/100", title = "Fixture", kind = record.kind,
            status = DownloadStatus.PAUSED, quality = GalleryDownloadQuality.ORIGINAL.value,
        )
        fun canProject(disk: DiskSidecarRecord, task: DownloadItem?) = shouldProjectDiskSidecar(
            disk, task, generation, generation, { generation }, guard,
        )
        assertFalse(canProject(record, originalTask))
        assertFalse(canProject(record.copy(quality = GalleryDownloadQuality.STANDARD.value), originalTask))
        assertTrue(canProject(record.copy(quality = GalleryDownloadQuality.ORIGINAL.value), originalTask))
        assertTrue(canProject(record, originalTask.copy(quality = null)))
        assertThrows(IllegalStateException::class.java) {
            projectDiskDownload(record, originalTask, StorageLocation.PRIVATE, now = 1L)
        }
    }

    @Test
    fun `an old playback sidecar cannot replace the chosen native source on a failed task`() {
        val record = DiskSidecarRecord(
            kind = DownloadKind.VIDEO, siteId = SiteId.R34V, mediaId = "100", quality = "720p",
            status = DownloadStatus.FAILED, isSiteDownload = false,
        )
        val task = DownloadItem(
            id = record.compositeDownloadId, siteId = record.siteId, mediaId = record.mediaId,
            url = "https://example.test/video/100", title = "Fixture", kind = record.kind,
            status = DownloadStatus.FAILED, quality = record.quality, isSiteDownload = true,
        )
        val guard = DeletionGenerationGuard()
        fun canProject(disk: DiskSidecarRecord) = shouldProjectDiskSidecar(disk, task, 0L, 0L, { 0L }, guard)
        assertFalse(canProject(record))
        assertFalse(canProject(record.copy(isSiteDownload = null)))
        assertTrue(canProject(record.copy(isSiteDownload = true)))
    }
}
