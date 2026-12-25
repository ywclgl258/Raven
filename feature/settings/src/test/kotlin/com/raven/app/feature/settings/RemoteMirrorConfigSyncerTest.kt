package com.raven.app.feature.settings

import com.raven.app.core.model.SiteId
import com.raven.app.core.network.HostPacer
import com.raven.app.core.security.SignedMirrorManifest
import com.raven.app.core.sitespi.MirrorLeaseRouter
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import com.raven.app.core.network.RavenHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class RemoteMirrorConfigSyncerTest {
    private val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val body = """{"schemaVersion":1,"publishedAt":123,"entries":{"missav":{"hosts":["https://new.example"]}}}"""
    private fun sign(bytes: ByteArray): ByteArray = Signature.getInstance("SHA256withRSA").run {
        initSign(keys.private)
        update(bytes)
        sign()
    }

    private fun MockWebServer.nextRequest(): RecordedRequest =
        checkNotNull(takeRequest(5, TimeUnit.SECONDS)) { "Expected a mirror request" }

    @Test fun rejectedSignedFieldsAndUnsafeOrigins() {
        for (invalid in listOf(
            body.replace("new.example", "192.168.0.1"),
            body.replace("https://", "http://"),
            body.replace("new.example", "new.example:8443"),
            body.replace("new.example", "user@new.example"),
            body.replace("new.example", "new.example/script"),
            body.replace("new.example", "new.example?script"),
            body.replace("\"hosts\"", "\"selector\""),
            body.replace("missav", "unknown"),
        )) {
            val bytes = invalid.encodeToByteArray()
            assertThrows(IllegalArgumentException::class.java) { SignedMirrorManifest.verify(bytes, sign(bytes), keys.public.encoded) }
        }
    }

    @Test fun leasesCacheRevalidationAndTamperFallback() = runBlocking {
        MockWebServer().use { server ->
            val store = InMemoryPreferencesDataStore()
            val base = stubPlugin(SiteId.MISSAV, "Site", "builtin.example")
            var router = MirrorLeaseRouter(base.descriptor.allHosts)
            val plugin = object : SitePlugin by base { override val hostRouter get() = router }
            val registry = SiteRegistry(listOf(plugin))
            var now = 100L
            val client = RavenHttpClient()
            fun syncer() = RemoteMirrorConfigSyncer(client, HostPacer(delayFn = {}), store, registry,
                publicKey = { keys.public.encoded }, clockMs = { now }, endpoint = server.url("/mirrors.json").toString())
            val signature = sign(body.encodeToByteArray())
            server.enqueue(MockResponse().setResponseCode(404))
            syncer().syncIfDue()
            assertEquals("builtin.example", router.activeHost())
            assertEquals("/mirrors.json", server.nextRequest().path)
            now += 12 * 60 * 60 * 1000L
            server.enqueue(MockResponse().setBody(body).setHeader("ETag", "\"revision\""))
            server.enqueue(MockResponse().setBody(Buffer().write(signature)))
            assertEquals("builtin.example", router.activeHost("route"))
            syncer().syncIfDue()
            assertEquals("new.example", router.activeHost("route"))
            assertFalse(plugin.descriptor.matchesRequestHost("new.example"))
            val manifestRequest = server.nextRequest()
            assertNull(manifestRequest.getHeader("Cookie"))
            assertNull(manifestRequest.getHeader("Authorization"))
            val signatureRequest = server.nextRequest()
            assertEquals("/mirror-revisions/${body.encodeUtf8().sha256().hex()}/mirrors.json.sig", signatureRequest.path)
            assertNull(signatureRequest.getHeader("Cookie"))
            assertNull(signatureRequest.getHeader("Authorization"))

            // Recreate the router and syncer to model a process restart before the next network check.
            router = MirrorLeaseRouter(base.descriptor.allHosts)
            val restored = syncer()
            restored.syncIfDue()
            assertEquals("new.example", router.activeHost())
            assertEquals(3, server.requestCount)
            now += 12 * 60 * 60 * 1000L
            server.enqueue(MockResponse().setResponseCode(304))
            restored.syncIfDue()
            assertEquals("\"revision\"", server.nextRequest().getHeader("If-None-Match"))
            assertEquals("new.example", router.activeHost())

            now += 12 * 60 * 60 * 1000L
            server.enqueue(MockResponse().setResponseCode(404))
            restored.syncIfDue()
            assertEquals("/mirrors.json", server.nextRequest().path)
            assertEquals("new.example", router.activeHost())
            assertEquals(5, server.requestCount)

            now += 12 * 60 * 60 * 1000L
            server.enqueue(MockResponse().setBody(body.replace("new.example", "net.example")))
            server.enqueue(MockResponse().setBody(Buffer().write(signature)))
            assertThrows(IllegalArgumentException::class.java) { runBlocking { restored.syncIfDue() } }
            assertEquals(listOf("builtin.example"), router.candidateHosts())
            syncer().syncIfDue()
            assertEquals("builtin.example", router.activeHost())
            assertEquals(7, server.requestCount)

            now += 12 * 60 * 60 * 1000L
            server.enqueue(MockResponse().setBody(body))
            server.enqueue(MockResponse().setBody(Buffer().write(signature)))
            restored.syncIfDue()
            assertEquals("new.example", router.activeHost())

            now += 12 * 60 * 60 * 1000L
            server.enqueue(MockResponse().setBody(body))
            server.enqueue(MockResponse().setResponseCode(404))
            assertThrows(IllegalArgumentException::class.java) { runBlocking { restored.syncIfDue() } }
            assertEquals("builtin.example", router.activeHost())
        }
    }
}
