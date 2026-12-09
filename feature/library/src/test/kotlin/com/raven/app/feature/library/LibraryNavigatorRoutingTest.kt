package com.raven.app.feature.library

import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.UpdateInboxItem
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryNavigatorRoutingTest {

    private val nav = RecordingLibraryNavigator()
    private val site = SiteId.R34V

    @Test
    fun `videos stay on the player and forward offline and queue flags`() {
        val video = sampleMedia(site, "v1", MediaKind.VIDEO)
        nav.openMedia(video)
        assertEquals(
            RecordingLibraryNavigator.VideoOpen(site, "v1", video.url, video.title, video.coverUrl, false, null, null),
            nav.videoOpens.single(),
        )

        nav.openMedia(video, offlineOnly = true, queueToken = "q1")
        val offline = nav.videoOpens.last()
        assertTrue(offline.offlineOnly)
        assertEquals("q1", offline.queueToken)
        assertNull(offline.startPositionMs)
        assertTrue(nav.readerOpens.isEmpty())
    }

    @Test
    fun `audio opens the work while online and stays silent offline`() {
        val audio = sampleMedia(site, "a1", MediaKind.AUDIO)
        nav.openMedia(audio)
        assertEquals("a1", nav.audioRoute?.mediaId)

        nav.audioRoute = null
        nav.openMedia(audio, offlineOnly = true)
        assertNull(nav.audioRoute)
        assertTrue(nav.galleryOpens.isEmpty())
    }

    @Test
    fun `galleries open the reader for local items resumed pages and queue tokens`() {
        val comic = sampleMedia(site, "c1", MediaKind.COMIC)
        nav.openMedia(comic)
        assertEquals(RecordingLibraryNavigator.GalleryOpen(site, "c1", comic.url), nav.galleryOpens.single())
        assertTrue(nav.readerOpens.isEmpty())

        nav.openMedia(comic, offlineOnly = true)
        assertTrue(nav.readerOpens.last().offlineOnly)

        nav.openMedia(comic, startPage = 7)
        assertEquals(7, nav.readerOpens.last().startPage)
        assertFalse(nav.readerOpens.last().offlineOnly)

        nav.openMedia(comic, queueToken = "q2")
        assertEquals("q2", nav.readerOpens.last().queueToken)

        nav.openMedia(sampleMedia(SiteId.LOCAL, "local1", MediaKind.COMIC))
        assertEquals(SiteId.LOCAL, nav.readerOpens.last().siteId)
        assertTrue(nav.readerOpens.last().offlineOnly)
    }

    @Test
    fun `novels always use the novel surface`() {
        val novel = sampleMedia(site, "n1", MediaKind.NOVEL)
        nav.openMedia(novel)
        assertEquals(
            RecordingLibraryNavigator.NovelOpen(site, "n1", novel.url, novel.title, novel.coverUrl),
            nav.novelOpens.single(),
        )
    }

    @Test
    fun `queue delivery reports acceptance and routes through openMedia`() = runTest {
        val comic = sampleMedia(site, "c9", MediaKind.COMIC)

        val accepted = nav.deliverQueueLaunch(comic, offlineOnly = false, queueToken = "token")

        assertTrue(accepted)
        assertEquals("token", nav.readerOpens.single().queueToken)
        assertEquals("c9", nav.readerOpens.single().mediaId)
    }

    @Test
    fun `inbox series galleries open the reader while other sources open their media`() {
        nav.openInboxItem(
            UpdateInboxItem(
                id = "i1",
                sourceKind = InboxSourceKind.SERIES_FOLLOW,
                sourceId = "series",
                sourceLabel = "Series",
                item = sampleMedia(site, "s1", MediaKind.COMIC),
                discoveredAt = 1L,
            ),
        )
        assertEquals("s1", nav.readerOpens.single().mediaId)

        nav.openInboxItem(
            UpdateInboxItem(
                id = "i2",
                sourceKind = InboxSourceKind.TAG_SUBSCRIPTION,
                sourceId = "tag",
                sourceLabel = "Tag",
                item = sampleMedia(site, "v3", MediaKind.VIDEO),
                discoveredAt = 2L,
            ),
        )
        assertEquals("v3", nav.videoOpens.single().mediaId)
    }

    @Test
    fun `identity-only calls keep empty titles and the unspecified reader page`() {
        nav.openVideo(site, "v2", "https://example.test/v2")
        assertEquals("", nav.videoOpens.single().title)
        assertEquals("", nav.videoOpens.single().coverUrl)
        assertFalse(nav.videoOpens.single().offlineOnly)
        assertNull(nav.videoOpens.single().queueToken)

        nav.openAudioWork(site, "a2", "https://example.test/a2")
        assertEquals("", nav.audioRoute?.title)

        nav.openNovel(site, "n2", "https://example.test/n2")
        assertEquals("", nav.novelOpens.single().title)
        assertEquals("", nav.novelOpens.single().coverUrl)

        nav.openReader(site, "c2", "https://example.test/c2")
        assertEquals(RavenRoute.Reader.UNSPECIFIED_START_PAGE, nav.readerOpens.single().startPage)
        assertFalse(nav.readerOpens.single().offlineOnly)

        nav.openSiteAccounts()
        assertEquals(1, nav.settingsCount)
    }
}
