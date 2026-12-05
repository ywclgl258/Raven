package com.raven.app.sites.gallery

import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.GalleryUnlockCache
import com.raven.app.core.sitespi.UnlockedGallery
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CosersloveUnlockMergeTest {

    @After
    fun tearDown() = GalleryUnlockCache.clear()

    @Test
    fun unlockedGalleryReplacesPartialPagesWithFullList() = runTest {
        val album = "c337a386-d997-5e1b-b4d6-96101e8c5542"
        val base = "https://coserslove.com"
        val full = (1..127).map { "https://img.coserslove.com/pic/$album/img$it/lg.avif" }
        val originals = (1..127).map { "https://img.coserslove.com/pic/$album/img$it/xl.avif" }
        GalleryUnlockCache.put(
            UnlockedGallery(SiteId.COSERSLOVE, album, full, originals),
        )

        val page1 = CosersloveTestFixtures.LISTING.replace("11111111-1111-4111-8111-111111111111", album)
        val http = FakeHttpClientAdapter().apply {
            stubHtml("$base/album/$album", "<html><body><main><h1>Album</h1>" +
                "<img src=\"https://img.coserslove.com/pic/$album/a/md.avif\"/></main></body></html>")
        }
        val plugin = CosersloveSitePlugin(http)
        val detail = plugin.gallerySource!!.loadGalleryDetail("$base/album/$album")

        assertEquals(127, detail.pageCount)
        assertEquals(full.first(), detail.pages.first().imageUrl)
        assertEquals(originals.first(), detail.pages.first().originalImageUrl)
        assertTrue(page1.isNotBlank())
    }
}
