package com.raven.app.core.media.download.file

import com.raven.app.core.media.playback.MediaTransportDataSourceFactory
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.NativePublicRead
import com.raven.app.core.network.SiteRequestTag
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteRequestKind
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioFileDownloadSourceStreamingTest {
    private val sampleUrl = "https://cdn.example.test/track.mp3"

    @Test
    fun `media transport attaches unbounded native read tag for anonymous live media`() {
        val req = MediaTransportDataSourceFactory.tagMediaRequest(
            request = Request.Builder().url(sampleUrl).build(),
            resolvedSiteId = SiteId.ASMR100,
            isCast = false,
            signedOriginCheck = { false },
        )
        val tag = requireNotNull(req.tag(SiteRequestTag::class.java))
        assertEquals(SiteId.ASMR100, tag.siteId)
        assertEquals(SiteRequestKind.MEDIA, tag.siteRequest?.kind)
        assertEquals(RequestSessionScope.SITE, tag.siteRequest?.sessionScope)
        assertEquals(0, req.tag(NativePublicRead::class.java)?.limit)
    }

    @Test
    fun `cast transport never attaches native read tag`() {
        val req = MediaTransportDataSourceFactory.tagMediaRequest(
            request = Request.Builder().url(sampleUrl).build(),
            resolvedSiteId = SiteId.ASMR100,
            isCast = true,
            signedOriginCheck = { false },
        )
        assertEquals(RequestSessionScope.ISOLATED, req.tag(SiteRequestTag::class.java)?.siteRequest?.sessionScope)
        assertNull(req.tag(NativePublicRead::class.java))
    }

    @Test
    fun `signed origin media never attaches native read tag`() {
        val req = MediaTransportDataSourceFactory.tagMediaRequest(
            request = Request.Builder().url(sampleUrl).build(),
            resolvedSiteId = SiteId.ASMR100,
            isCast = false,
            signedOriginCheck = { true },
        )
        assertNull(req.tag(NativePublicRead::class.java))
    }
}
