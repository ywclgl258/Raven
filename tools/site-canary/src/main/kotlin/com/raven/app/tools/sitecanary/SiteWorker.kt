package com.raven.app.tools.sitecanary

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.sitespi.CatalogSite
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.core.sitespi.SiteWire
import java.io.DataInputStream
import java.io.DataOutputStream
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json

internal fun openSite(name: String, http: HttpClientAdapter): SitePlugin {
    val type = Class.forName(name).asSubclass(SitePlugin::class.java)
    val transport = HttpClientAdapter::class.java
    val session = SiteSessionStore::class.java
    val withSession = type.constructors.firstOrNull { it.parameterTypes.contentEquals(arrayOf(transport, session)) }
    return if (withSession != null) withSession.newInstance(http, InMemorySiteSessionStore()) as SitePlugin
    else type.getConstructor(transport).newInstance(http)
}

/** Boot class loader boundary. No Android Context or application objects cross this interface. */
object SiteWorker {
    @JvmStatic
    fun run(input: DataInputStream, output: DataOutputStream) {
        val wire = SiteWire(input, output)
        val name = input.readUTF()
        val site = input.readUTF()
        val operation = input.readUTF()
        val payload = input.readUTF()
        val lock = Mutex()
        val transport = object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse = lock.withLock {
                require(request.method == SiteHttpMethod.GET && request.body == null && request.authEpoch == null)
                require(request.siteId == null || request.siteId?.value == site)
                wire.send(request.kind.name, request.url)
                SiteHttpResponse(200, request.url, body = wire.readBytes(SiteWire.MAX_BODY))
            }
        }
        val plugin = openSite(name, transport)
        require(plugin.id.value == site)
        val result = runBlocking { operations.getValue(operation)(plugin, payload) }
        output.writeUTF("result")
        wire.writeBytes(result.encodeToByteArray(), SiteWire.MAX_RESULT)
        output.flush()
    }

    private fun SitePlugin.request(payload: String): FeedRequest =
        Json.decodeFromString<FeedRequest>(payload).also { require(it.siteId == id) }

    private inline fun <reified T> operation(
        crossinline parse: suspend SitePlugin.(String) -> T,
    ): suspend (SitePlugin, String) -> String = { plugin, input -> Json.encodeToString(plugin.parse(input)) }

    private val operations = mapOf(
        "inspect" to operation {
            if (!id.isKnown) CatalogSite(descriptor).verifyImplementation(this)
            descriptor
        },
        "home" to operation { requireNotNull(feedSource).loadHome(request(it).language) },
        "feed" to operation { requireNotNull(feedSource).loadFeed(request(it)) },
        "search" to operation { requireNotNull(searchSource).search(request(it)) },
        "directory" to operation {
            val query = request(it)
            requireNotNull(directorySource).loadDirectory(requireNotNull(query.section), query.page, query.query)
        },
        "gallery" to operation { requireNotNull(gallerySource).loadGalleryDetail(it) },
        "image" to operation { requireNotNull(gallerySource).resolvePageImage(it) },
        "video" to operation { requireNotNull(videoSource).loadVideoDetail(it) },
        "series" to operation { requireNotNull(seriesSource).loadChapters(it) },
        "novel" to operation { requireNotNull(novelSource).loadNovelDetail(it) },
        "volume" to operation { requireNotNull(novelSource).loadVolumeChapters(it) },
        "chapter" to operation { requireNotNull(novelSource).loadChapterContent(it) },
    )
}
