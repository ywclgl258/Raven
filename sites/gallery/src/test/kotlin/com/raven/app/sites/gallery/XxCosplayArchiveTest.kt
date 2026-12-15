package com.raven.app.sites.gallery

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaKind
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class XxCosplayArchiveTest {
    @Test
    fun feedCountsVideoWorksAndBadgesVideoContent() = runTest {
        val plugin = XxCosplaySitePlugin(FakeHttpClientAdapter().apply {
            stubHtml("$ORIGIN/", """
                <main>
                  $MIXED_CARD
                  $VIDEO_ONLY_CARD
                  <a class="break-inside-avoid" href="/albums/count-unknown"><h3>Count unknown</h3></a>
                  <a class="break-inside-avoid" href="/albums/mixed-count-unknown">
                    <h3>Mixed count unknown</h3><span aria-label="unknown images"></span>
                    <span aria-label="1 video">1</span>
                  </a>
                </main>
            """.trimIndent())
        })

        val page = plugin.loadFeed(FeedRequest(plugin.id))

        assertEquals(
            listOf("mixed", "video-video-only-1", "count-unknown", "mixed-count-unknown"),
            page.items.map { it.id },
        )
        assertEquals(listOf(MediaKind.PHOTO, MediaKind.VIDEO, MediaKind.PHOTO, MediaKind.PHOTO), page.items.map { it.kind })
        assertEquals(listOf(2, null, null, null), page.items.map { it.pageCount })
        assertEquals("$ORIGIN/albums/video-only#video-1", page.items[1].url)
        assertEquals(listOf("含视频", "视频", null, "含视频"), page.items.map { it.extra["badge"] })
    }

    @Test
    fun videoOnlyWorkKeepsThePageAndStillPaginates() = runTest {
        val http = FakeHttpClientAdapter().apply {
            stubHtml("$ORIGIN/", """
                <main>
                  $VIDEO_ONLY_CARD
                  <nav class="pagy series-nav"><a href="/?page=2">2</a></nav>
                </main>
            """.trimIndent())
            stubHtml("$ORIGIN/?page=2", "<main>$MIXED_CARD</main>")
        }
        val plugin = XxCosplaySitePlugin(http)

        val first = plugin.loadFeed(FeedRequest(plugin.id))

        assertEquals(MediaKind.VIDEO, first.items.single().kind)
        assertEquals(2, first.nextPage)
        assertEquals("mixed", plugin.loadFeed(FeedRequest(plugin.id, page = 2)).items.single().id)
    }

    private companion object {
        const val ORIGIN = "https://xxcosplay.com"
        const val MIXED_CARD = """
            <a class="break-inside-avoid" href="/albums/mixed">
              <h3>Mixed</h3><span aria-label="2 images">2</span><span aria-label="1 video">1</span>
            </a>
        """
        const val VIDEO_ONLY_CARD = """
            <a class="break-inside-avoid" href="/albums/video-only">
              <h3>Video only</h3><span aria-label="11 videos">11</span>
            </a>
        """
    }
}
