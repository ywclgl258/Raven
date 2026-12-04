package com.raven.app.sites.comic

import com.raven.app.core.sitespi.ResolvedLink
import org.junit.Assert.assertEquals
import org.junit.Test

class ComicUrlUnicodeTest {
    @Test
    fun wnacgResolvesSupplementaryCharactersInRawAndEncodedSearchLinks() {
        val resolver = requireNotNull(WnacgSitePlugin(FakeHttpClientAdapter()).linkResolver)
        val expected = "\uD840\uDC00\uD83D\uDE00"
        val encoded = "%F0%A0%80%80%F0%9F%98%80"
        for (term in listOf(expected, encoded)) {
            val link = resolver.resolve("https://www.wnacg.com/search/index.php?q=$term") as ResolvedLink.Feed
            assertEquals(expected, link.request.query)
            val tag = resolver.resolve("https://www.wnacg.com/albums-index-tag-$term.html") as ResolvedLink.Feed
            assertEquals(expected, tag.request.query)
        }
    }
}
