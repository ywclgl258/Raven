package com.raven.app.sites.audio

import com.raven.app.core.sitespi.ResolvedLink
import org.junit.Assert.assertEquals
import org.junit.Test

class Asmr100ShareQueryTest {
    @Test
    fun worksLinkUsesLastKeywordAndPageAfterDecoding() {
        val url = Asmr100QueryBuilder.BASE_URL + "/works?keyword=first&keyword=a%2Bb+c&page=2&page=4&=ignored"
        val feed = Asmr100Parsers.resolveShareLink(url) as ResolvedLink.Feed
        assertEquals("a+b c", feed.request.query)
        assertEquals(4, feed.request.page)
        assertEquals(emptyMap<String, String>(), Asmr100Parsers.parseQuery("  "))
    }
}
