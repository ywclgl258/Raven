package com.raven.app.feature.settings

import com.raven.app.core.model.SiteId
import com.raven.app.core.network.HostPacer
import com.raven.app.core.sitespi.SiteRegistry
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Signature
import kotlinx.coroutines.runBlocking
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

/**
 * A frozen site keeps the implementation shipped in the base package even when a stale signed
 * catalog still lists it as active: it is never code-loaded, never downloaded and never browsable.
 */
class FrozenSiteCatalogSyncTest {

    private val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val store = InMemoryPreferencesDataStore()
    private val client = RavenHttpClient()
    private val frozenId = SiteId.RETIRED_COSERSLOVE

    private fun sign(body: String, key: PrivateKey): ByteArray =
        Signature.getInstance("SHA256withRSA").run {
            initSign(key)
            update(body.encodeToByteArray())
            sign()
        }

    @Test fun `stale active catalog never replaces or downloads a frozen site`() = runBlocking {
        val signer = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val worker = "worker"
        val code = "code"
        val index = """{"schemaVersion":2,"revision":1,"workerSha256":"${worker.encodeUtf8().sha256().hex()}",
            "entries":[{"id":"coserslove","entry":"com.raven.app.sites.gallery.CosersloveSitePlugin",
            "version":1,"status":"active","sha256":"${code.encodeUtf8().sha256().hex()}"}]}"""
        MockWebServer().use { server ->
            val frozen = stubPlugin(frozenId, "Coser", "coserslove.com")
            val registry = SiteRegistry(listOf(frozen))
            var opened = 0
            val sync = SiteCatalogSyncer(
                client, HostPacer(delayFn = {}), store, registry, { keys.public.encoded },
                { _, _ -> error("Not a rule") }, server.url("/sites/index.json").toString(),
                codeKey = { signer.public.encoded },
                loadCode = { original, _ -> opened++; original },
            )
            server.enqueue(MockResponse().setBody(index))
            server.enqueue(MockResponse().setBody(Buffer().write(sign(index, keys.private))))
            server.enqueue(MockResponse().setBody(Buffer().write(sign(index, signer.private))))

            sync.refresh()

            assertEquals(0, opened)
            assertEquals(3, server.requestCount)
            assertSame(frozen, registry.record(frozenId))
            assertNull(registry.get(frozenId))
            assertTrue(registry.allPlugins().isEmpty())
            assertTrue(registry.isRetired(frozenId))
        }
    }

    @Test fun frozenRuleIsNotDownloadedOrRestored() = runBlocking {
        val hash = "rule".encodeUtf8().sha256().hex()
        val index = """{"schemaVersion":1,"revision":1,"entries":[
            {"id":"coserslove","status":"active","version":1,"sha256":"$hash"}]}"""
        MockWebServer().use { server ->
            val frozen = stubPlugin(frozenId, "Coser", "coserslove.com")
            val registry = SiteRegistry(listOf(frozen))
            val sync = SiteCatalogSyncer(
                client, HostPacer(delayFn = {}), store, registry, { keys.public.encoded },
                { _, _ -> error("Frozen rule was loaded") }, server.url("/sites/index.json").toString(),
            )
            server.enqueue(MockResponse().setBody(index))
            server.enqueue(MockResponse().setBody(Buffer().write(sign(index, keys.private))))
            server.enqueue(MockResponse().setResponseCode(404))
            sync.refresh()
            sync.restore()
            assertEquals(2, server.requestCount)
            assertEquals(0L, registry.version(frozenId))
            assertSame(frozen, registry.record(frozenId))
            assertNull(registry.findForHost("coserslove.com"))
            assertNull(registry.get(frozenId))
        }
    }
}
