package com.raven.app.sites.video

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ResolvedLink
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CospieParserTest {
    @Test
    fun readsUniqueGridCardsWithFirstPartyCovers() {
        val document = page(
            """
            <a class="card" href="/watch/999"><h3>Elsewhere</h3></a>
            <div class="grid">
                <a class="card" href="/watch/101"><img src="/sample/cover.jpg"><h3>Sample &amp; Clip</h3></a>
                <a class="card" href="/watch/101?ref=sample"><h3>Duplicate</h3></a>
                <a class="card" href="/watch/202"><img src="https://example.test/cover.jpg"><h3>Another clip</h3></a>
                <a class="card" href="https://example.test/watch/303"><h3>Off-site card</h3></a>
                <a class="card" href="/watch/404"><img src="/sample/untitled.jpg"></a>
            </div>
            """.trimIndent(),
        )

        val cards = CospieParser.cards(document)

        assertEquals(listOf("101", "202"), cards.map { it.id })
        assertEquals(SiteId.COSPIE, cards.first().siteId)
        assertEquals(MediaKind.VIDEO, cards.first().kind)
        assertEquals("Sample & Clip", cards.first().title)
        assertEquals(DETAIL, cards.first().url)
        assertEquals("$SITE/sample/cover.jpg", cards.first().coverUrl)
        assertEquals("", cards.last().coverUrl)
    }

    @Test
    fun findsOnlyTheNextRootPageForTheSameSearchAndSort() {
        assertEquals(2, CospieParser.nextPage(page("<a href='/?page=2&amp;q=&amp;sort='>Next</a>")))

        val searchUrl = "$SITE/?page=2&q=Sample+%2B+Clip"
        val otherLinks = """
            <a href="/?page=1&amp;q=Sample+%2B+Clip">Previous</a>
            <a href="/?page=4&amp;q=Sample+%2B+Clip">Later</a>
            <a href="/?page=3&amp;q=Other&amp;sort=">Different search</a>
            <a href="/?page=3&amp;q=Sample+%2B+Clip&amp;sort=other">Different sort</a>
            <a href="/?page=3&amp;page=4&amp;q=Sample+%2B+Clip">Ambiguous page</a>
            <a href="/watch/101?page=3&amp;q=Sample+%2B+Clip">Watch</a>
            <a href="https://example.test/?page=3&amp;q=Sample+%2B+Clip">Off-site next</a>
        """.trimIndent()
        val nextLink = "<a href='/?page=3&amp;q=Sample%20%2B%20Clip&amp;sort='>Next</a>"

        assertNull(CospieParser.nextPage(page(otherLinks, searchUrl)))
        assertEquals(3, CospieParser.nextPage(page(otherLinks + nextLink, searchUrl)))
    }

    @Test
    fun acceptsOnlyExactHttpsSiteAndPositiveWatchPaths() {
        assertEquals(HOST, CospieParser.HOST)
        assertEquals(SITE, CospieParser.BASE_URL)
        assertEquals(
            ResolvedLink.Video(SiteId.COSPIE, "101", DETAIL),
            CospieParser.videoLink("https://$HOST:443/watch/101?ref=sample#player"),
        )
        assertEquals("q=Sample", CospieParser.siteUri("$SITE/?q=Sample")?.rawQuery)

        val foreign = listOf(
            "http://$HOST/watch/101",
            "https://$HOST:8443/watch/101",
            "https://user@$HOST/watch/101",
            "https://@$HOST/watch/101",
            "https://www.$HOST/watch/101",
            "https://$HOST.example.test/watch/101",
            "https://$HOST./watch/101",
        )
        for (url in foreign) {
            assertNull(url, CospieParser.siteUri(url))
            assertNull(url, CospieParser.videoLink(url))
        }
        for (path in listOf("/", "/watch/0", "/watch/-1", "/watch/%31", "/watch/101/extra", "/s/101.mp4")) {
            assertNull(path, CospieParser.videoLink(SITE + path))
        }
    }

    @Test
    fun keepsTheMatchingMp4AndItsOpaqueQuery() {
        val document = page(
            """
            <title>Sample &amp; Clip</title>
            <iframe src="https://example.test/ad"></iframe>
            <video src="/s/101.mp4?fixture=uncontrolled"></video>
            <video controls src="https://example.test/s/101.mp4?fixture=foreign"></video>
            <video controls src="/s/202.mp4?fixture=other"></video>
            <video controls src="/s/101.mp4?fixture=a%2Fb%2b+z&amp;part=1&amp;part=2&amp;empty="></video>
            """.trimIndent(),
            DETAIL,
        )

        val detail = CospieParser.detail(document, requireNotNull(CospieParser.videoLink(DETAIL)))
        val stream = detail.streams.single()

        assertEquals(DETAIL, detail.item.url)
        assertEquals("Sample & Clip", detail.item.title)
        assertNull(detail.item.durationSeconds)
        assertEquals("$SITE/s/101.mp4?fixture=a%2Fb%2b+z&part=1&part=2&empty=", stream.url)
        assertEquals("video/mp4", stream.mimeTypeHint)
        assertFalse(stream.isHls)
    }

    @Test
    fun detailBindsMetadataToTheCurrentPlayerAndRelatedCardsToTheSite() {
        val document = page(
            """
            <video controls src="/s/101.mp4" poster="https://example.test/banner.jpg"></video>
            <script type="application/ld+json">{"@type":"VideoObject","url":"/watch/202","name":"Other"}</script>
            <script type="application/ld+json">
              {"@type":"VideoObject","url":"/watch/101","name":"Current","description":"Summary",
              "duration":"PT2M3S","thumbnailUrl":"/thumb.jpg","interactionCount":123}
            </script>
            <div class="grid">
              <a class="card" href="/watch/101"><h3>Current</h3></a>
              <a class="card" href="/watch/202"><h3>Related</h3></a>
              <a class="card" href="/watch/202"><h3>Duplicate</h3></a>
              <a class="card" href="https://example.test/watch/303"><h3>External</h3></a>
            </div>
            """,
            DETAIL,
        )
        val detail = CospieParser.detail(document, requireNotNull(CospieParser.videoLink(DETAIL)))
        assertEquals("Current", detail.item.title)
        assertEquals("Summary", detail.description)
        assertEquals("$SITE/thumb.jpg", detail.item.coverUrl)
        assertEquals(123, detail.item.durationSeconds)
        assertEquals(123L, detail.item.views)
        assertEquals("$SITE/watch/202", detail.related.single().url)
    }

    @Test
    fun rejectsUnscopedOrMismatchedPlayback() {
        val link = requireNotNull(CospieParser.videoLink(DETAIL))
        val invalid = listOf(
            "https://example.test/s/101.mp4",
            "http://$HOST/s/101.mp4",
            "https://user@$HOST/s/101.mp4",
            "https://$HOST:8443/s/101.mp4",
            "/s/202.mp4",
            "/other/101.mp4",
            "/s/101.m3u8",
            "/s/%31%30%31.mp4",
        )
        for (source in invalid) {
            val document = page("<video controls src='$source'></video>", DETAIL)
            assertThrows(source, SiteException.ParseError::class.java) { CospieParser.detail(document, link) }
        }

        val player = "<video controls src='/s/101.mp4'></video>"
        for (location in listOf("$SITE/watch/202", "https://example.test/watch/101")) {
            val document = page(player, location)
            assertThrows(location, SiteException.ParseError::class.java) { CospieParser.detail(document, link) }
        }
        val iframe = page("<iframe src='/s/101.mp4'></iframe>", DETAIL)
        assertThrows(SiteException.ParseError::class.java) { CospieParser.detail(iframe, link) }
    }

    @Test
    fun requiresTheOfficialGateLinkAndVisibleGateCopy() {
        assertTrue(CospieParser.isAgeGate(page("<a href='/age?next=/'>我已满&nbsp;18 岁，进入</a>")))
        assertTrue(CospieParser.isAgeGate(page("<h1>成人内容提示</h1><a href='/age?next=%2F'>进入</a>")))

        val unrelated = listOf(
            "<a href='https://example.test/age?next=/'>我已满 18 岁，进入</a>",
            "<a href='/age?next=/watch/101'>我已满 18 岁，进入</a>",
            "<a href='/age?next=/&amp;next=/watch/101'>我已满 18 岁，进入</a>",
            "<a href='/age?next=/'>Help</a>",
            "<a href='/age?next=/'>Help</a><script>var heading = '成人内容提示'</script>",
            "<div hidden><a href='/age?next=/'>我已满 18 岁，进入</a></div>",
        )
        for (html in unrelated) {
            assertFalse(html, CospieParser.isAgeGate(page(html)))
        }
    }

    @Test
    fun ageGateMatchesOnlyTheCurrentSearchOrWatchTarget() {
        fun matches(next: String, path: String = "/?q=test") = CospieParser.isAgeGate(
            page("<h1>成人内容提示</h1><a href='/age?next=$next'>进入</a>", SITE + path),
        )
        assertTrue(matches("/?q=test"))
        assertTrue(matches("%2F%3Fq%3Dtest"))
        assertTrue(matches("/?q=%E7%8C%AB", "/?q=%E7%8C%AB"))
        assertTrue(matches("/watch/123", "/watch/123"))
        assertFalse(matches("/?q=other"))
        assertFalse(matches("/?q=test&amp;next=/"))
        assertFalse(matches("//example.test/"))
        assertFalse(matches("/watch/123", "/watch/124"))
    }

    private fun page(html: String, url: String = "$SITE/") = Jsoup.parse(html, url)

    private companion object {
        const val HOST = "cospie.xyz"
        const val SITE = "https://$HOST"
        const val DETAIL = "$SITE/watch/101"
    }
}
