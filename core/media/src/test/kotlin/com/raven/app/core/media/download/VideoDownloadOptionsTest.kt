package com.raven.app.core.media.download

import com.raven.app.core.media.storage.DiskSidecarRecord
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.StorageLocation
import com.raven.app.core.model.VideoStream
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import com.raven.app.core.media.storage.readSidecar
import com.raven.app.core.media.storage.videoSidecarFile
import com.raven.app.core.media.storage.writeVideoSidecar

class VideoDownloadOptionsTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `options keep native links and safe offline streams at other cache qualities`() {
        val playback = VideoStream("720p", "HD", "https://cdn.example/play/720.m3u8", isHls = true)
        val native = playback.copy(url = "https://cdn.example/file?id=7&download=true", isHls = false, isSiteDownload = true)
        val progressive = VideoStream("", "480p", "http://cdn.example/files/480.mp4")
        val default = VideoStream("", "", "https://cdn.example/files/default")
        val invalid = listOf("/relative.mp4", "file:///video.mp4", "https://user@cdn.example/file", "https:///file", "").map {
            VideoStream("1080p", "1080p", it, isSiteDownload = true)
        }
        val preview = VideoStream("1080p", "1080p", "https://cdn.example/preview.mp4", isPreviewOnly = true)

        val options = videoDownloadOptions(
            invalid + listOf(playback, preview, progressive, native, default, progressive.copy(quality = "480p")),
        )

        assertEquals(listOf(native, progressive, default), options)
    }

    @Test
    fun `retry restores the recorded method and quality while legacy rows can use the first match`() {
        val native = VideoStream("720p", "HD", "https://cdn.example/fresh-file", isSiteDownload = true)
        val playback = native.copy(url = "https://cdn.example/fresh-view", isSiteDownload = false)
        val otherQuality = native.copy(quality = "Source", label = "720p")
        val fresh = listOf(otherQuality, native, playback)
        val legacy = Json.decodeFromString(
            VideoDownloadMeta.serializer(),
            """{"siteId":"iwara","mediaId":"video","title":"Title","url":"https://www.iwara.tv/video/video","quality":"720p"}""",
        )
        assertNull(legacy.isSiteDownload)
        assertEquals(otherQuality, selectVideoDownloadRetryStream(fresh, legacy.quality, legacy.isSiteDownload))

        for (selected in listOf(native, playback)) {
            val metadata = legacy.copy(isSiteDownload = selected.isSiteDownload)
            val stored = Json.encodeToString(VideoDownloadMeta.serializer(), metadata)
            val restored = Json.decodeFromString(VideoDownloadMeta.serializer(), stored)
            assertEquals(selected, selectVideoDownloadRetryStream(fresh, restored.quality, restored.isSiteDownload))
            assertNull(selectVideoDownloadRetryStream(fresh - selected, restored.quality, restored.isSiteDownload))
        }
    }

    @Test
    fun `video sidecar retains explicit playback method under the established cache key`() {
        val storage = StorageRootManager(context = null, settingsDataStore = null, privateRootOverride = tempFolder.root)
        val layout = storage.ensure(StorageLocation.PRIVATE)
        val record = DiskSidecarRecord(
            kind = DownloadKind.VIDEO,
            siteId = SiteId.R34V,
            mediaId = "sample",
            quality = "720p",
            isSiteDownload = false,
        )

        storage.writeVideoSidecar(record, layout)
        val saved = requireNotNull(storage.readSidecar(storage.videoSidecarFile(record.siteId, record.mediaId, record.quality, layout)))

        assertEquals("${record.siteId.value}:sample:720p", saved.cacheKey)
        assertEquals(false, saved.isSiteDownload)
    }
}
