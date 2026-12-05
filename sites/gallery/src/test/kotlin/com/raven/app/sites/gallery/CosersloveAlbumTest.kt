package com.raven.app.sites.gallery

import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.sites.gallery.CosersloveTestFixtures.ALBUM
import com.raven.app.sites.gallery.CosersloveTestFixtures.BASE
import com.raven.app.sites.gallery.CosersloveTestFixtures.SECOND_ALBUM
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CosersloveAlbumTest {

    @Test
    fun albumDetailExtractsImagesVariantsAstroPropsMetadataRelatedAndMultiPage() = runTest {
        val coserId = "5e86d3b2-0903-4d0b-932e-8d39780ea8cc"
        val img1 = "33333333-3333-4333-8333-333333333333"
        val img2 = "44444444-4444-4444-8444-444444444444"
        val img3 = "55555555-5555-4555-8555-555555555555"
        val img4 = "66666666-6666-4666-8666-666666666666"
        val img5 = "77777777-7777-4777-8777-777777777777"
        val page1Html = """
            <!doctype html>
            <html>
            <head>
              <title>Starlight Photobook - CosersLove</title>
              <meta name="description" content="Sample Astro album description" />
              <meta property="og:image" content="https://img.coserslove.com/pic/$ALBUM/$img1/md.avif" />
            </head>
            <body>
              <header><nav><a href="/tag/nav-noise">Nav Noise</a></nav></header>
              <main>
                <h1>Starlight Photobook</h1>
                <time datetime="2026-11-28T10:00:00Z">2026-11-28</time>
                <a href="/coser/$coserId">@LunaCoser</a>
                <a href="/category/anime">Anime</a>
                <a href="/tag/starlight">#Starlight</a>
                <a href="/tag/maid%20outfit">#Maid Outfit</a>
                <div class="album-photos">
                  <a href="https://img.coserslove.com/pic/$ALBUM/$img1/orig.avif">
                    <img src="https://img.coserslove.com/pic/$ALBUM/$img1/md.avif"
                         srcset="https://img.coserslove.com/pic/$ALBUM/$img1/md.avif 600w, https://img.coserslove.com/pic/$ALBUM/$img1/lg.avif 1600w" />
                  </a>
                  <img src="https://img.coserslove.com/pic/$ALBUM/$img2/md.avif" />
                </div>
                <astro-island props="{&quot;images&quot;:[&quot;https://img.coserslove.com/pic/$ALBUM/$img2/lg.avif&quot;,&quot;https://img.coserslove.com/pic/$ALBUM/$img3/md.avif&quot;]}"></astro-island>
                <nav aria-label="Pagination">
                  <a href="/album/$ALBUM/2" aria-label="Next page">2</a>
                </nav>
                <section>
                  <h2>相关推荐</h2>
                  <div class="masonry-grid">
                    <article class="masonry-item">
                      <a href="/album/$SECOND_ALBUM">
                        <img src="https://img.coserslove.com/pic/$SECOND_ALBUM/$img4/md.avif" alt="Related Set" />
                        <h3>Related Set</h3>
                      </a>
                    </article>
                  </div>
                </section>
              </main>
            </body>
            </html>
        """.trimIndent()
        val page2Html = """
            <!doctype html>
            <html><body><main>
              <img src="https://img.coserslove.com/pic/$ALBUM/$img4/lg.avif" />
              <a href="/album/$ALBUM/3" aria-label="Next page">Next</a>
              <a href="/album/$ALBUM/3" aria-label="Last page">3</a>
            </main></body></html>
        """.trimIndent()
        val page3Html = """<main><img src="https://img.coserslove.com/pic/$ALBUM/$img5/lg.avif" />
                   <a href="/album/$ALBUM/2" aria-label="Previous page">Previous</a></main>"""
        val http = FakeHttpClientAdapter().apply {
            stubHtml("$BASE/album/$ALBUM", page1Html)
            stubHtml("$BASE/album/$ALBUM/2", page2Html)
            stubHtml("$BASE/album/$ALBUM/3", page3Html)
        }
        val plugin = CosersloveSitePlugin(http)
        assertEquals(AuthMode.None, plugin.authProvider.mode)
        assertTrue(SiteCapability.CHALLENGE_VERIFICATION in plugin.descriptor.capabilities)
        assertTrue(SiteCapability.SEARCH in plugin.descriptor.capabilities)
        assertTrue(SiteCapability.DIRECTORY in plugin.descriptor.capabilities)
        assertTrue(SiteCapability.ORIGINAL_IMAGES in plugin.descriptor.capabilities)

        val detail = plugin.gallerySource.loadGalleryDetail("$BASE/album/$ALBUM/")
        assertEquals(ALBUM, detail.item.id)
        assertEquals("Starlight Photobook", detail.item.title)
        assertEquals("2026-11-28", detail.item.dateLabel)
        assertEquals("Sample Astro album description", detail.description)
        assertEquals("https://img.coserslove.com/pic/$ALBUM/$img1/md.avif", detail.item.coverUrl)
        assertEquals(listOf("LunaCoser"), detail.authors.map { it.name })
        assertEquals(listOf("Anime"), detail.categories.map { it.label })
        assertEquals(listOf("starlight", "maid outfit"), detail.tags.map { it.slug })
        assertEquals(listOf(SECOND_ALBUM), detail.related.map { it.id })

        assertEquals(5, detail.pageCount)
        assertEquals(5, detail.pages.size)
        assertEquals("https://img.coserslove.com/pic/$ALBUM/$img1/lg.avif", detail.pages[0].imageUrl)
        assertEquals("https://img.coserslove.com/pic/$ALBUM/$img1/md.avif", detail.pages[0].thumbUrl)
        assertEquals("https://img.coserslove.com/pic/$ALBUM/$img1/orig.avif", detail.pages[0].originalImageUrl)
        assertEquals("https://img.coserslove.com/pic/$ALBUM/$img2/lg.avif", detail.pages[1].imageUrl)
        assertEquals("https://img.coserslove.com/pic/$ALBUM/$img2/md.avif", detail.pages[1].thumbUrl)
        assertEquals("https://img.coserslove.com/pic/$ALBUM/$img3/md.avif", detail.pages[2].imageUrl)
        assertNull(detail.pages[2].originalImageUrl)
        assertEquals("https://img.coserslove.com/pic/$ALBUM/$img4/lg.avif", detail.pages[3].imageUrl)
        assertEquals("$BASE/album/$ALBUM#p=4", detail.pages[3].pageUrl)
        assertEquals("https://img.coserslove.com/pic/$ALBUM/$img5/lg.avif", detail.pages[4].imageUrl)

        assertEquals(3, http.recordedRequests.size)
        val cachedPage = plugin.gallerySource.resolvePageImage("$BASE/album/$ALBUM#p=2")
        assertEquals(2, cachedPage.index)
        assertEquals(3, http.recordedRequests.size)
        val reloadedPage = plugin.gallerySource.loadGalleryPage(detail, pageIndex = 1, forceReload = true)
        assertEquals(1, reloadedPage.index)
        assertEquals(6, http.recordedRequests.size)
    }

    @Test
    fun albumDetailRejectsEmptyOrChangedMarkupAndSurfacesChallenges() = runTest {
        val http = FakeHttpClientAdapter().apply {
            stubHtml("$BASE/album/$ALBUM", "<main><h1>No Photos Here</h1></main>")
            stubHtml(
                "$BASE/album/$SECOND_ALBUM",
                "Checking your browser",
                code = 403,
                headers = mapOf("Cf-Mitigated" to listOf("challenge")),
            )
        }
        val plugin = CosersloveSitePlugin(http)
        val empty = runCatching { plugin.gallerySource.loadGalleryDetail("$BASE/album/$ALBUM") }.exceptionOrNull()
        assertTrue(empty is SiteException.ParseError)
        val challenge = runCatching { plugin.gallerySource.loadGalleryDetail("$BASE/album/$SECOND_ALBUM") }
            .exceptionOrNull() as SiteException.Forbidden
        assertTrue(challenge.isChallenge)
        assertEquals(SiteId.COSERSLOVE, challenge.siteId)
    }
}
