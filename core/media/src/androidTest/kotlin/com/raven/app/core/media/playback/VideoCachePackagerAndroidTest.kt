@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.media3.database.DatabaseProvider
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.sitespi.SiteRegistry
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import com.raven.app.core.network.RavenHttpClient
import okhttp3.Dns
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VideoCachePackagerAndroidTest {
    @Test fun publicationFailureRetainsLocalSpansAndMakesThePackageRetryable() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File.createTempFile("video-import-", null, context.cacheDir)
        check(root.delete() && root.mkdir())
        val index = object : SQLiteOpenHelper(context, root.resolve("media3.db").path, null, 1), DatabaseProvider {
            override fun onCreate(db: SQLiteDatabase) = Unit
            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
        val transport = MediaTransportDataSourceFactory(
            RavenHttpClient(dns = Dns { throw AssertionError("A cache package attempted a network request") }),
        ) { SiteRegistry(emptyList()) }
        val scope = CoroutineScope(Dispatchers.IO)
        val storage = StorageRootManager(context = null, settingsDataStore = null, privateRootOverride = root)
        try {
            DownloadCaches(context, storage, transport, scope, databaseProvider = index).use { caches ->
                val layout = storage.layout()
                val packager = VideoCachePackager(caches)
                val cache = caches.downloadCache(layout.root.absolutePath)
                val key = "site:media:720p"
                val partKey = "$key|dash|https://fixture.invalid/part.mp4"
                val oldRedirect = "https://fixture.invalid/previous.mp4"
                val newRedirect = "https://fixture.invalid/current.mp4"
                val prior = byteArrayOf(1, 2)
                val hole = requireNotNull(cache.startReadWriteNonBlocking(key, 0L, 2L))
                val local = cache.startFile(key, 0L, 2L)
                try {
                    local.writeBytes(prior)
                    cache.commitFile(local, 2L)
                } finally {
                    cache.releaseHoleSpan(hole)
                }
                cache.applyContentMetadataMutations(key, ContentMetadataMutations().set(ContentMetadata.KEY_REDIRECTED_URI, oldRedirect))

                val payload = File(root, "incoming.part")
                val manifest = VideoCacheManifest(listOf(
                    VideoCacheEntryRecord(key, redirectedUri = newRedirect, spans = listOf(VideoCacheSpanRecord(0L, 4L))),
                    VideoCacheEntryRecord(partKey, spans = listOf(VideoCacheSpanRecord(5L, 2L))),
                ))
                val header = Json.encodeToString(VideoCacheManifest.serializer(), manifest).toByteArray()
                DataOutputStream(payload.outputStream()).use { out ->
                    out.write(ByteArray(8))
                    out.writeInt(header.size)
                    out.write(header)
                    out.write(byteArrayOf(1, 2, 3, 4, 5, 6))
                }

                try {
                    packager.import(payload, key, 6L, layout) {
                        assertTrue(cache.isCached(key, 0L, 4L))
                        throw IOException("download index unavailable")
                    }
                    fail("Expected publication failure")
                } catch (error: IOException) {
                    assertEquals("download index unavailable", error.message)
                }
                assertArrayEquals(prior, local.readBytes())
                assertEquals(oldRedirect, cache.getContentMetadata(key).get(ContentMetadata.KEY_REDIRECTED_URI, ""))
                assertFalse(cache.isCached(key, 2L, 2L))
                assertFalse(cache.isCached(partKey, 5L, 2L))
                assertTrue(root.listFiles().orEmpty().none { it.name.startsWith(".raven-video-import-") })

                assertTrue(packager.import(payload, key, 6L, layout) {
                    assertEquals(6L, it.totalBytes)
                })
                assertTrue(caches.isCached(key, layout.root.absolutePath))
                assertTrue(cache.isCached(partKey, 5L, 2L))
            }
        } finally {
            scope.cancel()
            index.close()
            root.deleteRecursively()
        }
    }
}
