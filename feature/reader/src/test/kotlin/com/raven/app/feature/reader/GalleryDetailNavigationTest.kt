package com.raven.app.feature.reader

import android.net.Uri
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryDetailNavigationTest {
    @Test
    fun openVideoKeepsSecondEmbeddedIdentityAndRejectsPlaceholdersWhileReaderStaysOnOriginalGallery() {
        val articleUrl = "https://cosplaytele.com/g05-two-clips/"
        val first = MediaItem(
            siteId = SiteId.COSPLAYTELE,
            id = "video-first",
            url = "$articleUrl#video-first",
            kind = MediaKind.VIDEO,
            title = "文章内视频 1",
        )
        val second = MediaItem(
            siteId = SiteId.COSPLAYTELE,
            id = "video-second",
            url = "$articleUrl#video-second",
            kind = MediaKind.VIDEO,
            title = "文章内视频 2",
        )
        val detail = sampleGalleryDetail(
            siteId = SiteId.COSPLAYTELE,
            mediaId = "g05-two-clips",
            pageCount = 12,
            kind = MediaKind.PHOTO,
            embeddedVideos = listOf(first, second),
        ).let { sample ->
            sample.copy(item = sample.item.copy(url = articleUrl))
        }
        val parent = RavenRoute.ReaderParent("series-g05", "G05", "https://cosplaytele.com/series/g05/")
        val videos = mutableListOf<MediaItem>()
        val readerCalls = mutableListOf<ReaderOpenCall>()
        val navigator = object : ReaderNavigator {
            override fun openReader(
                siteId: SiteId,
                mediaId: String,
                url: String,
                startPage: Int,
                offlineOnly: Boolean,
                queueToken: String?,
                parent: RavenRoute.ReaderParent?,
            ) {
                readerCalls += ReaderOpenCall(siteId, mediaId, url, startPage, offlineOnly, queueToken, parent)
            }

            override fun openVideo(
                siteId: SiteId,
                mediaId: String,
                url: String,
                title: String,
                coverUrl: String,
            ) {
                videos += MediaItem(siteId = siteId, id = mediaId, url = url, kind = MediaKind.VIDEO, title = title, coverUrl = coverUrl)
            }

            override fun openTagFeed(siteId: SiteId, tag: TagRef) = Unit
            override fun openAuthorFeed(siteId: SiteId, author: AuthorRef) = Unit
            override fun openTagSearch(tag: TagRef, crossSite: Boolean, sourceSiteId: SiteId?) = Unit
            override fun openAuthorSearch(author: AuthorRef, crossSite: Boolean, sourceSiteId: SiteId?) = Unit
            override fun openSiteAccount(siteId: SiteId) = Unit
            override fun setSystemBarsVisible(visible: Boolean) = Unit
            override fun setReaderBrightness(value: Float) = Unit
            override fun setKeepScreenOn(enabled: Boolean) = Unit
            override fun shareFiles(uris: List<Uri>, mimeType: String, subject: String) = Unit
            override fun navigateBack() = Unit
        }
        val navigation = GalleryDetailNavigation(
            navigator = navigator,
            uiState = GalleryDetailUiState(
                siteId = SiteId.COSPLAYTELE,
                mediaId = detail.item.id,
                url = detail.item.url,
                detail = detail,
            ),
            detail = detail,
            parent = parent,
        )

        navigation.openVideo(first)
        navigation.openVideo(second)
        navigation.openVideo(second.copy(id = "", url = "$articleUrl#missing-id"))
        navigation.openVideo(second.copy(kind = MediaKind.PHOTO))
        navigation.openVideo(second.copy(url = ""))

        assertEquals(listOf("video-first", "video-second"), videos.map { it.id })
        assertEquals(listOf("$articleUrl#video-first", "$articleUrl#video-second"), videos.map { it.url })
        assertEquals("文章内视频 2", videos.last().title)

        navigation.openReader(page = 4, offline = false)
        val reader = readerCalls.single()
        assertEquals(SiteId.COSPLAYTELE, reader.siteId)
        assertEquals(detail.item.id, reader.mediaId)
        assertEquals(articleUrl, reader.url)
        assertEquals(4, reader.startPage)
        assertEquals(parent, reader.parent)
        assertTrue(reader.offlineOnly.not())
    }

    private data class ReaderOpenCall(
        val siteId: SiteId,
        val mediaId: String,
        val url: String,
        val startPage: Int,
        val offlineOnly: Boolean,
        val queueToken: String?,
        val parent: RavenRoute.ReaderParent?,
    )
}
