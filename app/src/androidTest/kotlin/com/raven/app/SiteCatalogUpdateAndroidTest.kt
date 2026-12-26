package com.raven.app

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.HostPacer
import com.raven.app.core.security.SessionVault
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.feature.settings.SiteCatalogEndpoints
import com.raven.app.feature.settings.SiteCatalogSyncer
import com.raven.app.feature.settings.SiteCodeBundle
import java.io.File
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import com.raven.app.core.network.RavenHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

/** A locally signed update channel served from the device itself. */
private class DeviceChannel(
    val server: MockWebServer,
    val manifestKey: KeyPair,
    val codeKey: KeyPair,
    val packages: Map<String, ByteArray>,
) {
    var manifest: String = ""
    val corrupt: MutableSet<String> = mutableSetOf()

    fun publish(revision: Long, entries: String, schema: Int = 2) {
        manifest = "{\"schemaVersion\":$schema,\"revision\":$revision,\"workerSha256\":\"" +
            sha256(packages.getValue("worker.dex")) + "\",\"entries\":[$entries]}"
    }

    fun dispatcher(): Dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.path.orEmpty().substringBefore('?')
            if (path.endsWith("/index.json")) return MockResponse().setBody(manifest)
            if (path.contains("/signatures/")) {
                val key = if (path.endsWith(".code.sig")) codeKey else manifestKey
                val signature = Signature.getInstance("SHA256withRSA").run {
                    initSign(key.private)
                    update(manifest.encodeToByteArray())
                    sign()
                }
                return MockResponse().setBody(Buffer().write(signature))
            }
            if (path.contains("/packages/")) {
                val name = path.substringAfterLast('/')
                val digest = name.substringBeforeLast('.')
                // The channel addresses a package by its digest, not by its local file name.
                val bytes = packages.values.firstOrNull { sha256(it) == digest }
                    ?: return MockResponse().setResponseCode(404)
                val payload = if (digest in corrupt) bytes + "!".encodeToByteArray() else bytes
                return MockResponse().setBody(Buffer().write(payload))
            }
            return MockResponse().setResponseCode(404)
        }
    }

    companion object {
        fun sha256(bytes: ByteArray): String =
            java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { byte -> "%02x".format(byte) }
    }
}

/**
 * Device-side proof of the independent update channel: a locally signed channel serves the real
 * site DEX packages, the app switches to them without reinstalling the APK, a tampered package
 * changes nothing, and a package this host cannot run falls back to the last trusted resolution
 * across a restart.
 *
 * The channel lives on the device only and the signing keys belong to the test, so no production
 * directory and no released key is involved.
 */
