package com.raven.app.sites.video

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoListingFieldsTest {
    @Test fun labelsRespectExplicitMetadataAndPreserveBadges() {
        val card = Jsoup.parse("""<article><h3>2026</h3><span data-quality="1080p"></span>
            <meta itemprop="duration" content="PT1M3S"></article>""")
        assertEquals(63, card.listingDuration())
        val fields = card.videoLabels { putVideoBadge("字幕") }
        assertEquals("1080p", fields["filter.标注画质"])
        assertEquals("字幕", fields["filter.标记"])
        assertEquals("字幕", fields["badge"])
    }

    @Test fun titlesAndUnrecognizedLabelsDoNotCreateMetadata() {
        val card = Jsoup.parse("""<h3>4K 30:00</h3><span class="quality">自动</span>""")
        assertNull(card.listingDuration())
        assertTrue(card.videoLabels().isEmpty())
    }
}
