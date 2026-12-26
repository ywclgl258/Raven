package com.raven.app.core.network

import com.raven.app.core.common.RustParsers
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import okhttp3.Headers
import okhttp3.MediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import okio.BufferedSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RavenHttpCacheTest {
    @get:Rule
    val temp = TemporaryFolder()

    companion object {
        @JvmStatic
        @BeforeClass
        fun loadNative() {
            assertTrue("Rust host library must load for cache tests", RustParsers.load())
        }
    }

    private fun cacheableHeaders(
        etag: String = "\"v1\"",
        cacheControl: String? = null,
    ): Headers = Headers.Builder()
        .add("ETag", etag)
        .apply { if (cacheControl != null) add("Cache-Control", cacheControl) }
        .build()

    private fun getRequest(url: String): Request = Request.Builder().url(url).build()

    private fun keyOf(url: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(url.toByteArray())
            .joinToString("") { "%02x".format(it) }

    private fun setKeyMtime(dir: File, url: String, millis: Long) {
        val key = keyOf(url)
        File(dir, "$key.meta").setLastModified(millis)
        File(dir, "$key.body").setLastModified(millis)
    }

    @Test
    fun putAndGetRoundtrip() {
        val cache = RavenHttpCache(temp.newFolder(), 1L shl 20)
        val request = getRequest("https://example.com/a")
        val headers = cacheableHeaders(cacheControl = "max-age=60")
        cache.put(request, 200, Protocol.HTTP_2, headers, 10L, 20L, "hello".toByteArray())

        val hit = checkNotNull(cache.get(request))
        assertEquals(200, hit.code)
        assertEquals("h2", hit.protocol)
        assertEquals(10L, hit.sentAtMs)
        assertEquals(20L, hit.receivedAtMs)
        assertEquals("\"v1\"", hit.headers["ETag"])
        assertEquals("max-age=60", hit.headers["Cache-Control"])
        assertEquals("hello", hit.body.toString(Charsets.UTF_8))
    }

    @Test
    fun overwriteSameKeyReplacesBodyAndMeta() {
        val dir = temp.newFolder()
        val cache = RavenHttpCache(dir, 1L shl 20)
        val request = getRequest("https://example.com/a")
        cache.put(request, 200, Protocol.HTTP_1_1, cacheableHeaders("\"v1\""), 10L, 20L, "first".toByteArray())
        cache.put(request, 200, Protocol.HTTP_1_1, cacheableHeaders("\"v2\""), 30L, 40L, "second".toByteArray())

        val hit = checkNotNull(cache.get(request))
        assertEquals("second", hit.body.toString(Charsets.UTF_8))
        assertEquals("\"v2\"", hit.headers["ETag"])
        assertEquals(30L, hit.sentAtMs)
        assertEquals(40L, hit.receivedAtMs)
        assertEquals(2, dir.listFiles().orEmpty().count { it.isFile })
    }

    @Test
    fun rejectsUncacheableResponses() {
        val cache = RavenHttpCache(temp.newFolder(), 1L shl 20)

        val noStoreRequest = Request.Builder()
            .url("https://example.com/no-store-request")
            .header("Cache-Control", "no-store")
            .build()
        cache.put(noStoreRequest, 200, Protocol.HTTP_1_1, cacheableHeaders(), 0L, 0L, "x".toByteArray())
        assertNull(cache.get(noStoreRequest))

        val privateRequest = getRequest("https://example.com/private")
        val privateHeaders = Headers.Builder()
            .add("ETag", "\"v1\"")
            .add("Cache-Control", "private, max-age=60")
            .build()
        cache.put(privateRequest, 200, Protocol.HTTP_1_1, privateHeaders, 0L, 0L, "x".toByteArray())
        assertNull(cache.get(privateRequest))

        val noStoreResponse = getRequest("https://example.com/no-store-response")
        val noStoreHeaders = Headers.Builder()
            .add("ETag", "\"v1\"")
            .add("Cache-Control", "no-store")
            .build()
        cache.put(noStoreResponse, 200, Protocol.HTTP_1_1, noStoreHeaders, 0L, 0L, "x".toByteArray())
        assertNull(cache.get(noStoreResponse))

        val notOk = getRequest("https://example.com/404")
        cache.put(notOk, 404, Protocol.HTTP_1_1, cacheableHeaders(), 0L, 0L, "x".toByteArray())
        assertNull(cache.get(notOk))

        val post = Request.Builder()
            .url("https://example.com/post")
            .post(ByteArray(0).toRequestBody())
            .build()
        cache.put(post, 200, Protocol.HTTP_1_1, cacheableHeaders(), 0L, 0L, "x".toByteArray())
        assertNull(cache.get(post))

        val noValidator = getRequest("https://example.com/no-validator")
        cache.put(noValidator, 200, Protocol.HTTP_1_1, Headers.headersOf("X-Test", "1"), 0L, 0L, "x".toByteArray())
        assertNull(cache.get(noValidator))

        assertTrue(cache.isCacheable(getRequest("https://example.com/ok"), 200, cacheableHeaders()))
        assertFalse(cache.isCacheable(post, 200, cacheableHeaders()))
    }

    @Test
    fun isFreshAndRevalidatedMerge() {
        val cache = RavenHttpCache(temp.newFolder(), 1L shl 20)
        val request = getRequest("https://example.com/fresh")
        val headers = Headers.Builder()
            .add("ETag", "\"v1\"")
            .add("Cache-Control", "max-age=60")
            .add("Content-Length", "4")
            .add("X-Old", "old")
            .build()
        cache.put(request, 200, Protocol.HTTP_1_1, headers, 1_000L, 1_000L, "body".toByteArray())
        val entry = checkNotNull(cache.get(request))

        assertTrue(entry.isFresh(60_999L, request))
        assertFalse(entry.isFresh(61_000L, request))
        val noCache = request.newBuilder().header("Cache-Control", "no-cache").build()
        assertFalse(entry.isFresh(1_001L, noCache))
        val maxAgeFive = request.newBuilder().header("Cache-Control", "max-age=5").build()
        assertTrue(entry.isFresh(5_999L, maxAgeFive))
        assertFalse(entry.isFresh(6_000L, maxAgeFive))

        val network = Headers.Builder()
            .add("content-length", "0")
            .add("ETag", "\"v2\"")
            .add("X-New", "new")
            .build()
        val merged = cache.mergeRevalidated(entry, network)
        assertEquals("\"v2\"", merged["ETag"])
        assertEquals("new", merged["X-New"])
        assertEquals("old", merged["X-Old"])
        assertEquals("4", merged["Content-Length"])
    }

    @Test
    fun lruTrimDeletesOldestGroupByMtime() {
        val probeDir = temp.newFolder("probe")
        val probe = RavenHttpCache(probeDir, 1L shl 20)
        val headers = cacheableHeaders()
        val body = ByteArray(100) { it.toByte() }
        val a = getRequest("https://example.com/a")
        val b = getRequest("https://example.com/b")
        val c = getRequest("https://example.com/c")
        probe.put(a, 200, Protocol.HTTP_1_1, headers, 0L, 0L, body)
        probe.put(b, 200, Protocol.HTTP_1_1, headers, 0L, 0L, body)
        val twoEntries = probeDir.listFiles().orEmpty().sumOf { it.length() }

        val dir = temp.newFolder("trim")
        val cache = RavenHttpCache(dir, twoEntries + 10L)
        cache.put(a, 200, Protocol.HTTP_1_1, headers, 0L, 0L, body)
        val now = System.currentTimeMillis()
        setKeyMtime(dir, a.url.toString(), now - 100_000L)
        cache.put(b, 200, Protocol.HTTP_1_1, headers, 0L, 0L, body)
        setKeyMtime(dir, b.url.toString(), now - 50_000L)
        cache.put(c, 200, Protocol.HTTP_1_1, headers, 0L, 0L, body)

        assertNull(cache.get(a))
        assertNotNull(cache.get(b))
        assertNotNull(cache.get(c))
        assertEquals(4, dir.listFiles().orEmpty().count { it.isFile })
    }

    @Test
    fun evictAllRemovesEveryFile() {
        val dir = temp.newFolder()
        val cache = RavenHttpCache(dir, 1L shl 20)
        val headers = cacheableHeaders()
        cache.put(getRequest("https://example.com/a"), 200, Protocol.HTTP_1_1, headers, 0L, 0L, "a".toByteArray())
        cache.put(getRequest("https://example.com/b"), 200, Protocol.HTTP_1_1, headers, 0L, 0L, "b".toByteArray())
        assertEquals(4, dir.listFiles().orEmpty().count { it.isFile })

        cache.evictAll()
        assertEquals(0, dir.listFiles().orEmpty().count { it.isFile })
        assertNull(cache.get(getRequest("https://example.com/a")))
    }

    @Test
    fun corruptLegacyMetaIsDeletedAndReportedAsMiss() {
        val dir = temp.newFolder()
        val cache = RavenHttpCache(dir, 1L shl 20)
        val url = "https://example.com/legacy"
        val request = getRequest(url)
        cache.put(request, 200, Protocol.HTTP_1_1, cacheableHeaders(), 10L, 20L, "body".toByteArray())
        val key = keyOf(url)
        val meta = File(dir, "$key.meta")
        val body = File(dir, "$key.body")

        val legacy = ByteArrayOutputStream().also { bytes ->
            DataOutputStream(bytes).use { data ->
                data.writeInt(200)
                data.writeUTF("h1")
                data.writeLong(10L)
                data.writeLong(20L)
                data.writeInt(0)
            }
        }.toByteArray()
        meta.writeBytes(legacy)

        assertNull(cache.get(request))
        assertFalse(meta.exists())
        assertFalse(body.exists())
    }

    @Test
    fun maxEntryBytesRespectsHalfMaxAndHardCap() {
        val small = RavenHttpCache(temp.newFolder("small"), 1L shl 20)
        assertEquals(1L shl 19, small.maxEntryBytes)

        val defaultSize = RavenHttpCache(temp.newFolder("default"))
        assertEquals(15L * 1024L * 1024L, defaultSize.maxEntryBytes)
    }

    @Test
    fun concurrentGetPutAndEvictRemainConsistent() {
        val dir = temp.newFolder("concurrent")
        val cache = RavenHttpCache(dir, 8L shl 20)
        val workers = 8
        val iterations = 16
        val pool = Executors.newFixedThreadPool(workers)
        val start = CountDownLatch(1)
        val done = CountDownLatch(workers)
        val failure = AtomicReference<Throwable?>()
        try {
            repeat(workers) { worker ->
                pool.execute {
                    try {
                        start.await(5, TimeUnit.SECONDS)
                        val request = getRequest("https://example.com/stripe/$worker")
                        repeat(iterations) { iter ->
                            val payload = "worker-$worker-iter-$iter"
                            cache.put(
                                request,
                                200,
                                Protocol.HTTP_2,
                                cacheableHeaders("\"$worker-$iter\"", "max-age=60"),
                                iter.toLong(),
                                iter.toLong() + 1L,
                                payload.toByteArray(),
                            )
                            val hit = checkNotNull(cache.get(request)) { "Missing entry for worker $worker iter $iter" }
                            assertEquals(payload, hit.body.toString(Charsets.UTF_8))
                            assertEquals("\"$worker-$iter\"", hit.headers["ETag"])
                        }
                    } catch (error: Throwable) {
                        failure.compareAndSet(null, error)
                    } finally {
                        done.countDown()
                    }
                }
            }
            start.countDown()
            assertTrue(done.await(15, TimeUnit.SECONDS))
            failure.get()?.let { throw it }

            cache.evictAll()
            assertEquals(0, dir.listFiles().orEmpty().count { it.isFile })
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun oversizedContentLengthSkipsCacheWithoutReadingBody() {
        val cache = RavenHttpCache(temp.newFolder("oversized"), RavenHttpCache.DEFAULT_MAX_SIZE_BYTES)
        val unreadBody = object : ResponseBody() {
            override fun contentType(): MediaType? = null
            override fun contentLength(): Long = 16L * 1024L * 1024L
            override fun source(): BufferedSource {
                throw AssertionError("Response body must not be buffered when Content-Length exceeds cache entry limit")
            }
        }
        val client = object : RavenHttpClient(cache = cache) {
            override fun dispatchSingleHop(
                call: RavenHttpCall,
                request: Request,
                body: ByteArray,
                readMs: Int,
                deadlineNanos: Long?,
                allowRedirects: Boolean,
            ): Response = Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("ETag", "\"big\"")
                .header("Content-Length", (16L * 1024L * 1024L).toString())
                .body(unreadBody)
                .build()
        }
        val request = getRequest("https://example.com/large.bin")
        val response = client.open(request).execute()
        assertEquals(200, response.code)
        assertNull(cache.get(request))
    }
}