@RunWith(AndroidJUnit4::class)
class SiteCatalogUpdateAndroidTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val client = RavenHttpClient()

    private fun packageDir(): File {
        val path = InstrumentationRegistry.getArguments().getString("ravenUpdatePackages")
        require(!path.isNullOrBlank()) { "Missing ravenUpdatePackages argument" }
        return File(path)
    }

    private fun keyPair(): KeyPair =
        KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    private fun entryClass(id: String): String = when (id) {
        "mangacopy" -> "com.raven.app.sites.comic.MangacopySitePlugin"
        "copynovel" -> "com.raven.app.sites.novel.CopynovelSitePlugin"
        else -> "com.raven.app.sites.video.HanimeSitePlugin"
    }

    @Test
    fun signedGalleryRulesLoadThroughTheBundledBridgeAndRestoreAtomically() = runBlocking {
        val koin = GlobalContext.get()
        val bootstrap = koin.get<SiteBootstrap>()
        kotlinx.coroutines.withTimeout(60_000) { bootstrap.awaitNavigation() }
        val base = koin.get<SiteRegistry>().builtIns
        val registry = SiteRegistry(base)
        val store = IsolatedTestPreferences()
        val jsonId = SiteId("jsonphoto")
        val wordpress = """{"engine":"wordpress-photo-v1","host":"everia.club","name":"Everia",
            "archive":"div.archive","item":"div.changed","link":"h3 a","thumb":"img",
            "container":"div.album","image":"figure img","contentPager":"div.chapters a"}""".encodeToByteArray()
        val json = """{"engine":"json-photo-v1","host":"photos.example","name":"Photos",
            "item":"data.posts","title":"label","link":"url","container":"album.images"}"""
        val next = json.replace("Photos", "Changed").encodeToByteArray()
        val folder = packageDir()
        val packages = mapOf(
            "worker.dex" to File(folder, "worker.dex").readBytes(),
            "everia" to wordpress, "json" to json.encodeToByteArray(), "next" to next,
        )
        val channel = DeviceChannel(MockWebServer(), keyPair(), keyPair(), packages)
        channel.server.dispatcher = channel.dispatcher()
        channel.server.start()
        try {
            fun sync(target: SiteRegistry) = SiteCatalogSyncer(
                client, HostPacer(delayFn = {}), store, target, { channel.manifestKey.public.encoded },
                loadRule = { _, _ -> error("Unexpected legacy rules") },
                endpoint = channel.server.url("/legacy/index.json").toString(),
                endpoints = SiteCatalogEndpoints(signed = channel.server.url("/v3/index.json").toString()),
                codeKey = { channel.codeKey.public.encoded },
                loadCode = { _, _ -> error("Disabled package loaded") },
                inspect = { _, _ -> error("Disabled package inspected") },
                loadRustRule = bootstrap::loadRustRule,
                hostVersion = BuildConfig.VERSION_CODE.toLong(),
            )
            val disabled = DeviceChannel.sha256(File(folder, "mangacopy.dex").readBytes())
            val wpHash = DeviceChannel.sha256(wordpress)
            fun publish(revision: Long, file: String) {
                val digest = DeviceChannel.sha256(packages.getValue(file))
                channel.publish(revision, """
                    {"id":"mangacopy","entry":"${entryClass("mangacopy")}","version":1,"status":"disabled","sha256":"$disabled"},
                    {"id":"${SiteId.EVERIA.value}","engine":"rust-rules","version":1,"status":"active","sha256":"$wpHash"},
                    {"id":"${jsonId.value}","engine":"rust-rules","version":$revision,"status":"active","sha256":"$digest"}
                """.trimIndent(), schema = 3)
            }
            fun verify(target: SiteRegistry) {
                val sources = target.catalog.value.sources
                assertEquals("rust-rules", sources[SiteId.EVERIA]?.engine)
                assertEquals(wpHash, sources[SiteId.EVERIA]?.digest)
                assertEquals("rust-rules", sources[jsonId]?.engine)
                assertEquals(1L, target.version(jsonId))
                assertEquals("Photos", target.get(jsonId)?.descriptor?.displayName)
                assertNotNull(target.get(jsonId)?.gallerySource)
                assertEquals(registry.builtIns.single { it.id == SiteId.EVERIA }.descriptor, target.get(SiteId.EVERIA)?.descriptor)
            }
            val syncer = sync(registry)
            publish(1, "json")
            syncer.refresh()
            verify(registry)
            val previous = registry.catalog.value
            channel.corrupt.add(DeviceChannel.sha256(next))
            publish(2, "next")
            try {
                syncer.refresh()
                throw AssertionError("Modified JSON package accepted")
            } catch (expected: IllegalArgumentException) {
                assertTrue(previous === registry.catalog.value)
            }
            val restarted = SiteRegistry(base)
            sync(restarted).restore()
            verify(restarted)
        } finally {
            channel.server.shutdown()
        }
    }

    @Test
    fun deviceSwitchesToTheUpdatedPackageAndRollsBack() = runBlocking {
        val koin = GlobalContext.get()
        val appRegistry = koin.get<SiteRegistry>()
        val started = kotlinx.coroutines.withTimeoutOrNull(60_000) {
            koin.get<SiteBootstrap>().awaitNavigation()
            true
        }
        assertTrue("the base package must finish loading", started == true)
        android.util.Log.i("RavenUpdate", "base package loaded")
        val basePlugins = appRegistry.builtIns
        assertTrue("The base package must provide the built-in sites", basePlugins.isNotEmpty())

        val files = packageDir()
        val packages = mutableMapOf<String, ByteArray>()
        for (name in listOf("worker.dex", "mangacopy.dex", "copynovel.dex", "hanime1.dex")) {
            val file = File(files, name)
            assertTrue("Missing package $name", file.isFile)
            packages[name] = file.readBytes()
        }

        val channel = DeviceChannel(
            MockWebServer(),
            keyPair(),
            keyPair(),
            packages,
        )
        channel.server.dispatcher = channel.dispatcher()
        channel.server.start()
        try {
            val entry = { id: String, version: Long, file: String, sha: String? ->
                "{\"id\":\"" + id + "\",\"status\":\"active\",\"version\":" + version +
                    ",\"entry\":\"" + entryClass(id) + "\",\"sha256\":\"" +
                    (sha ?: DeviceChannel.sha256(packages.getValue(file))) + "\"}"
            }
            val entries = { version: Long ->
                listOf(
                    entry("mangacopy", version, "mangacopy.dex", null),
                    entry("copynovel", version, "copynovel.dex", null),
                    entry("hanime1", version, "hanime1.dex", null),
                ).joinToString(",")
            }
            channel.publish(1, entries(99))

            // Each run starts from an empty channel state, so revisions begin at 1 again.
            val storeFile = context.noBackupFilesDir.resolve("site_catalog_device_test.preferences_pb")
            storeFile.delete()
            val store = PreferenceDataStoreFactory.create { storeFile }
            val registry = SiteRegistry(basePlugins)
            val http = koin.get<HttpClientAdapter>()
            val sessions = koin.get<SessionVault>()
            val runner = IsolatedSiteRunner(context, http, sessions)
            val baseIndex = context.assets.open("site-base-index.json").bufferedReader().use { it.readText() }

            fun codeLoader(original: SitePlugin, bundle: SiteCodeBundle): SitePlugin {
                val auth = original.authProvider
                val provider = if (original.id.isLive && auth.credentialEndpoints.isNotEmpty()) {
                    SiteWorkerAuth(original, sessions) { login ->
                        runner.call(original.descriptor, bundle, "login", login.payload, login)
                    }
                } else {
                    auth
                }
                val incompatible = AtomicBoolean(false)
                return PublicSitePlugin(
                    host = original,
                    needsHost = { incompatible.get() },
                    authProvider = provider,
                    onWorkerIncompatible = { incompatible.set(true) },
                ) { operation, payload ->
                    runner.call(original.descriptor, bundle, operation, payload, index = original.videoSource?.publicIndex)
                }
            }

            fun syncer(target: SiteRegistry) = SiteCatalogSyncer(
                client = client,
                pacer = HostPacer(delayFn = {}),
                store = store,
                registry = target,
                publicKey = { channel.manifestKey.public.encoded },
                loadRule = { _, _ -> error("Rules are not part of this channel") },
                endpoint = channel.server.url("/sites/index.json").toString(),
                codeKey = { channel.codeKey.public.encoded },
                loadCode = { original, bundle -> codeLoader(original, bundle) },
                inspect = { descriptor, bundle ->
                    Json.decodeFromString<SiteDescriptor>(runner.call(descriptor, bundle, "inspect", ""))
                },
                baseIndex = { baseIndex },
                hostVersion = BuildConfig.VERSION_CODE.toLong(),
                supportedEngines = setOf("kotlin-dex"),
            )

            val syncer = syncer(registry)

            fun resolverProbe(id: SiteId): List<String> {
                val resolver = requireNotNull(registry.get(id)?.linkResolver) { "missing linkResolver for ${id.value}" }
                val urls = when (id) {
                    SiteId.MANGACOPY -> listOf(
                        "https://www.mangacopy.com/comic/haizeiwang?from=share",
                        "https://unrelated-domain.invalid/comic/x",
                    )
                    SiteId.COPYNOVEL -> listOf(
                        "https://www.mangacopy.com/book/overlord",
                        "https://unrelated-domain.invalid/book/overlord",
                    )
                    SiteId.HANIME1 -> listOf(
                        "https://hanime1.me/watch?v=12345",
                        "https://unrelated-domain.invalid/watch?v=12345",
                    )
                    else -> emptyList()
                }
                return urls.map { url ->
                    val resolved = resolver.resolve(url)
                    val outcome = resolved?.let { "${it.javaClass.simpleName}:$it" } ?: "null"
                    "$url|canHandle=${resolver.canHandle(url)}|canonical=${resolver.canonicalize(url)}|resolved=$outcome"
                }
            }

            // The base package alone: every site still runs the implementation it shipped with.
            assertEquals("base", registry.catalog.value.sources[SiteId.MANGACOPY]?.origin)
            assertEquals("base", registry.catalog.value.sources[SiteId.COPYNOVEL]?.origin)
            assertEquals("base", registry.catalog.value.sources[SiteId.HANIME1]?.origin)
            val baseResolvers = listOf(SiteId.MANGACOPY, SiteId.COPYNOVEL, SiteId.HANIME1).associateWith { resolverProbe(it) }
            assertTrue("mangacopy base probe: ${baseResolvers[SiteId.MANGACOPY]}", baseResolvers.getValue(SiteId.MANGACOPY)[0].contains("resolved=Gallery:"))
            assertTrue("mangacopy foreign probe: ${baseResolvers[SiteId.MANGACOPY]}", baseResolvers.getValue(SiteId.MANGACOPY)[1].endsWith("resolved=null"))
            assertTrue("copynovel base probe: ${baseResolvers[SiteId.COPYNOVEL]}", baseResolvers.getValue(SiteId.COPYNOVEL)[0].contains("resolved=Novel:"))
            assertTrue("copynovel foreign probe: ${baseResolvers[SiteId.COPYNOVEL]}", baseResolvers.getValue(SiteId.COPYNOVEL)[1].endsWith("resolved=null"))
            assertTrue("hanime1 base probe: ${baseResolvers[SiteId.HANIME1]}", baseResolvers.getValue(SiteId.HANIME1)[0].contains("resolved=Video:"))
            assertTrue("hanime1 foreign probe: ${baseResolvers[SiteId.HANIME1]}", baseResolvers.getValue(SiteId.HANIME1)[1].endsWith("resolved=null"))
            android.util.Log.i("RavenUpdate", "base state verified")

            // The signed channel switches the three sites to the served packages without a reinstall.
            syncer.refresh()
            android.util.Log.i("RavenUpdate", "refresh finished")
            val switched = registry.catalog.value.sources[SiteId.MANGACOPY]
            assertNotNull("mangacopy must resolve to the update", switched)
            assertEquals("update", switched!!.origin)
            assertEquals(99L, switched.version)
            assertEquals("kotlin-dex", switched.engine)
            assertEquals(DeviceChannel.sha256(packages.getValue("mangacopy.dex")), switched.digest)
            assertEquals("update", registry.catalog.value.sources[SiteId.COPYNOVEL]?.origin)
            assertEquals("update", registry.catalog.value.sources[SiteId.HANIME1]?.origin)
            assertEquals(99L, registry.version(SiteId.MANGACOPY))

            // The updated site runs inside the isolated worker, not in the host process.
            val updated = registry.get(SiteId.MANGACOPY)
            assertNotNull(updated)
            assertTrue(
                "the updated site must run through the worker",
                updated!!.javaClass.name.contains("PublicSitePlugin"),
            )

            val updateResolvers = listOf(SiteId.MANGACOPY, SiteId.COPYNOVEL, SiteId.HANIME1).associateWith { resolverProbe(it) }
            assertEquals(baseResolvers, updateResolvers)
            for ((siteId, probes) in updateResolvers) {
                android.util.Log.i("RavenUpdate", "resolverProbe ${siteId.value}: $probes")
            }
            android.util.Log.i("RavenUpdate", "link resolver matched base/update: ${updateResolvers.keys}")
            android.util.Log.i("RavenUpdate", "switch verified")
            // A tampered package changes nothing: the switch is atomic. The channel announces the
            // digest of a new package but serves different bytes under it.
            val tamperedBytes = packages.getValue("copynovel.dex") + "!".encodeToByteArray()
            val tamperedDigest = DeviceChannel.sha256(tamperedBytes)
            channel.corrupt.add(tamperedDigest)
            channel.publish(
                2,
                listOf(
                    entry("mangacopy", 100, "mangacopy.dex", null),
                    entry("copynovel", 100, "copynovel.dex", tamperedDigest),
                    entry("hanime1", 100, "hanime1.dex", null),
                ).joinToString(","),
            )
            val failure = runCatching { syncer.refresh() }.exceptionOrNull()
            assertNotNull("a tampered package must fail the refresh", failure)
            assertEquals(99L, registry.version(SiteId.MANGACOPY))
            assertEquals(99L, registry.version(SiteId.COPYNOVEL))
            assertEquals("update", registry.catalog.value.sources[SiteId.COPYNOVEL]?.origin)
            channel.corrupt.clear()

            android.util.Log.i("RavenUpdate", "tamper verified")
            // A package this host cannot run is refused, and the last trusted resolution stays.
            val blocked = listOf(
                entry("mangacopy", 101, "mangacopy.dex", null).replace(
                    "\"version\":101,",
                    "\"version\":101,\"minHostVersion\":999999,",
                ),
                entry("copynovel", 101, "copynovel.dex", null),
                entry("hanime1", 101, "hanime1.dex", null),
            ).joinToString(",")
            channel.publish(3, blocked)
            syncer.refresh()
            assertEquals(99L, registry.version(SiteId.MANGACOPY))
            assertEquals("update", registry.catalog.value.sources[SiteId.MANGACOPY]?.origin)

            android.util.Log.i("RavenUpdate", "host gate verified")
            // A restart reads the persisted state and keeps the same trusted resolution.
            val restarted = SiteRegistry(basePlugins)
            syncer(restarted).restore()
            android.util.Log.i("RavenUpdate", "restart verified")
            assertEquals(99L, restarted.version(SiteId.MANGACOPY))
            assertEquals("update", restarted.catalog.value.sources[SiteId.MANGACOPY]?.origin)
        } finally {
            channel.server.shutdown()
        }
    }
}
