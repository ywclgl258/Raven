package com.raven.app.sites.gallery

import com.raven.app.core.common.RustContract
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.test.runTest
import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * `raw_response_to_complete_result` for CosWives and FoamGirl.
 *
 * Every case feeds unmodified upstream HTML (or archive URLs) into the armed native path
 * (`setLegacyForbidden(true)`): while armed, any operation the native core cannot answer
 * throws instead of silently falling back to the Kotlin extractor.
 */
class GalleryRawResponseToCompleteResultTest {

    private suspend fun armed(block: suspend () -> Unit) {
        assumeTrue(RustParsers.load())
        assertTrue("native contract must be available", RustContract.handshake())
        RustContract.setLegacyForbidden(true)
        try {
            block()
        } finally {
            RustContract.setLegacyForbidden(false)
        }
    }

    @Test
    fun coswivesListingAndDetailHtmlDecodeThroughNativeParsersWhenArmed() = runTest {
        val descriptor = CoswivesSitePlugin.DESCRIPTOR
        val listingPage = GalleryHttpPage(listing("sample-post"), "$BASE/", fromCache = false)
        val detailPage = GalleryHttpPage(detail(), "$BASE/post/sample-post", fromCache = false)

        armed {
            val (items, totalPages) = CoswivesParsers.listing(listingPage, descriptor)
            assertEquals(1, items.size)
            val item = items.single()
            assertEquals(SiteId.COSWIVES, item.siteId)
            assertEquals("sample-post", item.id)
            assertEquals("$BASE/post/sample-post", item.url)
            assertEquals("Sample Post", item.title)
            assertEquals("$CDN/collections/sample-post/webp/1.webp", item.coverUrl)
            assertEquals("machi", item.author?.id)
            assertEquals("Machi", item.author?.name)
            assertEquals("$BASE/cosplayer/machi", item.author?.url)
            assertEquals("Sinful", item.tags.single { it.namespace == "category" }.label)
            val character = item.tags.single { it.namespace == "character" }
            assertEquals("sample", character.slug)
            assertEquals("Sample", character.label)
            assertEquals("$BASE/character/sample", character.url)
            assertEquals(200, totalPages)

            val (data, related) = CoswivesParsers.post(detailPage, descriptor)
            assertEquals("Sample Post", data.title)
            assertEquals("$CDN/collections/sample-post/webp/1.webp", data.coverUrl)
            assertEquals(
                listOf(
                    "$CDN/collections/sample-post/webp/1.webp",
                    "$CDN/collections/sample-post/webp/2.webp",
                ),
                data.images,
            )
            assertEquals("machi", data.authors.single().id)
            assertEquals("Machi", data.authors.single().name)
            assertEquals("$BASE/cosplayer/machi", data.authors.single().url)
            assertEquals("Cosplay", data.tags.single().label)
            assertEquals("tag", data.tags.single().namespace)
            assertEquals("Sinful", data.categories.single().label)
            assertTrue(data.characters.isEmpty())
            assertTrue(related.isEmpty())
        }
    }

