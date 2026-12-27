package com.raven.app.feature.player

import com.raven.app.core.media.download.OfflineMediaHandle
import com.raven.app.core.media.download.file.OfflineFileManifest
import com.raven.app.core.media.download.file.OfflineFileUnit
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioWorkOfflineDetailTest {
    @Test
    fun `builds offline audio detail from manifest and local files`() {
        val folder = File(System.getProperty("java.io.tmpdir"), "raven-audio-offline-${System.nanoTime()}").apply { mkdirs() }
        try {
            val first = File(folder, "01.mp3").apply { writeText("x") }
            val second = File(folder, "02.ogg").apply { writeText("x") }
            val stale = File(folder, "old.mp3").apply { writeText("x") }
            val manifest = OfflineFileManifest(
                siteId = "asmr100",
                mediaId = "w1",
                kind = "AUDIO",
                title = "离线音声",
                coverUrl = "https://example/cover.jpg",
                url = "https://example/work/1",
                description = "简介",
                authors = listOf(AuthorRef("a1", "作者")),
                tags = listOf(TagRef("romance", "Romance", "tag")),
                units = listOf(
                    OfflineFileUnit("t1", "01.mp3", url = "https://example/t1", label = "第一轨"),
                    OfflineFileUnit("t2", "02.ogg", url = "https://example/t2", label = ""),
                ),
            )
            val handle = OfflineMediaHandle.OfflineAudio(
                sourceRoot = folder.absolutePath,
                files = listOf(stale.absolutePath, second.absolutePath, first.absolutePath),
                manifest = manifest,
            )

            val detail = buildOfflineAudioDetail(
                RavenRoute.AudioWork("asmr100", "w1", "https://example/work/1", "路由标题", ""),
                SiteId.of("asmr100"),
                handle,
                fileUri = { it.toURI().toString() },
            )

            assertEquals("离线音声", detail.item.title)
            assertEquals("简介", detail.description)
            assertEquals(listOf(AuthorRef("a1", "作者")), detail.authors)
            assertEquals(listOf(TagRef("romance", "Romance", "tag")), detail.tags)
            assertEquals(listOf("第一轨", "02"), detail.streams.map { it.label })
            assertTrue(detail.streams.all { it.url.startsWith("file:") })
        } finally {
            folder.deleteRecursively()
        }
    }
}
