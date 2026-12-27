package com.raven.app.tools.sitecanary

import com.raven.app.core.common.SearchQueryRewriter
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.CatalogSite
import com.raven.app.core.sitespi.CommentCommand
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.core.sitespi.SiteWire
import com.raven.app.core.sitespi.SiteWireOutcome
import com.raven.app.core.sitespi.WorkCommentRequest
import com.raven.app.core.sitespi.WorkDeclaration
import java.io.DataInputStream
import java.io.DataOutputStream
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json

internal fun openSite(
    name: String,
    http: HttpClientAdapter,
    sessions: SiteSessionStore = InMemorySiteSessionStore(),
): SitePlugin {
    val type = Class.forName(name).asSubclass(SitePlugin::class.java)
    val transport = HttpClientAdapter::class.java
    val session = SiteSessionStore::class.java
    val withSession = type.constructors.firstOrNull { it.parameterTypes.contentEquals(arrayOf(transport, session)) }
    return if (withSession != null) withSession.newInstance(http, sessions) as SitePlugin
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
        val payload = wire.payload()
        val session = wire.session()
        val sessions = InMemorySiteSessionStore()
        val lock = Mutex()
        val transport = object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse = lock.withLock {
                require(request.siteId == null || request.siteId?.value == site)
                wire.execute(request)
            }
        }
        val plugin = openSite(name, transport, sessions)
        require(plugin.id.value == site)
        session.tokenHandle?.let { sessions.saveBearerToken(plugin.id, it) }
        val result = try {
            runBlocking {
                if (operation == "login") login(plugin, payload, sessions)
                else operations.getValue(operation)(plugin, payload)
            }
        } catch (error: SiteException) {
            // Only a series-catalogue check can mean "truncated"; every other operation keeps the old
            // failure meaning so its caller still owns the fallback decision.
            output.writeUTF(SiteWireOutcome.kindOf(error, operation))
            output.flush()
            return
        }
        output.writeUTF(SiteWireOutcome.RESULT)
        wire.writeBytes(result.encodeToByteArray(), SiteWire.MAX_RESULT)
        output.flush()
    }

    private suspend fun login(plugin: SitePlugin, payload: String, sessions: InMemorySiteSessionStore): String {
        require(plugin.id.isLive)
        val input = Json.decodeFromString<Map<String, String>>(payload)
        val username = input.getValue("username")
        val password = input.getValue("password")
        plugin.authProvider.credentialCandidate(username, password)?.let { return Json.encodeToString(it) }
        val state = plugin.authProvider.loginWithCredentials(username, password)
        require(state.isAuthenticated)
        return Json.encodeToString(sessions.loginResult(plugin.id))
    }

    private fun SitePlugin.request(payload: String): FeedRequest =
        Json.decodeFromString<FeedRequest>(payload).also { require(it.siteId == id) }

    private inline fun <reified T> operation(
        crossinline parse: suspend SitePlugin.(String) -> T,
    ): suspend (SitePlugin, String) -> String = { plugin, input -> Json.encodeToString(plugin.parse(input)) }

    private suspend fun SitePlugin.inspect(payload: String, signed: Boolean): String {
        if (signed) CatalogSite.withSignedOrigins(descriptor).verifyImplementation(this)
        else if (!id.isKnown) CatalogSite(descriptor).verifyImplementation(this)
        if (!signed && payload == "account-menu-v1") {
            return "account-menu-v1\n" + Json.encodeToString(accountReads?.defaults)
        }
        if (payload == "channels-v1") {
            val module = Class.forName("com.raven.app.tools.sitecanary.SiteModule")
            return "channels-v1\n" + (module.getMethod("channels").invoke(null) as String)
        }
        val legacy = payload == WorkDeclaration.LEGACY_INSPECT
        val extended = payload == WorkDeclaration.INSPECT
        if (!legacy && !extended && payload != WorkDeclaration.INSPECT_V2) return Json.encodeToString(descriptor)
        return Json.encodeToString(workFeatures().declaration(id, legacy, extended))
    }

    private val operations: Map<String, suspend (SitePlugin, String) -> String> = mapOf(
        "inspect" to { plugin, payload -> plugin.inspect(payload, signed = false) },
        "inspect-public" to { plugin, payload -> plugin.inspect(payload, signed = true) },
        WorkDeclaration.INTERACT to operation {
            val command = Json.decodeFromString<CommentCommand>(it)
            requireNotNull(workFeatures().interactions).submit(command)
            true
        },
        WorkDeclaration.COMMENTS to operation {
            val request = Json.decodeFromString<WorkCommentRequest>(it)
            val features = workFeatures()
            val source = if (request.chapter) features.chapterComments else features.comments
            val page = request.replyId?.let { parent ->
                requireNotNull(features.interactions?.replies).loadReplies(request.url, parent, request.offset)
            } ?: requireNotNull(source).loadComments(request.url, request.offset)
            if (request.includeTargets) page else page.copy(targets = null)
        },
        "home" to operation { requireNotNull(feedSource).loadHome(request(it).language) },
        "feed" to operation { requireNotNull(feedSource).loadFeed(request(it)) },
        "search" to operation { requireNotNull(searchSource).search(request(it)) },
        // Layer-1 fuzzy sampling: exact search first, then one rewritten candidate (same budget as the app).
        "search-fuzzy" to operation {
            val request = request(it)
            val source = requireNotNull(searchSource)
            val profile = source.searchQueryProfile
            val exact = source.search(request)
            if (!profile.enabled || exact.items.isNotEmpty()) return@operation exact
            val candidate = SearchQueryRewriter.candidates(request, profile, TagDictionary.default).firstOrNull()
                ?: return@operation exact
            source.search(candidate.request)
        },
        "directory" to operation {
            val query = request(it)
            requireNotNull(directorySource).loadDirectory(requireNotNull(query.section), query.page, query.query).map { entry ->
                val feed = linkResolver?.let { resolver ->
                    if (resolver.canHandle(entry.url)) resolver.resolve(entry.url) as? ResolvedLink.Feed else null
                }
                entry.copy(feedRequest = feed?.request?.takeIf { it.siteId == id })
            }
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
