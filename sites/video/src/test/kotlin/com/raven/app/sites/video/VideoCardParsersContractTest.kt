package com.raven.app.sites.video

import com.raven.app.core.model.SiteId
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * Contract coverage for the card parsers migrated onto the shared `VideoCardFields` helpers:
 * title fallback, thumbnail rejection, id canonicalization and mapped counts must stay identical.
 */
class VideoCardParsersContractTest {

    @Test
    fun `jable card uses title anchor, skips template thumbnails and maps stats`() {
        val doc = Jsoup.parse(
            """
            <div class="video-img-box">
              <h6 class="title"><a href="/vodplay/12345-1-1/"> Jable 标题 </a></h6>
              <img data-src="/template/placeholder.jpg" src="https://cdn.jable.test/cover.jpg" alt="alt">
              <p class="sub-title"><span>1.2k</span><span>2025-01-02</span></p>
              <span class="label">12:34</span>
              <div data-preview="https://cdn.jable.test/preview.mp4"></div>
            </div>
            """.trimIndent(),
        )
        val item = JableSitePlugin.parseCards(doc).single()
        assertEquals(SiteId.JABLE, item.siteId)
        assertEquals("12345", item.id)
        assertEquals("Jable 标题", item.title)
        assertEquals("https://cdn.jable.test/cover.jpg", item.coverUrl)
        assertEquals(754, item.durationSeconds)
        assertEquals(1_200L, item.views)
        assertEquals("2025-01-02", item.dateLabel)
        assertEquals("https://cdn.jable.test/preview.mp4", item.previewUrl)
    }

    @Test
    fun `missav card keeps canonical url, cleans title and ignores data uri thumbnails`() {
        val doc = Jsoup.parse(
            """
            <div class="thumbnail group">
              <div class="truncate"><a href="https://missav.ws/midv-555"> Missav 标题 </a></div>
              <img data-src="data:image/gif;base64,R0lGOD" src="https://cdn.missav.test/cover.jpg" alt="alt">
              <span class="absolute">01:02:03</span>
            </div>
            """.trimIndent(),
        )
        val item = MissavSitePlugin.parseCards(doc).single()
        assertEquals(SiteId.MISSAV, item.siteId)
        assertEquals("midv-555", item.id)
        assertEquals("https://missav.ws/midv-555", item.url)
        assertEquals("Missav 标题", item.title)
        assertEquals("https://cdn.missav.test/cover.jpg", item.coverUrl)
        assertEquals(3723, item.durationSeconds)
    }

    @Test
    fun `rouvideo card parses anchor labels and date without cross-contaminating stats`() {
        val doc = Jsoup.parse(
            """
            <a href="/v/abcdefghijklmnop1234">
              <img src="https://cdn.rou.test/cover.jpg" alt="alt">
              <h3> Rou 标题 </h3>
              <span>12:34</span>
              <span>3.4k 次觀看</span>
              <span>2025-02-03</span>
            </a>
            """.trimIndent(),
        )
        val item = RouvideoSitePlugin.parseCards(doc).single()
        assertEquals(SiteId.ROUVIDEO, item.siteId)
        assertEquals("abcdefghijklmnop1234", item.id)
        assertEquals("Rou 标题", item.title)
        assertEquals(754, item.durationSeconds)
        assertEquals(3_400L, item.views)
        assertEquals("2025-02-03", item.dateLabel)
        assertNotNull(item.coverAspectRatio)
    }

    @Test
    fun `hohoj card parses title, allowlisted cover and rating`() {
        val doc = Jsoup.parse(
            """
            <div class="video-item">
              <a href="/video?id=98765">
                <div class="video-item-title"> Hohoj 标题 </div>
                <img src="https://cdn-1.ggjav.com/cover.jpg">
                <div class="video-item-rating">4.5</div>
              </a>
            </div>
            """.trimIndent(),
        )
        val item = HohojParser.parseCards(doc).single()
        assertEquals(SiteId.HOHOJ, item.siteId)
        assertEquals("98765", item.id)
        assertEquals("Hohoj 标题", item.title)
        assertEquals("https://cdn-1.ggjav.com/cover.jpg", item.coverUrl)
        assertEquals(4.5f, item.rating)
    }
}
