package com.raven.app

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.GalleryUnlockCache
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.UnlockedGallery
import com.raven.app.sites.gallery.CosersloveSitePlugin
import org.junit.Assert.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AlbumCountCacheTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun reopeningTheHostRestoresOnlyPublicDeclarations() = runTest {
        val site = SiteId.COSERSLOVE
        val id = "11111111-1111-5111-8111-111111111111"
        val item = MediaItem(site, id, "https://coserslove.com/album/$id", MediaKind.PHOTO, "Album", pageCount = 20)
        val images = (1..5).map { "https://img.coserslove.com/pic/$id/11111111-2222-5333-8444-11111111111$it/lg.avif" }
        val file = folder.root.resolve("album-counts.preferences_pb")
        var privateMode = false
        repeat(2) { pass ->
            val job = SupervisorJob()
            val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(job + Dispatchers.IO)) { file }
            val plugin = CosersloveSitePlugin(object : HttpClientAdapter {
                override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse = error("Expected cached verification")
            })
            val counts = plugin.imageCounts
            attachAlbumCounts(counts, site, store) { privateMode }
            try {
                if (pass == 0) {
                    counts.remember(listOf(item))
                    privateMode = true
                    counts.remember(listOf(item.copy(pageCount = 5)))
                    assertEquals(5, counts.expected(item.id))
                    privateMode = false
                }
                assertEquals(20, counts.expected(item.id))
                GalleryUnlockCache.put(UnlockedGallery(site, id, imageUrls = images))
                val error = runCatching { plugin.loadGalleryDetail(item.url) }.exceptionOrNull()
                assertTrue(error is SiteException.ParseError && "5/20" in error.message)
            } finally {
                GalleryUnlockCache.clear()
                job.cancelAndJoin()
            }
        }
    }
}
