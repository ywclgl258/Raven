package com.raven.app.feature.settings

import com.raven.app.core.network.HostPacer
import kotlinx.coroutines.runBlocking
import com.raven.app.core.network.RavenHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SiteBaseCacheTest {
    @get:Rule val temp = TemporaryFolder()
    private val pin = "base".encodeUtf8().sha256().hex()
    private val client = RavenHttpClient()

    private fun cache(server: MockWebServer) = SiteBaseCache(
        client, HostPacer(delayFn = {}), temp.root, pin, server.url("/sites").toString(),
    )

    @Test fun pinnedBaseIsReusableOfflineAndCorruptionIsRepaired() = runBlocking {
        MockWebServer().use { server ->
            val cache = cache(server)
            server.enqueue(MockResponse().setBody("base"))
            assertEquals("base", cache.verifiedFile().readText())
            assertEquals("/sites/packages/$pin.dex", server.takeRequest().path)
            server.enqueue(MockResponse().setBody("base"))
            assertEquals("base", cache(server).verifiedFile().readText())
            assertEquals(1, server.requestCount)
            check(cache.file.setWritable(true))
            cache.file.writeText("fake")
            check(cache.file.setReadOnly())
            assertEquals("base", cache.verifiedFile().readText())
            assertEquals(2, server.requestCount)
            check(cache.file.setWritable(true))
        }
    }

    @Test fun defaultBaseUsesGitHubBeforeVps() = runBlocking {
        val hosts = mutableListOf<String>()
        val routed = client.copy(
            dns = okhttp3.Dns { host ->
                hosts += host
                throw java.io.IOException("offline fixture")
            },
        )
        val cache = SiteBaseCache(routed, HostPacer(delayFn = {}), temp.root, pin)
        runCatching { cache.verifiedFile() }
        assertEquals(
            listOf(
                okhttp3.HttpUrl.Builder().scheme("https").host("raw.githubusercontent.com").build().host,
                "ywclgl258.us.ci",
            ),
            hosts.distinct(),
        )
    }

    @Test fun invalidPrimaryUsesOnlyTheVerifiedFallback() = runBlocking {
        MockWebServer().use { primary ->
            MockWebServer().use { fallback ->
                val cache = SiteBaseCache(
                    client, HostPacer(delayFn = {}), temp.root, pin,
                    primary.url("/github").toString(), fallback.url("/vps").toString(),
                )
                primary.enqueue(MockResponse().setBody("wrong"))
                fallback.enqueue(MockResponse().setBody("base"))
                assertEquals("base", cache.verifiedFile().readText())
                assertEquals("/github/packages/$pin.dex", primary.takeRequest().path)
                assertEquals("/vps/packages/$pin.dex", fallback.takeRequest().path)
                check(cache.file.setWritable(true))
            }
        }
    }

    @Test fun rejectedResponsesCannotCreateExecutableFiles() = runBlocking {
        MockWebServer().use { server ->
            val cache = cache(server)
            listOf(
                MockResponse().setResponseCode(302).setHeader("Location", "/untrusted"),
                MockResponse().setResponseCode(404),
                MockResponse().setBody("wrong"),
            ).forEach {
                server.enqueue(it)
                assertTrue(runCatching { cache.verifiedFile() }.isFailure)
                assertFalse(cache.file.exists())
            }
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun bundledBaseIsVerifiedBeforeWritingAndReusedOffline() = runBlocking {
        MockWebServer().use { server ->
            val cache = cache(server)
            assertTrue(runCatching { cache.verifiedFile { "wrong".toByteArray() } }.isFailure)
            assertFalse(cache.file.exists())
            val verified = cache.verifiedFile { "base".toByteArray() }
            assertFalse(verified.canWrite())
            assertEquals(verified, cache.verifiedFile { error("Unexpected second read") })
            assertEquals(0, server.requestCount)
            check(verified.setWritable(true))
        }
    }
}
