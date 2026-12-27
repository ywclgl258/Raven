package com.raven.app.feature.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.byteArrayPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteAccountList
import com.raven.app.core.model.accountSection
import com.raven.app.core.sitespi.AccountFilterSlot
import com.raven.app.core.sitespi.AccountListFilter
import com.raven.app.core.sitespi.AccountReadMenu
import com.raven.app.core.sitespi.AccountReadPlugin
import com.raven.app.core.sitespi.AccountReadSpec
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.network.HostPacer
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSource
import java.io.IOException
import java.security.KeyPairGenerator
import java.security.Signature
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import com.raven.app.core.network.RavenHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteCatalogSyncerTest {
    private val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val store = InMemoryPreferencesDataStore()
    private val base = stubPlugin(SiteId.IWARA, "Base", "base.example")
    private val extra = SiteId("newphoto")
    private val client = RavenHttpClient()

    private fun syncer(
        server: MockWebServer,
        registry: SiteRegistry,
        target: DataStore<Preferences> = store,
    ) = SiteCatalogSyncer(
        client, HostPacer(delayFn = {}), target, registry, { keys.public.encoded },
        { id, bytes -> stubPlugin(id, bytes.decodeToString(), "photo.example") },
        server.url("/sites/index.json").toString(),
    )

    private fun index(revision: Int, rules: String, status: String = "maintenance", version: Int = 1): String {
        val hash = rules.encodeUtf8().sha256().hex()
        return """{"schemaVersion":1,"revision":$revision,"entries":[
            {"id":"iwara","status":"$status"},
            {"id":"newphoto","status":"active","version":$version,"sha256":"$hash"}]}"""
    }

    private fun MockWebServer.publish(body: String, signed: String = body) {
        enqueue(MockResponse().setBody(body).setHeader("ETag", "\"r1\""))
        val signature = Signature.getInstance("SHA256withRSA").run {
            initSign(keys.private)
            update(signed.encodeToByteArray())
            sign()
        }
        enqueue(MockResponse().setBody(Buffer().write(signature)))
    }

    @Test fun failedPersistenceKeepsPreviousSnapshotAndSignedReplayCanRetry() = runBlocking {
        MockWebServer().use { server ->
            val registry = SiteRegistry(listOf(base))
            server.publish(index(1, "First"))
            server.enqueue(MockResponse().setBody("First"))
            syncer(server, registry).refresh()
            val initial = registry.catalog.value
            val persisted = store.data.first()
            val failing = object : DataStore<Preferences> by store {
                override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
                    transform(store.data.first())
                    throw IOException("Fixture atomic publish failed")
                }
            }
            val second = index(2, "Second", "active", 2)
            server.publish(second)
            server.enqueue(MockResponse().setBody("Second"))
            assertTrue(runCatching { syncer(server, registry, failing).refresh() }.exceptionOrNull() is IOException)
            assertSame(initial, registry.catalog.value)
            assertSame(persisted, store.data.first())
            server.publish(second)
            server.enqueue(MockResponse().setBody("Second"))
            syncer(server, registry).refresh()
            val restarted = SiteRegistry(listOf(base))
            syncer(server, restarted).restore()
            assertEquals("Second", restarted.require(extra).descriptor.displayName)
            assertEquals(2L, restarted.version(extra))
            assertEquals(9, server.requestCount)
        }
    }

    @Test fun olderStagedCommitCannotReplaceANewerPublication() = runBlocking {
        MockWebServer().use { server ->
            val registry = SiteRegistry(listOf(base))
            val winner = syncer(server, registry)
            val racing = object : DataStore<Preferences> by store {
                override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
                    winner.refresh()
                    return store.updateData(transform)
                }
            }
            server.publish(index(1, "First"))
            server.enqueue(MockResponse().setBody("First"))
            server.publish(index(2, "Second", "active", 2))
            server.enqueue(MockResponse().setBody("Second"))
            val stale = runCatching { syncer(server, registry, racing).refresh() }.exceptionOrNull()
            assertEquals("Catalog changed while staging", stale?.message)
            assertEquals(2L, registry.version(extra))
            val restarted = SiteRegistry(listOf(base))
            syncer(server, restarted).restore()
            assertEquals("Second", restarted.require(extra).descriptor.displayName)
            assertEquals(6, server.requestCount)
        }
    }

    @Test fun loaderCannotPublishAnAssetModifiedAfterDownloadVerification() = runBlocking {
        MockWebServer().use { server ->
            val registry = SiteRegistry(listOf(base))
            val initial = registry.catalog.value
            val sync = SiteCatalogSyncer(
                client, HostPacer(delayFn = {}), store, registry, { keys.public.encoded },
                { id, bytes ->
                    bytes.fill(0)
                    stubPlugin(id, "Modified", "photo.example")
                },
                server.url("/sites/index.json").toString(),
            )
            server.publish(index(1, "First"))
            server.enqueue(MockResponse().setBody("First"))
            val error = runCatching { sync.refresh() }.exceptionOrNull()
            assertEquals("Invalid staged catalog asset", error?.message)
            assertSame(initial, registry.catalog.value)
            assertTrue(store.data.first().asMap().isEmpty())
        }
    }

    @Test fun failedRestoreDisablesConditionalFetchUntilTheSameRevisionIsRepaired() = runBlocking {
        MockWebServer().use { server ->
            val registry = SiteRegistry(listOf(base))
            val sync = syncer(server, registry)
            val body = index(1, "First")
            server.publish(body)
            server.enqueue(MockResponse().setBody("First"))
            sync.refresh()
            repeat(3) { server.takeRequest() }
            val installed = registry.catalog.value
            store.edit { it.remove(byteArrayPreferencesKey("First".encodeUtf8().sha256().hex())) }
            assertTrue(runCatching { sync.restore() }.isFailure)
            assertSame(installed, registry.catalog.value)
            server.publish(body)
            server.enqueue(MockResponse().setBody("First"))
            sync.refresh()
            assertNull(server.takeRequest().getHeader("If-None-Match"))
            assertEquals(6, server.requestCount)
            val restarted = SiteRegistry(listOf(base))
            syncer(server, restarted).restore()
            assertEquals("First", restarted.require(extra).descriptor.displayName)
        }
    }

    @Test fun defaultCatalogUsesGitHubBeforeVps() = runBlocking {
        val hosts = mutableListOf<String>()
        val routed = client.copy(
            dns = okhttp3.Dns { host ->
                hosts += host
                throw java.io.IOException("offline fixture")
            },
        )
        runCatching {
            SiteCatalogSyncer(
                routed, HostPacer(delayFn = {}), store, SiteRegistry(listOf(base)),
                { keys.public.encoded }, { _, _ -> error("No package expected") },
            ).refresh()
        }
        assertEquals(listOf("raw.githubusercontent.com", "ywclgl258.us.ci"), hosts.distinct())
    }

    @Test fun incompletePrimaryFallsBackAsAUnitAndEtagsStayOnTheirOrigin() = runBlocking {
        MockWebServer().use { primary ->
            MockWebServer().use { fallback ->
                val registry = SiteRegistry(listOf(base))
                val sync = SiteCatalogSyncer(
                    client, HostPacer(delayFn = {}), store, registry, { keys.public.encoded },
                    { id, bytes -> stubPlugin(id, bytes.decodeToString(), "photo.example") },
                    endpoint = primary.url("/github/index.json").toString(),
                    endpoints = SiteCatalogEndpoints(legacyFallback = fallback.url("/vps/index.json").toString()),
                )
                val manifest = index(1, "First")
                primary.publish(manifest)
                primary.enqueue(MockResponse().setResponseCode(404))
                fallback.publish(manifest)
                fallback.enqueue(MockResponse().setBody("First"))
                sync.refresh()
                assertEquals("First", registry.require(extra).descriptor.displayName)
                assertEquals(3, primary.requestCount)
                assertEquals(3, fallback.requestCount)
                repeat(3) { primary.takeRequest(); fallback.takeRequest() }

                primary.enqueue(MockResponse().setResponseCode(503))
                fallback.enqueue(MockResponse().setResponseCode(304))
                sync.refresh()
                assertNull(primary.takeRequest().getHeader("If-None-Match"))
                assertEquals("\"r1\"", fallback.takeRequest().getHeader("If-None-Match"))

                primary.enqueue(MockResponse().setBody(manifest).setHeader("ETag", "\"github\""))
                sync.refresh()
                assertNull(primary.takeRequest().getHeader("If-None-Match"))
                primary.enqueue(MockResponse().setResponseCode(304))
                sync.refresh()
                assertEquals("\"github\"", primary.takeRequest().getHeader("If-None-Match"))
                assertEquals(4, fallback.requestCount)
            }
        }
    }

    @Test fun publicMenusReplaceRemovedChannelsButCannotClaimAccountSections() {
        val privateSection = SiteSectionSpec("saved", "Saved", requiresAuth = true)
        val original = object : SitePlugin by base {
            override val descriptor = base.descriptor.copy(sections = listOf(SiteSectionSpec("old", "Old"), privateSection))
        }
        val directory = SiteSectionSpec("artists", "Artists", isDirectory = true)
        val updated = original.withPublicChannels(listOf(directory))
        assertEquals(listOf(directory, privateSection), updated.descriptor.sections)
        assertEquals(original.descriptor.defaultHost, updated.descriptor.defaultHost)
        assertEquals(listOf(privateSection), updated.withPublicChannels(emptyList()).descriptor.sections)
        for (invalid in listOf(listOf(privateSection), listOf(privateSection.copy(requiresAuth = false)),
            listOf(directory, directory), listOf(directory.copy(mediaKind = MediaKind.PHOTO)))) {
            org.junit.Assert.assertThrows(IllegalArgumentException::class.java) { original.withPublicChannels(invalid) }
        }
    }

    @Test fun executableCatalogRequiresSecondSignatureAndVerifiesCachedCode() = runBlocking {
        val signer = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val worker = "worker"
        var code = "code"
        val index = """{"schemaVersion":2,"revision":1,"workerSha256":"${worker.encodeUtf8().sha256().hex()}",
            "entries":[{"id":"iwara","entry":"com.raven.app.sites.video.IwaraSitePlugin",
            "version":5,"status":"active","minHostVersion":61,"sha256":"${code.encodeUtf8().sha256().hex()}"}]}"""
        MockWebServer().use { server ->
            val saved = accountSection("saved", "Saved", SiteAccountList.FAVORITES)
            val fixture = object : SitePlugin by base {
                override val descriptor = base.descriptor.copy(sections = listOf(saved))
                override val feedSource = object : FeedSource {
                    override suspend fun loadHome(language: ComicLanguage) = error("No home read during install")
                    override suspend fun loadFeed(request: FeedRequest) = error("No private read during install")
                }
            }
            val preset = AccountListFilter(saved.id, saved.title, SiteAccountList.FAVORITES, null)
            val policy = AccountReadSpec(saved.id, AccountFilterSlot("/saved", "filter"), defaults = AccountReadMenu(listOf(preset)))
            val registry = SiteRegistry(listOf(AccountReadPlugin(fixture, policy)))
            var opened = 0
            fun sync(baseline: Boolean = false) = SiteCatalogSyncer(
                client, HostPacer(delayFn = {}), store, registry, { keys.public.encoded },
                { _, _ -> error("Not a rule") }, server.url("/sites/index.json").toString(),
                baseIndex = if (baseline) ({ index }) else null,
                codeKey = { signer.public.encoded },
                inspectAccountMenu = { _, bundle ->
                    AccountReadMenu(listOf(preset.copy(title = "Saved " + bundle.site.decodeToString())))
                },
                inspectChannels = { _, bundle ->
                    mapOf(base.id.value to listOf(SiteSectionSpec("latest", bundle.site.decodeToString())))
                },
                loadCode = { original, bundle ->
                    assertEquals(base.id, original.id)
                    assertEquals(code, original.descriptor.sections.single { !it.requiresAuth }.title)
                    assertEquals("Saved $code", original.descriptor.sections.single { it.requiresAuth }.title)
                    assertEquals(worker, bundle.worker.decodeToString())
                    assertEquals(code, bundle.site.decodeToString())
                    opened++
                    original
                },
            )
            server.publish(index)
            server.enqueue(MockResponse().setBody(Buffer().write(ByteArray(256))))
            assertTrue(runCatching { sync().refresh() }.isFailure)
            assertEquals(0, opened)
            fun publish(body: String) {
                val proof = Signature.getInstance("SHA256withRSA").run {
                    initSign(signer.private)
                    update(body.encodeToByteArray())
                    sign()
                }
                server.publish(body)
                server.enqueue(MockResponse().setBody(Buffer().write(proof)))
            }
            publish(index)
            sync(baseline = true).refresh()
            sync(baseline = true).restore()
            assertEquals(0, opened)
            assertEquals(5L, registry.version(base.id))
            assertEquals(6, server.requestCount)
            publish(index)
            server.enqueue(MockResponse().setBody(worker))
            server.enqueue(MockResponse().setBody(code))
            sync().refresh()
            assertEquals(1, opened)
            assertEquals(5L, registry.version(base.id))
            sync().restore()
            assertEquals(2, opened)
            assertEquals(11, server.requestCount)
            val previous = code.encodeUtf8().sha256().hex()
            code = "updated"
            val update = index.replace("\"revision\":1", "\"revision\":2")
                .replace("\"version\":5", "\"version\":6").replace(previous, code.encodeUtf8().sha256().hex())
            publish(update)
            server.enqueue(MockResponse().setBody(code))
            sync().refresh()
            val changed = List(server.requestCount) { server.takeRequest().path }.drop(11)
            assertEquals(4, changed.size)
            assertEquals(listOf("/sites/packages/${code.encodeUtf8().sha256().hex()}.dex"),
                changed.filter { it?.endsWith(".dex") == true })
            assertEquals(6L, registry.version(base.id))
            assertEquals("updated", registry.require(base.id).descriptor.sections.single { !it.requiresAuth }.title)
            assertEquals("Saved updated", registry.require(base.id).descriptor.sections.single { it.requiresAuth }.title)
            assertEquals(3, opened)
            store.edit { it[byteArrayPreferencesKey(code.encodeUtf8().sha256().hex())] = "modified".encodeToByteArray() }
            assertTrue(runCatching { sync().restore() }.isFailure)
            assertEquals(3, opened)
        }
    }

    @Test fun blockedDexRetainsItsSignedWorkerAndProofAcrossRestart() = runBlocking {
        val signer = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        MockWebServer().use { server ->
            fun publishCode(version: Int, minHost: Int): String {
                val worker = (if (version == 1) "worker" else "new-worker").encodeUtf8().sha256().hex()
                val digest = "code$version".encodeUtf8().sha256().hex()
                val index = """{"schemaVersion":2,"revision":$version,"workerSha256":"$worker",
                    "entries":[{"id":"iwara","entry":"com.raven.app.sites.video.IwaraSitePlugin",
                    "version":$version,"status":"active","minHostVersion":$minHost,"sha256":"$digest"}]}"""
                server.publish(index)
                val signature = Signature.getInstance("SHA256withRSA").run {
                    initSign(signer.private)
                    update(index.encodeToByteArray())
                    sign()
                }
                server.enqueue(MockResponse().setBody(Buffer().write(signature)))
                return index.encodeUtf8().sha256().hex()
            }
            var loaded = 0
            fun sync(registry: SiteRegistry) = SiteCatalogSyncer(
                client, HostPacer(delayFn = {}), store, registry, { keys.public.encoded },
                { _, _ -> error("Unexpected rule") }, server.url("/sites/index.json").toString(),
                codeKey = { signer.public.encoded }, hostVersion = 10L,
                loadCode = { original, bundle ->
                    assertEquals("worker", bundle.worker.decodeToString())
                    assertEquals("code1", bundle.site.decodeToString())
                    loaded++
                    original
                },
            )
            val registry = SiteRegistry(listOf(base))
            val first = publishCode(1, 10)
            val codeHash = "code1".encodeUtf8().sha256().hex()
            server.enqueue(MockResponse().setBody("worker"))
            server.enqueue(MockResponse().setBody("code1"))
            sync(registry).refresh()
            // Simulate acceptance metadata written by an older host without a manifest reference.
            store.edit {
                it[stringPreferencesKey("accepted")] = """{"iwara":{
                    "hash":"$codeHash","version":1,"engine":"kotlin-dex","status":"active",
                    "host":"base.example","capabilities":["FEED"],"entry":"com.raven.app.sites.video.IwaraSitePlugin"}}"""
            }
            publishCode(2, 11)
            sync(registry).refresh()
            publishCode(3, 12)
            sync(registry).refresh()
            assertEquals(11, server.requestCount)
            val restarted = SiteRegistry(listOf(base))
            sync(restarted).restore()
            assertEquals(1L, restarted.version(base.id))
            assertEquals(4, loaded)
            store.edit { it[byteArrayPreferencesKey("rollback/$first/code_signature")] = ByteArray(256) }
            assertTrue(runCatching { sync(restarted).restore() }.isFailure)
            assertEquals(4, loaded)
            assertEquals(1L, restarted.version(base.id))
        }
    }

    @Test fun refusedRustRuleRestoresWithItsOwnEngineAndNeverUsesLegacyLoader() = runBlocking {
        MockWebServer().use { server ->
            val payload = "rules-v1"
            val hash = payload.encodeUtf8().sha256().hex()
            fun index(version: Int) = """{"schemaVersion":1,"revision":$version,"entries":[{
                "id":"iwara","version":$version,"engine":"rust-rules","minHostVersion":$version,
                "status":"active","sha256":"$hash"}]}"""
            var opened = 0
            fun sync(target: SiteRegistry) = SiteCatalogSyncer(
                client, HostPacer(delayFn = {}), store, target, { keys.public.encoded },
                { _, _ -> error("Unexpected legacy loader") }, server.url("/sites/index.json").toString(),
                hostVersion = 1,
                loadRustRule = { id, bytes ->
                    opened++
                    stubPlugin(id, bytes.decodeToString(), "base.example")
                },
            )
            val registry = SiteRegistry(listOf(base))
            server.publish(index(1))
            server.enqueue(MockResponse().setBody(payload))
            sync(registry).refresh()
            server.publish(index(2))
            sync(registry).refresh()
            val restarted = SiteRegistry(listOf(base))
            sync(restarted).restore()
            assertEquals(3, opened)
            assertEquals(SiteSource("update", 1L, hash, "rust-rules"), restarted.catalog.value.sources[base.id])
            assertEquals(5, server.requestCount)
        }
    }

    @Test fun standaloneSiteCanJoinUpdateAndRetireWithoutBuiltInRegistration() = runBlocking {
        val signer = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val runtime = "runtime".encodeUtf8().sha256().hex()
        fun manifest(rev: Int, version: Int, status: String, host: String = "portable.example"): String {
            val hash = "site-$version".encodeUtf8().sha256().hex()
            return """{"schemaVersion":2,"revision":$rev,"workerSha256":"$runtime","entries":[
                {"id":"newphoto","entry":"com.raven.app.sites.portable.SampleSitePlugin",
                 "version":$version,"status":"$status","sha256":"$hash",
                 "descriptor":{"id":"newphoto","displayName":"Sample","defaultHost":"$host",
                 "primaryKind":"PHOTO","capabilities":["FEED","SEARCH"]}}]}"""
        }
        MockWebServer().use { server ->
            val registry = SiteRegistry(listOf(base))
            val sync = SiteCatalogSyncer(
                client, HostPacer(delayFn = {}), store, registry, { keys.public.encoded },
                { _, _ -> error("Unexpected rule") }, server.url("/sites/index.json").toString(),
                codeKey = { signer.public.encoded }, loadCode = { original, _ -> original },
                inspect = { descriptor, bundle ->
                    if (bundle.site.decodeToString() == "site-3") descriptor.copy(displayName = "Mismatch")
                    else descriptor
                },
            )
            fun send(body: String, vararg packages: String) {
                server.publish(body)
                val sig = Signature.getInstance("SHA256withRSA").run {
                    initSign(signer.private)
                    update(body.encodeToByteArray())
                    sign()
                }
                server.enqueue(MockResponse().setBody(Buffer().write(sig)))
                packages.forEach { server.enqueue(MockResponse().setBody(it)) }
            }
            send(manifest(1, 1, "active"), "runtime", "site-1")
            sync.refresh()
            assertEquals(extra, registry.findForHost("portable.example")?.id)
            send(manifest(2, 2, "active"), "site-2")
            sync.refresh()
            assertEquals(2L, registry.version(extra))
            send(manifest(3, 3, "active"), "site-3")
            assertTrue(runCatching { sync.refresh() }.isFailure)
            assertEquals(2L, registry.version(extra))
            assertEquals("Sample", registry.require(extra).descriptor.displayName)
            send(manifest(3, 2, "disabled"))
            sync.refresh()
            assertNull(registry.get(extra))
            assertEquals("Sample", registry.knownDescriptor(extra)?.displayName)
            send(manifest(4, 2, "retired"))
            sync.refresh()
            assertTrue(registry.isRetired(extra))
            val restarted = SiteRegistry(listOf(base))
            syncer(server, restarted).restore()
            assertNull(restarted.get(extra))
            assertEquals(base, restarted.require(base.id))
        }
    }

    @Test fun dualSignedIdentityCanMoveDomainWithoutChangingItsId() = runBlocking {
        val codeSigner = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val worker = "runtime"
        val workerHash = worker.encodeUtf8().sha256().hex()
        fun manifest(revision: Int, host: String, code: String): String {
            val hash = code.encodeUtf8().sha256().hex()
            val identity = if (host == base.descriptor.defaultHost) Json.encodeToString(base.descriptor)
            else """{"id":"iwara","displayName":"Fixture",
                 "defaultHost":"$host","mirrorHosts":["mirror.example"],"primaryKind":"VIDEO",
                 "capabilities":["FEED"],"networkProfile":{"apiHosts":["data.example"],"mediaDomains":["cdn.example"]}}"""
            return """{"schemaVersion":3,"revision":$revision,"workerSha256":"$workerHash","entries":[
                {"id":"iwara","entry":"com.raven.app.sites.video.FixtureSitePlugin","version":$revision,
                 "status":"active","sha256":"$hash","descriptor":$identity}]}"""
        }
        MockWebServer().use { server ->
            val registry = SiteRegistry(listOf(base))
            val sync = SiteCatalogSyncer(
                client, HostPacer(delayFn = {}), store, registry, { keys.public.encoded },
                { _, _ -> error("Unexpected rule") }, server.url("/legacy/index.json").toString(),
                codeKey = { codeSigner.public.encoded }, loadCode = { original, bundle ->
                    assertTrue(bundle.ownsOrigins)
                    original
                }, inspect = { descriptor, _ -> descriptor },
                endpoints = SiteCatalogEndpoints(signed = server.url("/v3/index.json").toString()),
            )
            fun enqueue(revision: Int, host: String, valid: Boolean) {
                val code = "plugin-$revision"
                val body = manifest(revision, host, code)
                server.publish(body)
                val proof = Signature.getInstance("SHA256withRSA").run {
                    initSign(codeSigner.private)
                    update((if (valid) body else "unsigned").encodeToByteArray())
                    sign()
                }
                server.enqueue(MockResponse().setBody(Buffer().write(proof)))
                if (valid && revision == 1) server.enqueue(MockResponse().setBody(worker))
                if (valid) server.enqueue(MockResponse().setBody(code))
            }
            enqueue(1, "old.example", true)
            sync.refresh()
            assertEquals(base.id, registry.findForHost("old.example")?.id)
            enqueue(2, "new.example", true)
            sync.refresh()
            assertEquals(setOf(base.id), registry.catalog.value.signedOrigins)
            assertNull(registry.findForHost("old.example"))
            assertEquals("new.example", registry.require(base.id).descriptor.defaultHost)
            enqueue(3, base.descriptor.defaultHost, true)
            sync.refresh()
            assertSame(base, registry.require(base.id))
            assertEquals(setOf(base.id), registry.catalog.value.signedOrigins)
            enqueue(4, "ignored.example", false)
            assertTrue(runCatching { sync.refresh() }.isFailure)
            sync.restore()
            assertSame(base, registry.require(base.id))
        }
    }

    @Test fun missingCodeKeyStillAppliesStatusWithoutFetchingExecutables() = runBlocking {
        val digest = "x".encodeUtf8().sha256().hex()
        val index = """{"schemaVersion":2,"revision":1,"workerSha256":"$digest","entries":[
            {"id":"iwara","entry":"com.raven.app.sites.video.IwaraSitePlugin",
            "version":1,"status":"disabled","sha256":"$digest"}]}"""
        MockWebServer().use { server ->
            val registry = SiteRegistry(listOf(base))
            server.publish(index)
            val sync = syncer(server, registry)
            sync.refresh()
            assertEquals(2, server.requestCount)
            assertNull(registry.get(base.id))
            assertEquals(0L, registry.version(base.id))
        }
    }

    @Test fun refreshRestoresOfflineReusesPackagesAndRetiresExplicitly() = runBlocking {
        MockWebServer().use { server ->
            val registry = SiteRegistry(listOf(base))
            val first = index(1, "First")
            server.publish(first)
            server.enqueue(MockResponse().setBody("First"))
            syncer(server, registry).refresh()
            assertNull(registry.get(base.id))
            assertEquals("First", registry.require(extra).descriptor.displayName)
            assertEquals("/sites/index.json", server.takeRequest().path)
            assertEquals("/sites/signatures/${first.encodeUtf8().sha256().hex()}.sig", server.takeRequest().path)
            assertEquals("/sites/packages/${"First".encodeUtf8().sha256().hex()}.json", server.takeRequest().path)

            val restarted = SiteRegistry(listOf(base))
            val next = syncer(server, restarted)
            next.restore()
            assertEquals(1L, restarted.version(extra))
            assertNull(restarted.get(base.id))
            server.enqueue(MockResponse().setResponseCode(304))
            next.refresh()
            assertEquals("\"r1\"", server.takeRequest().getHeader("If-None-Match"))
            server.publish(index(2, "First", "retired"))
            next.refresh()
            assertEquals(6, server.requestCount)
            assertTrue(restarted.isRetired(base.id))
            assertEquals(base.descriptor, restarted.knownDescriptor(base.id))
            server.publish(index(3, "Updated", "retired", 2))
            server.enqueue(MockResponse().setBody("Updated"))
            next.refresh()
            assertEquals("Updated", restarted.require(extra).descriptor.displayName)
        }
    }

    @Test fun statusOnlyChangesRestoreBuiltInsAndNeverDownloadCode() = runBlocking {
        MockWebServer().use { server ->
            val registry = SiteRegistry(listOf(base))
            val sync = syncer(server, registry)
            fun status(n: Int, state: String) =
                """{"schemaVersion":1,"revision":$n,"entries":[{"id":"iwara","status":"$state"}]}"""
            server.publish(status(1, "disabled"))
            sync.refresh()
            assertTrue(registry.allPlugins().isEmpty())
            server.publish(status(2, "active"))
            sync.refresh()
            assertEquals(base, registry.require(base.id))
            server.publish(status(3, "active").replace("iwara", "unknown"))
            assertTrue(runCatching { sync.refresh() }.isFailure)
            server.publish(status(3, "active").replace("\"active\"", "\"active\",\"url\":\"file:///test.dex\""))
            assertTrue(runCatching { sync.refresh() }.isFailure)
            assertEquals(8, server.requestCount)
            assertEquals(base, registry.require(base.id))
        }
    }

    @Test fun damagedPackageDoesNotEraseRetirementHistoryOnRestart() = runBlocking {
        MockWebServer().use { server ->
            val first = SiteRegistry(listOf(base))
            server.publish(index(1, "First", "retired"))
            server.enqueue(MockResponse().setBody("First"))
            syncer(server, first).refresh()
            store.edit { it.remove(byteArrayPreferencesKey("First".encodeUtf8().sha256().hex())) }

            val fresh = SiteRegistry(listOf(base))
            val sync = syncer(server, fresh)
            assertTrue(runCatching { sync.restore() }.isFailure)
            assertTrue(fresh.isRetired(base.id))
            assertNull(fresh.get(base.id))
            server.publish(index(2, "First", "active"))
            server.publish(index(1, "First", "retired"))
            server.enqueue(MockResponse().setBody("First"))
            assertTrue(runCatching { sync.refresh() }.isFailure)
            assertEquals(5, server.requestCount)
            sync.refresh()
            assertEquals("First", fresh.require(extra).descriptor.displayName)
            assertTrue(fresh.isRetired(base.id))
        }
    }

    @Test fun invalidRevisionsCannotReplaceLastGoodCatalog() = runBlocking {
        MockWebServer().use { server ->
            val registry = SiteRegistry(listOf(base))
            val sync = syncer(server, registry)
            server.publish(index(4, "First"))
            server.enqueue(MockResponse().setBody("First"))
            sync.refresh()
            server.enqueue(MockResponse().setResponseCode(404))
            sync.refresh()
            server.publish(index(5, "First"), "wrong")
            assertTrue(runCatching { sync.refresh() }.isFailure)
            for (bad in listOf(
                index(3, "First"), index(4, "First", "active"), index(5, "Second"),
                index(5, "First", "unknown"), index(5, "First").replace("newphoto", "iwara"),
                """{"schemaVersion":1,"revision":5,"entries":[]}""",
            )) {
                server.publish(bad)
                assertTrue(runCatching { sync.refresh() }.isFailure)
            }
            server.publish(index(6, "Second", "active", 2))
            server.enqueue(MockResponse().setBody("damaged"))
            assertTrue(runCatching { sync.refresh() }.isFailure)
            assertNull(registry.get(base.id))
            val fresh = SiteRegistry(listOf(base))
            syncer(server, fresh).restore()
            assertEquals("First", fresh.require(extra).descriptor.displayName)
            assertNull(fresh.get(base.id))
        }
    }
    @Test fun acceptedRollbackIsRevalidatedAgainstTheSignedManifest() = runBlocking {
        val localStore = InMemoryPreferencesDataStore()
        fun hash(text: String) = text.encodeUtf8().sha256().hex()
        fun manifest(revision: Int, entry: String) =
            """{"schemaVersion":1,"revision":$revision,"entries":[$entry]}"""
        fun entry(version: Int, sha: String, status: String, minHost: Long? = null) =
            "{\"id\":\"iwara\",\"status\":\"" + status + "\",\"version\":" + version +
                ",\"sha256\":\"" + sha + "\"" +
                (if (minHost == null) "" else ",\"minHostVersion\":" + minHost) + "}"

        MockWebServer().use { server ->
            val registry = SiteRegistry(listOf(base))
            fun sync(target: SiteRegistry = registry) = SiteCatalogSyncer(
                client, HostPacer(delayFn = {}), localStore, target, { keys.public.encoded },
                { id, bytes -> stubPlugin(id, bytes.decodeToString(), "base.example") },
                server.url("/sites/index.json").toString(),
                hostVersion = 60L,
                supportedEngines = setOf("kotlin-dex"),
            )

            // A rule package larger than the old 4KB limit is still accepted.
            val large = "x".repeat(32 * 1024)
            server.publish(manifest(1, entry(5, hash(large), "active")))
            server.enqueue(MockResponse().setBody(large))
            sync().refresh()
            assertEquals(5L, registry.version(SiteId.IWARA))
            assertEquals(hash(large), registry.catalog.value.sources[SiteId.IWARA]?.digest)

            // A signed manifest that retires the site takes it out of the browsable list even
            // though the package stays available for historical records.
            server.publish(manifest(2, entry(6, hash(large), "retired")))
            sync().refresh()
            assertTrue(registry.isRetired(SiteId.IWARA))
            assertNull(registry.get(SiteId.IWARA))

            // A retired site whose package this host refuses must not have the accepted package
            // restored: the base implementation is used and the site stays out of the list.
            val retired = SiteRegistry(listOf(base))
            server.publish(manifest(3, entry(7, hash(large), "retired", minHost = 61)))
            sync(retired).refresh()
            assertTrue(retired.isRetired(SiteId.IWARA))
            assertNull(retired.get(SiteId.IWARA))
            assertEquals(0L, retired.version(SiteId.IWARA))
            assertEquals("base", retired.catalog.value.sources[SiteId.IWARA]?.origin)
        }
    }
    @Test fun installedUpdateCannotReintroduceKotlin() = runBlocking {
        val localStore = InMemoryPreferencesDataStore()
        fun hash(text: String) = text.encodeUtf8().sha256().hex()
        fun manifest(revision: Int, entry: String) =
            """{"schemaVersion":1,"revision":$revision,"entries":[$entry]}"""
        fun entry(version: Int, sha: String, extra: String = "") =
            """{"id":"iwara","status":"active","version":$version,"sha256":"$sha"$extra}"""

        MockWebServer().use { server ->
            val registry = SiteRegistry(listOf(base))
            val rustLoaded = mutableListOf<String>()
            fun sync(
                target: SiteRegistry = registry,
                withRustLoader: Boolean = false,
                hostVersion: Long = 60L,
            ) = SiteCatalogSyncer(
                client, HostPacer(delayFn = {}), localStore, target, { keys.public.encoded },
                { id, bytes -> stubPlugin(id, bytes.decodeToString(), "base.example") },
                server.url("/sites/index.json").toString(),
                loadRustRule = if (withRustLoader) {
                    { id, bytes ->
                        rustLoaded += bytes.decodeToString()
                        stubPlugin(id, bytes.decodeToString(), "base.example")
                    }
                } else {
                    null
                },
                hostVersion = hostVersion,
                supportedEngines = setOf("rust-rules", "kotlin-dex"),
            )

            // 1) Only the base package is installed: the site runs the shipped implementation.
            assertEquals(SiteSource("base", 0L, null, "kotlin-dex"), registry.catalog.value.sources[SiteId.IWARA])

            // 2) A package that declares the Rust engine must not be loaded by the Kotlin loader.
            // Without a Rust rule interpreter the host refuses it and keeps the base package.
            val rustPackage = "rust-rules-package"
            server.publish(
                manifest(1, entry(5, hash(rustPackage), ""","engine":"rust-rules","minHostVersion":56""")),
            )
            // The refused package is never requested, so no package response is queued.
            sync().refresh()
            assertEquals(SiteSource("base", 0L, null, "kotlin-dex"), registry.catalog.value.sources[SiteId.IWARA])
            assertEquals(0L, registry.version(SiteId.IWARA))
            assertTrue(rustLoaded.isEmpty())

            // 3) A host with a Rust rule loader installs the same package through that loader.
            val rustHost = SiteRegistry(listOf(base))
            server.publish(
                manifest(2, entry(6, hash(rustPackage), ""","engine":"rust-rules","minHostVersion":56""")),
            )
            server.enqueue(MockResponse().setBody(rustPackage))
            sync(rustHost, withRustLoader = true).refresh()
            assertEquals(listOf(rustPackage), rustLoaded)
            assertEquals(
                SiteSource("update", 6L, hash(rustPackage), "rust-rules"),
                rustHost.catalog.value.sources[SiteId.IWARA],
            )

            // 4) The legacy Kotlin package still installs on the current host, and the engine is recorded.
            val kotlinPackage = "kotlin-dex-package"
            server.publish(manifest(3, entry(7, hash(kotlinPackage), ""","engine":"kotlin-dex"""")))
            server.enqueue(MockResponse().setBody(kotlinPackage))
            sync().refresh()
            assertEquals(
                SiteSource("update", 7L, hash(kotlinPackage), "kotlin-dex"),
                registry.catalog.value.sources[SiteId.IWARA],
            )

            // 5) An update that needs a newer host is refused; the last trusted version stays.
            server.publish(
                manifest(4, entry(8, hash("rust-rules-newer-host"), ""","engine":"rust-rules","minHostVersion":61""")),
            )
            sync().refresh()
            assertEquals(7L, registry.version(SiteId.IWARA))
            assertEquals("kotlin-dex", registry.catalog.value.sources[SiteId.IWARA]?.engine)

            // 6) A stale update is refused by the version check, and no package is requested.
            val requestsBefore = server.requestCount
            server.publish(manifest(5, entry(6, hash("rust-rules-stale"), ""","engine":"rust-rules"""")))
            assertTrue(runCatching { sync().refresh() }.isFailure)
            assertEquals(requestsBefore + 2, server.requestCount)
            assertEquals(7L, registry.version(SiteId.IWARA))

            // 7) A corrupted package fails the refresh and keeps the last trusted catalog.
            val corrupted = "rust-rules-corrupted"
            server.publish(manifest(6, entry(9, hash(corrupted), ""","engine":"kotlin-dex"""")))
            server.enqueue(MockResponse().setBody("$corrupted!"))
            assertTrue(runCatching { sync().refresh() }.isFailure)
            assertEquals(7L, registry.version(SiteId.IWARA))
            assertEquals("kotlin-dex", registry.catalog.value.sources[SiteId.IWARA]?.engine)

            // 8) A process restart restores the same trusted resolution.
            val restarted = SiteRegistry(listOf(base))
            sync(restarted).restore()
            assertEquals(7L, restarted.version(SiteId.IWARA))
            assertEquals("kotlin-dex", restarted.catalog.value.sources[SiteId.IWARA]?.engine)

            verifySignedRustRules(server)
        }
    }

    private suspend fun verifySignedRustRules(server: MockWebServer) {
        val host = "www.4khd.com"
        val photo = stubPlugin(SiteId.FOURKHD, "Base gallery", host, MediaKind.PHOTO)
        val registry = SiteRegistry(listOf(base, photo))
        val codeSigner = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val loadedHosts = mutableListOf<String>()
        val sync = SiteCatalogSyncer(
            client, HostPacer(delayFn = {}), store, registry, { keys.public.encoded },
            { _, _ -> error("Rust rules must never use the Kotlin loader") },
            endpoint = server.url("/legacy/index.json").toString(),
            endpoints = SiteCatalogEndpoints(signed = server.url("/v3/index.json").toString()),
            codeKey = { codeSigner.public.encoded },
            loadCode = { _, _ -> error("Disabled code must not load") },
            inspect = { _, _ -> error("Disabled code must not be inspected") },
            loadRustRule = { id, bytes ->
                val rule = Json.decodeFromString<Map<String, String>>(bytes.decodeToString())
                assertEquals("wordpress-photo-v1", rule.getValue("engine"))
                val identity = rule.getValue("host") to rule.getValue("name")
                val (domain, name) = if (RustParsers.available) {
                    requireNotNull(RustParsers.request(262, { bytes(bytes) }) {
                        val validated = text() to text()
                        assertEquals(identity, validated)
                        assertEquals(false, flag())
                        for (key in listOf("item", "link", "thumb", "container", "image", "pager")) {
                            assertEquals(rule.getValue(key), text())
                        }
                        validated
                    })
                } else {
                    // Without JNI the syncer still enforces the built-in host against the decoded rule.
                    identity
                }
                loadedHosts += domain
                stubPlugin(id, name, domain, MediaKind.PHOTO)
            },
        )

        fun hash(value: String) = value.encodeUtf8().sha256().hex()
        fun publishRule(revision: Int, domain: String): String {
            val rule = """{"engine":"wordpress-photo-v1","host":"$domain","name":"Gallery",
                "item":"article.post","link":"a.album","thumb":"img.cover",
                "container":"div.gallery","image":"img.page","pager":"a.next"}"""
            val digest = hash(rule)
            // Schema 3 requires a worker and a code entry even for a rule-only update.
            val body = """{"schemaVersion":3,"revision":$revision,"workerSha256":"${hash("worker")}","entries":[
                {"id":"iwara","entry":"com.raven.app.sites.video.FixtureSitePlugin","version":1,
                 "status":"disabled","sha256":"${hash("code")}"},
                {"id":"${photo.id.value}","engine":"rust-rules","version":$revision,
                 "status":"active","sha256":"$digest"}]}"""
            server.publish(body)
            val proof = Signature.getInstance("SHA256withRSA").run {
                initSign(codeSigner.private)
                update(body.encodeToByteArray())
                sign()
            }
            server.enqueue(MockResponse().setBody(Buffer().write(proof)))
            server.enqueue(MockResponse().setBody(rule))
            return digest
        }

        val source = SiteSource("update", 1L, publishRule(1, host), "rust-rules")
        sync.refresh()
        val active = registry.require(photo.id)
        assertEquals("Gallery", active.descriptor.displayName)
        assertEquals(source, registry.catalog.value.sources[photo.id])

        publishRule(2, "evil.example")
        try {
            sync.refresh()
            throw AssertionError("A signed rule changed the built-in gallery host")
        } catch (expected: IllegalArgumentException) {
            assertEquals(listOf(host, "evil.example"), loadedHosts)
        }
        assertSame(active, registry.get(photo.id))
        assertEquals(source, registry.catalog.value.sources[photo.id])
        assertEquals(1L, registry.version(photo.id))
    }
}