    @Test
    fun foamGirlArchiveRoutingRunsThroughNativeParsersWhenArmed() = runTest {
        armed {
            val rootUrl = foamGirlArchiveUrl(page = 1, query = null)
            assertEquals("https://foamgirl.net/", rootUrl)
            assertEquals("https", URI(rootUrl).scheme)
            assertEquals("foamgirl.net", URI(rootUrl).host)

            val pagedUrl = foamGirlArchiveUrl(page = 2, query = "red tree")
            assertEquals("https://foamgirl.net/page/2?post_type=post&s=red+tree", pagedUrl)
            val pagedUri = URI(pagedUrl)
            assertEquals("https", pagedUri.scheme)
            assertEquals("foamgirl.net", pagedUri.host)
            assertEquals("/page/2", pagedUri.path)
            assertEquals("post_type=post&s=red+tree", pagedUri.rawQuery)

            val blankQueryUrl = foamGirlArchiveUrl(page = 3, query = "   ")
            assertEquals("https://foamgirl.net/page/3", blankQueryUrl)

            val root = requireNotNull(foamArchive("https://foamgirl.net/"))
            assertEquals(SiteId.FOAMGIRL, root.siteId)
            assertEquals(FOAMGIRL_LATEST_SECTION.id, root.section)
            assertEquals(1, root.page)
            assertNull(root.query)

            val search = requireNotNull(foamArchive("https://foamgirl.net/page/2/?post_type=post&s=red+tree"))
            assertEquals(SiteId.FOAMGIRL, search.siteId)
            assertEquals(FOAMGIRL_LATEST_SECTION.id, search.section)
            assertEquals(2, search.page)
            assertEquals("red tree", search.query)

            val plainPage = requireNotNull(foamArchive("https://foamgirl.net/page/3"))
            assertEquals(3, plainPage.page)
            assertNull(plainPage.query)
            assertEquals(FOAMGIRL_LATEST_SECTION.id, plainPage.section)
        }
    }

    @Test
    fun malformedGalleryHtmlRefusesKotlinFallbackWhenArmed() = runTest {
        val descriptor = CoswivesSitePlugin.DESCRIPTOR
        val malformedListing = GalleryHttpPage(
            "<html><body><h1>No cards</h1></body></html>",
            "$BASE/",
            fromCache = false,
        )
        val malformedDetail = GalleryHttpPage(
            "<html><body><h1>No images</h1></body></html>",
            "$BASE/post/missing",
            fromCache = false,
        )

        armed {
            // Native ops 225/226 return no frame for these bodies. RustParsers.decode turns
            // that null into noteLegacyExecution(operation), which throws IllegalStateException
            // while the legacy path is forbidden, so CoswivesParsers cannot fall back to Jsoup.
            assertThrows(IllegalStateException::class.java) {
                CoswivesParsers.listing(malformedListing, descriptor)
            }
            assertThrows(IllegalStateException::class.java) {
                CoswivesParsers.post(malformedDetail, descriptor)
            }
        }
    }

    private fun listing(postId: String) = """
        <html><body>
          <div class="post-grid post-grid-extended">
            <article class="post-card">
              <a class="card-thumb-link" href="/post/$postId">
                <img class="card-thumb-img" src="$CDN/collections/$postId/webp/1.webp" alt="Sample Post">
              </a>
              <div class="card-body">
                <a class="card-title" href="/post/$postId">Sample Post</a>
                <a class="post-card-cosplayer" title="Machi" href="/cosplayer/machi">Machi</a>
                <a href="/character/sample">Sample</a>
                <span class="card-tag">Sinful</span>
              </div>
            </article>
          </div>
          <div class="pager"><button>1</button><button>2</button><button>200</button></div>
        </body></html>
    """.trimIndent()

    private fun detail() = """
        <html><head><title>Sample Post (2P) | CosWives</title>
          <meta property="og:image" content="$CDN/collections/sample-post/webp/1.webp"></head><body>
          <h1>Sample Post</h1>
          <a class="post-hero-tag" href="/cosplayer/machi">Machi</a>
          <a class="post-hero-tag" href="/?tag=Cosplay">Cosplay</a>
          <span class="chip chip-purple">Sinful</span>
          <span class="chip chip-dark">49 Photo</span>
          <span class="chip chip-dark">73946 Views</span>
          <script>self.__next_f.push([1,"38:[\"$\",\"main\",null,{\"imagesArray\":[\"$CDN/collections/sample-post/webp/1.webp\",\"$CDN/collections/sample-post/webp/2.webp\"]}"])</script>
        </body></html>
    """.trimIndent()

    companion object {
        private const val BASE = "https://coswives.com"
        private const val CDN = "https://coswives-cdn.b-cdn.net"
    }
}
