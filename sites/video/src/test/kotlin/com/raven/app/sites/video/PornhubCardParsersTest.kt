package com.raven.app.sites.video

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PornhubCardParsersTest {
    @Test
    fun parsesDesktopCardsWithFallbackTitleThumbAuthorAndPreview() {
        val doc = Jsoup.parse(
            """
            <div id="videoSearchResult">
              <li class="pcVideoListItem" data-video-vkey="ph12345678">
                <a href="/view_video.php?viewkey=ph12345678" title="Fallback Title"></a>
                <img src="data:image/gif;base64,AAAA" data-image="https://cdn.example/thumb.jpg" data-mediabook="https://cdn.example/p.webm" />
                <var class="duration">12:34</var>
                <span class="views"><var>1.2M</var></span>
                <div class="rating-container"><div class="value">92%</div></div>
                <var class="added">2026-01-02</var>
                <div class="usernameWrap"><a href="/model/alice-one">Alice One</a></div>
              </li>
              <li class="pcVideoListItem" data-video-vkey="">
                <span class="title"><a href="/view_video.php?viewkey=ph87654321">Href Key Title</a></span>
                <img data-thumb_url="/relative/t.jpg" />
                <div class="videoUploaderBlock"><a href="/other/path">Uploader</a></div>
              </li>
              <li class="pcVideoListItem" data-video-vkey="ignoredkey"></li>
            </div>
            """.trimIndent(),
        )
        val cards = PornhubCardParsers.parseCards(doc)
        assertEquals(2, cards.size)

        val first = cards[0]
        assertEquals("ph12345678", first.id)
        assertEquals("Fallback Title", first.title)
        assertEquals("https://cdn.example/thumb.jpg", first.coverUrl)
        assertEquals("https://cdn.example/p.webm", first.previewUrl)
        assertEquals(754, first.durationSeconds)
        assertEquals(1_200_000L, first.views)
        assertNotNull(first.rating)
        assertEquals("alice-one", first.author?.id)
        assertTrue(first.author?.url?.endsWith("/model/alice-one") == true)

        val second = cards[1]
        assertEquals("ph87654321", second.id)
        assertEquals("Href Key Title", second.title)
        assertEquals("https://www.pornhub.com/relative/t.jpg", second.coverUrl)
        assertEquals("uploader", second.author?.id)
    }

    @Test
    fun parsesMobileCardsWhenDesktopItemsAreAbsent() {
        val doc = Jsoup.parse(
            """
            <ul class="searchResults">
              <li data-video-vkey="phabcdef12">
                <div class="title"><a href="/view_video.php?viewkey=phabcdef12">Mobile Video</a></div>
                <img data-poster="https://cdn.example/m.jpg" />
                <div class="duration"><span class="time">05:00</span></div>
                <div class="views">45K views</div>
                <div class="rating-container"><div class="value">85%</div></div>
                <span class="uploadDate">2026-02-01</span>
                <div data-webm="https://cdn.example/m.webm"></div>
                <div class="usernameWrap"><a href="/pornstar/bob">Bob</a></div>
              </li>
              <li data-video-vkey="short">
                <span class="title"><a href="/view_video.php?viewkey=short">Invalid Key</a></span>
              </li>
            </ul>
            """.trimIndent(),
        )
        val cards = PornhubCardParsers.parseCards(doc)
        assertEquals(1, cards.size)
        val card = cards.single()
        assertEquals("phabcdef12", card.id)
        assertEquals("Mobile Video", card.title)
        assertEquals(300, card.durationSeconds)
        assertEquals(45_000L, card.views)
        assertEquals("https://cdn.example/m.webm", card.previewUrl)
        assertEquals("bob", card.author?.id)
    }
}
