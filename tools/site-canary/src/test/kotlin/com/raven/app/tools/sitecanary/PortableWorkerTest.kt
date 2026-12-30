package com.raven.app.tools.sitecanary

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.WorkerInterpreter
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AccountReadMenu
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteWire
import com.raven.app.core.sitespi.SiteWireOutcome
import com.raven.app.core.sitespi.WorkerSession
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import kotlinx.serialization.json.Json
import org.junit.BeforeClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

/** Runs in its own JVM. Neither the catalog fallback nor the desktop JNI may rescue a bad package. */
class PortableWorkerTest {
    companion object {
        @BeforeClass @JvmStatic
        fun bindPortableParser() {
            assertFalse(RustParsers.available)
            val bytes = File(checkNotNull(System.getProperty("raven.workerModule"))).readBytes()
            assertThrows(IllegalStateException::class.java) { WorkerInterpreter.open(bytes.copyOf(7)) }
            RustParsers.bindWorkerParser(WorkerInterpreter.open(bytes))
            assertThrows(IllegalStateException::class.java) { WorkerInterpreter.open(bytes) }
        }
    }

    private val plugins by lazy {
        productionPlugins(object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse = error("Unexpected network request")
        }).associateBy { it.id }
    }

    private fun invoke(plugin: SitePlugin, operation: String, payload: String, vararg replies: SiteHttpResponse): String {
        val input = ByteArrayOutputStream()
        val writer = DataOutputStream(input)
        writer.writeUTF(plugin.javaClass.name)
        writer.writeUTF(plugin.id.value)
        val empty = DataInputStream(byteArrayOf().inputStream())
        val wire = SiteWire(empty, writer)
        wire.start(operation, payload, WorkerSession())
        replies.forEach { wire.respond(it) }
        val output = ByteArrayOutputStream()
        SiteWorker.run(DataInputStream(input.toByteArray().inputStream()), DataOutputStream(output))
        val reader = DataInputStream(output.toByteArray().inputStream())
        val result = SiteWire(reader, writer)
        repeat(replies.size) {
            assertEquals("http", reader.readUTF())
            val request = result.request()
            assertEquals(plugin.id, request.siteId)
            assertEquals(replies[it].finalUrl, request.url)
        }
        assertEquals(plugin.id.value, SiteWireOutcome.RESULT, reader.readUTF())
        val body = result.readBytes(SiteWire.MAX_RESULT).decodeToString()
        assertEquals(0, reader.available())
        return body
    }

    @Test fun everyLiveEntryOpensAndDescribesItselfWithoutJni() {
        assertEquals(SiteId.ALL_LIVE.toSet(), plugins.keys)
        for (plugin in plugins.values) {
            val reply = invoke(plugin, "inspect", "")
            assertEquals(plugin.descriptor, Json.decodeFromString<SiteDescriptor>(reply))
        }
    }

    @Test fun accountMenusExposeOnlyFiltersAndLabelsWithoutNetworkOrCredentials() {
        val plugin = plugins.getValue(SiteId.ASMR100)
        val reply = invoke(plugin, "inspect", "account-menu-v1")
        assertEquals("account-menu-v1", reply.substringBefore('\n'))
        val menu = Json.decodeFromString<AccountReadMenu>(reply.substringAfter('\n'))
        assertEquals(requireNotNull(plugin.accountReads).defaults, menu)
        assertEquals("all", menu.folderFilter)
        assertEquals(null, menu.lists.single { it.id == "favourites" }.filter)
        assertEquals("account-menu-v1\nnull", invoke(plugins.getValue(SiteId.JAVMENU), "inspect", "account-menu-v1"))
    }

    @Test fun directoryCarriesTheWorkerResolvedDestination() {
        val plugin = plugins.getValue(SiteId.JAVMENU)
        val request = FeedRequest(plugin.id, section = "actors_censored")
        val body = """<div class="page-content"><div class="card">
            <a href="/actor/AbCd"><img data-src="https://c0.jdbstatic.com/sample.jpg"></a>
            <h4 class="series-card-text">River</h4></div></div>"""
        val result = invoke(plugin, "directory", Json.encodeToString(request),
            SiteHttpResponse(200, "https://javmenu.com/rank/censored/actress", body = body.encodeToByteArray()))
        val entry = Json.decodeFromString<List<DirectoryEntry>>(result).single()
        val destination = requireNotNull(entry.feedRequest)
        assertEquals(plugin.id, destination.siteId)
        assertEquals("AbCd", entry.id)
        assertEquals("https://javmenu.com/actor/AbCd", entry.url)
    }

    @Test fun hohojLazyThumbnailUsesTheExistingWorkerWire() {
        val plugin = plugins.getValue(SiteId.HOHOJ)
        val body = """<div class="video-item"><a href="/video?id=101">
            <img src="data:image/gif,x" data-src="https://other.invalid/cover.jpg" data-original="//cdn-1.ggjav.com/101.webp">
            <span class="video-item-title">Clip</span></a></div>
            <div class="video-item"><a href="/video?id=102">
            <img src="//cdn-1.ggjav.com/102.webp"><img data-src="https://other.invalid/icon.jpg">
            <span class="video-item-title">Fallback</span></a></div>"""
        val request = FeedRequest(plugin.id, section = "home")
        val reply = invoke(plugin, "feed", Json.encodeToString(request),
            SiteHttpResponse(200, "https://hohoj.tv/", body = body.encodeToByteArray()))
        val items = Json.decodeFromString<FeedPage>(reply).items
        assertEquals(listOf("101", "102"), items.map { it.id })
        assertEquals(listOf("https://cdn-1.ggjav.com/101.webp", "https://cdn-1.ggjav.com/102.webp"), items.map { it.coverUrl })
    }

    @Test fun updatedMissavMarkupWorksOnTheExistingWire() {
        val plugin = plugins.getValue(SiteId.MISSAV)
        val body = """<div class="missav_media-thumbnail missav_media-group">
            <a href="/ab-112"><img alt="Demo" src="/cover.jpg"></a>
            <span class="missav_media-absolute">01:02:03</span>
            <div class="missav_media-truncate"><a href="/ab-112">Full title</a></div>
            </div><a href="?page=2">2</a>"""
        val request = FeedRequest(plugin.id, section = "new")
        val reply = invoke(plugin, "feed", Json.encodeToString(request),
            SiteHttpResponse(200, "https://missav.ws/new", body = body.encodeToByteArray()))
        val page = Json.decodeFromString<FeedPage>(reply)
        assertEquals("Full title", page.items.single().title)
        assertEquals(3723, page.items.single().durationSeconds)
        assertEquals(2, page.nextPage)
    }
}
