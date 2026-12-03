package com.raven.app.sites.comic

import com.raven.app.core.model.SiteException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GuazimanhuaChapterTest {
    @Test
    fun chapterUsesReaderImagesInDomOrderOutsideLegacyCdnPath() = runTest {
        val second = "https://img.guazicdn.com//dm5/chapter/2.webp"
        val oldOutsideReader = "https://img.guazicdn.com/th/comics/chapters/other/0.webp"
        val source = source(
            """
              <img src="$oldOutsideReader">
              <div class="comic-page-stream">
                <img class="reading-image is-active" data-src="$FIRST" src="/placeholder.gif">
                <img class="reading-image" src="//img.guazicdn.com//dm5/chapter/2.webp">
                <img class="reading-image" src="$FIRST">
                <img class="reading-image" src="https://example.invalid/page.webp">
                <img class="reading-image" src="https://user@img.guazicdn.com/page.webp">
                <img class="reading-image" src="https://img.guazicdn.com:8443/page.webp">
              </div>
            """.trimIndent(),
        )

        val detail = source.loadGalleryDetail(CHAPTER)

        assertEquals(2, detail.pageCount)
        assertEquals(listOf(FIRST, second), detail.pages.map { it.imageUrl })
        assertEquals(second, source.loadGalleryPage(detail, 2, forceReload = true).imageUrl)
        assertEquals(second, source.resolvePageImage("$CHAPTER#2", preferOriginal = false).imageUrl)
    }

    @Test
    fun emptyChapterSurfacesParseErrorInsteadOfOnePhantomPage() = runTest {
        val source = source("""
            <div class="comic-page-stream">
              <img class="reading-image" src="https://example.invalid/page.webp">
            </div>
        """.trimIndent())

        val error = runCatching { source.loadGalleryDetail(CHAPTER) }.exceptionOrNull()
        val imageError = runCatching { source.resolvePageImage("$CHAPTER#1", preferOriginal = false) }.exceptionOrNull()

        assertTrue(error is SiteException.ParseError)
        assertTrue(imageError is SiteException.ParseError)
    }

    private fun source(html: String) = GuazimanhuaSitePlugin(
        FakeHttpClientAdapter().apply { onUrlText(CHAPTER, html) },
    ).gallerySource

    private companion object {
        const val CHAPTER = "https://www.guazimanhua.com/chapter.php?id=321"
        const val FIRST = "https://img.guazicdn.com//dm5/chapter/1.webp"
    }
}
