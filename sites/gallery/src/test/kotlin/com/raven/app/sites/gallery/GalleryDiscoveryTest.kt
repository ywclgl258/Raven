package com.raven.app.sites.gallery

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryDiscoveryTest {
    private val http = FakeHttpClientAdapter()
    private val hub = "https://hub.pixibb.com"
    private val photo = "https://cosplay.pixibb.com/forest/"
    private val model = "$hub/model/blue-river/"
    private val tag = "$hub/tag/blue-river/"
    private val pix = PixiBBSitePlugin(http)
    private val root = "https://buondua.com"
    private val buon = BuonDuaSitePlugin(http)

    private fun card(url: String) = """
        <div class="featured__post-single">
          <div class="post-thumb"><img src="https://wpmedia001.pixibb.com/cover.jpg"></div>
          <h2 class="post-title"><a href="$url">Blue River</a></h2>
        </div>
    """

    @Test
    fun directoryAndModelPagesAreSeparateAndOnlyModelLinksBecomeEntries() = runTest {
        val directory = requireNotNull(pix.directorySource)
        val models = "$hub/models/page/2/"
        val resolver = requireNotNull(pix.linkResolver)
        assertEquals("models", directory.directorySections().single().id)
        assertEquals(models, resolver.canonicalize(models))
        http.stubHtml(models, card(model) + card(model) + card(tag) + card(photo))
        val entry = directory.loadDirectory("models", page = 2).single()
        assertEquals("blue-river", entry.id)
        assertEquals(SearchScope.AUTHOR, entry.kind)
        assertEquals("https://wpmedia001.pixibb.com/cover.jpg", entry.coverUrl)
        assertEquals(model, entry.url)
        http.stubHtml(model, card(photo))
        assertEquals(entry.id, directory.loadDirectory("models", query = "Blue River").single().id)
        http.stubHtml("$hub/model/unknown/", "missing", code = 404)
        assertTrue(directory.loadDirectory("models", query = "Unknown").isEmpty())
        http.stubHtml("$hub/models/page/3/", "missing", code = 404)
        assertTrue(directory.loadDirectory("models", page = 3).isEmpty())
        // Page 2 redirecting back to page 1 is the end of the directory, not a broken page.
        http.stubHtml(models, card(model), finalUrl = "$hub/models/")
        assertTrue(directory.loadDirectory("models", page = 2).isEmpty())
    }

    @Test
    fun taxonomyAndRelatedLinksWorkAcrossPhotoAndVideoWithoutMixingScopes() = runTest {
        val video = "${photo}videos/"
        val html = """
            <div class="post-information">
              <a href="$model">Blue River</a><a href="$tag">Blue River</a>
              <a href="https://wrong.example/model/bad/">Wrong</a>
            </div>
            <h1 class="pixibb-videos-heading">Forest</h1>
            <div class="entry-content"><p><img src="https://wpmedia001.pixibb.com/forest.jpg"></p></div>
        """ + card(photo) + card(video)
        http.stubHtml(photo, html)
        http.stubHtml(video, html)
        val album = requireNotNull(pix.gallerySource).loadGalleryDetail(photo)
        val clip = requireNotNull(pix.videoSource).loadVideoDetail(video)
        assertEquals(model, album.authors.single().url)
        assertEquals(tag, clip.tags.single().url)
        assertEquals(clip.authors, album.authors)
        assertEquals(clip.tags, album.tags)
        assertEquals(photo, clip.related.single().url)
        assertEquals(video, album.related.single().url)
        val source = requireNotNull(pix.searchSource)
        val query = FeedRequest(pix.id, scope = SearchScope.AUTHOR, query = "Blue River")
        http.stubHtml(model, card(photo) + """<a href="${model}page/2/">2</a><a href="${tag}page/55/">55</a>""")
        assertEquals(2, source.search(query).totalPages)
        http.stubHtml("${model}page/2/", card(video), finalUrl = "${tag}page/2/")
        assertTrue(suspendRunCatching { source.search(query.copy(page = 2)) }.exceptionOrNull() is SiteException.ParseError)
        assertNull(pix.linkResolver?.resolve("$hub/model/name%2Fbad/"))
        assertNull(pix.linkResolver?.resolve("$hub/tag/name/?s=other"))
    }

    @Test
    fun keywordsTagsAndRelatedAlbumsKeepTheirOwnOffsets() = runTest {
        val source = requireNotNull(buon.searchSource)
        val resolver = requireNotNull(buon.linkResolver)
        val url = "$root/?search=blue+sky"
        val tagged = "$root/tag/blue-sky"
        val album = "$root/lake-124"
        val link = """<a href="$tagged">Blue Sky</a>"""
        val row = """<div class="items-row"><h2><a href="$album">Lake</a></h2><div class="item-tags">$link</div></div>"""
        http.stubHtml(url, row + """<a href="$url&amp;start=20">2</a><a href="$tagged?start=80">5</a>""")
        val query = FeedRequest(buon.id, query = "blue sky")
        val first = source.search(query)
        assertEquals(2, first.totalPages)
        assertEquals(tagged, first.items.single().tags.single().url)
        val next = (resolver.resolve("$tagged?start=20") as ResolvedLink.Feed).request
        assertEquals(SearchScope.TAG, next.scope)
        assertEquals(2, next.page)
        http.stubHtml("$tagged?start=20", row)
        assertEquals(album, source.search(next).items.single().url)
        http.stubHtml(album, """
            <h1>Lake (1 photo)</h1><img alt="Lake photo 1" src="https://i2.buondua.com/lake.jpg">
            <div class="article-tags">$link</div>$row
        """ + row.replace("lake-124", "other-125"))
        val detail = requireNotNull(buon.gallerySource).loadGalleryDetail(album)
        assertEquals(tagged, detail.tags.single().url)
        assertEquals("125", detail.related.single().id)
        http.stubHtml("$url&start=20", """<div class="view-list"><pre>No item here!</pre></div>""")
        assertTrue(source.search(query.copy(page = 2)).items.isEmpty())
        http.stubHtml(url, row, finalUrl = "$root/")
        assertTrue(suspendRunCatching { source.search(query) }.exceptionOrNull() is SiteException.ParseError)
        listOf("/tag/a/b", "/tag/a%2Fb", "/?page=bad", "/?search=blue&start=15").forEach {
            assertNull(resolver.resolve("$root$it"))
        }
    }
}
