package com.raven.app.tools.sitecanary

import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SeriesSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteWire
import com.raven.app.core.sitespi.SiteWireOutcome
import com.raven.app.core.sitespi.WorkerSession
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val frameSite = SiteId("mangacopy")

/** Advertises an incomplete catalogue for both a series and a gallery request. */
private class TruncatedCataloguePlugin(@Suppress("UNUSED_PARAMETER") http: HttpClientAdapter) : SitePlugin {
    override val descriptor = SiteDescriptor(frameSite, "Frame", primaryKind = MediaKind.SERIAL_COMIC, defaultHost = "mangacopy.example")
    override val seriesSource = object : SeriesSource {
        override suspend fun loadChapters(seriesId: String): List<MediaItem> =
            throw SiteException.TruncatedCatalog("章节目录未能完整加载", siteId = frameSite)
    }
    override val gallerySource = object : GallerySource {
        override suspend fun loadGalleryDetail(url: String): GalleryDetail =
            throw SiteException.TruncatedCatalog("图集页不完整", siteId = frameSite)
        override suspend fun loadGalleryPage(detail: GalleryDetail, pageIndex: Int, forceReload: Boolean): GalleryPage =
            throw SiteException.NotFound("本用例不加载图页", siteId = frameSite)
        override suspend fun resolvePageImage(pageUrl: String, preferOriginal: Boolean, forceReload: Boolean): GalleryPage =
            throw SiteException.NotFound("本用例不解析图页", siteId = frameSite)
    }
}

/** Answers a series check with an empty but complete-looking catalogue. */
private class HealthySeriesPlugin(@Suppress("UNUSED_PARAMETER") http: HttpClientAdapter) : SitePlugin {
    override val descriptor = SiteDescriptor(frameSite, "Frame", primaryKind = MediaKind.SERIAL_COMIC, defaultHost = "mangacopy.example")
    override val seriesSource = object : SeriesSource {
        override suspend fun loadChapters(seriesId: String): List<MediaItem> = emptyList()
    }
}

/**
 * Drives the real [SiteWorker.run] entry point and reads the frames it writes, so the "truncated"
 * meaning is proven where it is produced and where the host consumes it — not on a hand-written
 * UTF round trip.
 */
class SiteWorkerOutcomeFrameTest {
    /** Runs the worker exactly as the isolated process does and returns its first frame kind. */
    private fun frameOf(plugin: Class<out SitePlugin>, operation: String, payload: String = "work"): String {
        val request = ByteArrayOutputStream()
        val out = DataOutputStream(request)
        out.writeUTF(plugin.name)
        out.writeUTF(frameSite.value)
        SiteWire(DataInputStream(ByteArrayInputStream(ByteArray(0))), out)
            .start(operation, payload, WorkerSession())
        val reply = ByteArrayOutputStream()
        SiteWorker.run(DataInputStream(ByteArrayInputStream(request.toByteArray())), DataOutputStream(reply))
        return DataInputStream(ByteArrayInputStream(reply.toByteArray())).readUTF()
    }

    @Test
    fun `only the series operation carries the truncated meaning`() {
        val seriesFrame = frameOf(TruncatedCataloguePlugin::class.java, SiteWireOutcome.SERIES_OPERATION)
        val galleryFrame = frameOf(
            TruncatedCataloguePlugin::class.java,
            "gallery",
            "https://mangacopy.example/comic/work",
        )

        assertEquals(SiteWireOutcome.TRUNCATED, seriesFrame)
        assertEquals(SiteWireOutcome.FAILED, galleryFrame)
        assertEquals(
            SiteException.TruncatedCatalog::class,
            SiteWireOutcome.errorFor(seriesFrame, frameSite, SiteWireOutcome.SERIES_OPERATION)?.let { it::class },
        )
        assertNull(
            "a gallery frame never becomes a catalogue verdict",
            SiteWireOutcome.errorFor(galleryFrame, frameSite, "gallery"),
        )
        assertTrue(SiteWireOutcome.isFailure(galleryFrame, "gallery"))
    }

    @Test
    fun `a successful series check still answers with a result frame`() {
        val frame = frameOf(HealthySeriesPlugin::class.java, SiteWireOutcome.SERIES_OPERATION)
        assertEquals(SiteWireOutcome.RESULT, frame)
        assertNull(SiteWireOutcome.errorFor(frame, frameSite, SiteWireOutcome.SERIES_OPERATION))
        assertFalse(SiteWireOutcome.isFailure(frame, SiteWireOutcome.SERIES_OPERATION))
    }
}
