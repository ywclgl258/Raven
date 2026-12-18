package com.raven.app

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.GalleryImageCounts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AlbumCountCacheTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun reopeningTheHostRestoresOnlyPublicDeclarations() = runTest {
        val site = SiteId.BUONDUA
        val id = "album-1"
        val item = MediaItem(site, id, "https://example.test/album/$id", MediaKind.PHOTO, "Album", pageCount = 20)
        val unlocked = GalleryDetail(
            item = item,
            pageCount = 5,
            pages = (1..5).map { index ->
                GalleryPage(index, "https://example.test/album/$id#$index", "https://example.test/img/$index.avif")
            },
        )
        val file = folder.root.resolve("album-counts.preferences_pb")
        var privateMode = false
        repeat(2) { pass ->
            val job = SupervisorJob()
            val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(job + Dispatchers.IO)) { file }
            val counts = GalleryImageCounts(site)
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
                val error = runCatching { counts.check(item.id, unlocked) }.exceptionOrNull()
                assertTrue(error is SiteException.ParseError && "5/20" in error.message)
            } finally {
                job.cancelAndJoin()
            }
        }
    }
}
