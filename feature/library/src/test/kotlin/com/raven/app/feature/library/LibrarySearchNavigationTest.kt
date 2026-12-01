package com.raven.app.feature.library

import com.raven.app.core.database.dao.LibrarySearchHit
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Test

class LibrarySearchNavigationTest {
    @Test
    fun audioHistorySearchOpensTheSameWorkAsItsHistoryCard() {
        val site = SiteId.of("audio-fixture")
        val item = sampleMedia(site, "record", MediaKind.AUDIO)
        val navigator = RecordingLibraryNavigator()
        navigator.openMedia(item)
        val expected = RavenRoute.AudioWork(site.value, item.id, item.url, item.title, item.coverUrl)
        assertEquals(expected, navigator.audioRoute)
        navigator.audioRoute = null

        navigator.openSearchHit(LibrarySearchHit(
            1, "watch_progress", site.value, item.id, item.id, item.kind.name, item.title, "", url = item.url,
        ))
        assertEquals(expected.copy(coverUrl = ""), navigator.audioRoute)
    }
}
