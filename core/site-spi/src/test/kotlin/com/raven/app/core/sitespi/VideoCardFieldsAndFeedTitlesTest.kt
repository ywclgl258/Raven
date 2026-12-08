package com.raven.app.core.sitespi

import com.raven.app.core.model.SiteSectionSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoCardFieldsAndFeedTitlesTest {

    @Test
    fun `title prefers cleaned primary text and falls back to the image alt`() {
        assertEquals("Hello World", VideoCardFields.title("  Hello\u00a0World ", "ignored"))
        assertEquals("Alt Text", VideoCardFields.title("   ", " Alt\u200b Text "))
        assertEquals("", VideoCardFields.title(null, null))
    }

    @Test
    fun `thumbnail skips blanks data uris and rejected placeholder prefixes`() {
        val picked = VideoCardFields.thumbnail(
            candidates = listOf(null, " ", "data:image/png;base64,abc", "/template/cover.jpg", "https://cdn/x.jpg"),
            rejectPrefixes = listOf("/template/"),
        )
        assertEquals("https://cdn/x.jpg", picked)
        assertNull(VideoCardFields.thumbnail(listOf("data:image/png;base64,abc")))
    }

    @Test
    fun `absolute resolves relative paths and rejects blank or unsafe values`() {
        assertEquals("https://site.test/a/b.jpg", VideoCardFields.absolute("https://site.test/a/", "b.jpg"))
        assertEquals("", VideoCardFields.absolute("https://site.test/", null))
        assertEquals("", VideoCardFields.absolute("https://site.test/", "javascript:alert(1)"))
    }

    @Test
    fun `section titles honour exact and case-insensitive matching with fallback`() {
        val sections = listOf(
            SiteSectionSpec(id = "latest", title = "最近更新"),
            SiteSectionSpec(id = "popular", title = "热门"),
        )
        assertEquals("热门", FeedTitles.sectionTitle(sections, "popular", "默认"))
        assertEquals("默认", FeedTitles.sectionTitle(sections, "POPULAR", "默认"))
        assertEquals("热门", FeedTitles.sectionTitle(sections, "POPULAR", "默认", ignoreCase = true))
        assertEquals("默认", FeedTitles.sectionTitle(sections, null, "默认"))
    }

    @Test
    fun `category titles localize known slugs and pass through unknown ones`() {
        val names = mapOf("doujinshi" to "同人志")
        assertEquals("同人志", FeedTitles.categoryTitle("DOUJINSHI", names))
        assertEquals("unknown", FeedTitles.categoryTitle("unknown", names))
        assertNull(FeedTitles.categoryTitle("  ", names))
        assertEquals("同人志", FeedTitles.knownSectionTitle("doujinshi", names))
        assertNull(FeedTitles.knownSectionTitle("other", names))
    }
}
