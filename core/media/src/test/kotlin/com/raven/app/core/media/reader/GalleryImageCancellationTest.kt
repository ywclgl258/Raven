package com.raven.app.core.media.reader

import com.raven.app.core.network.RavenHttpClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class GalleryImageCancellationTest {
    @Test
    fun cancellationClosesTheCallWhileReadingItsBody() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("image bytes").setBodyDelay(20, TimeUnit.SECONDS))
            val client = RavenHttpClient(readTimeoutMillis = 25_000)
            val call = client.open(Request.Builder().url(server.url("/image")).build())
            val reading = CompletableDeferred<Unit>()
            val finished = CompletableDeferred<Unit>()

            val image = launch {
                call.consumeResponse { response ->
                    try {
                        reading.complete(Unit)
                        response.body.string()
                    } finally {
                        finished.complete(Unit)
                    }
                }
            }
            withTimeout(5_000L) { reading.await() }
            image.cancelAndJoin()
            withTimeout(5_000L) { finished.await() }
            assertTrue(call.isCanceled())
        }
    }
}
