package com.raven.app.core.media.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SrBitmapCacheAndroidTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val cache = SrBitmapCache(context)
    private val createdKeys = mutableListOf<String>()

    private fun testKey(suffix: String): String =
        cache.key("test-site-${UUID.randomUUID()}", "media-$suffix", 1, false, "sr-test", 2)
            .also { createdKeys += it }

    @After
    fun tearDown() = runBlocking {
        createdKeys.forEach { cache.remove(it) }
    }

    @Test
    fun enforcesPixelBudgetAcrossMemoryAndDiskWithoutOverwritingHigherResolution() = runBlocking {
        val key = testKey("hd-2000x3200")
        val hdBitmap = Bitmap.createBitmap(2000, 3200, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.DKGRAY)
        }
        cache.put(key, hdBitmap, interactive = false)
        cache.awaitPendingWrites()

        // Memory-only lookup under 6M budget must miss without recycling the shared HD bitmap.
        assertNull(cache.get(key, memoryOnly = true, maxPixels = 6_000_000L))
        assertFalse(hdBitmap.isRecycled)

        // Allowing disk read under 6M budget must return a sampled bitmap within budget,
        // and must NOT overwrite the 2000x3200 bitmap in memory cache.
        val sampledFromDisk = cache.get(key, memoryOnly = false, maxPixels = 6_000_000L)
        assertNotNull(sampledFromDisk)
        val sampledPixels = sampledFromDisk!!.width.toLong() * sampledFromDisk.height.toLong()
        assertTrue("Sampled pixels $sampledPixels exceeded 6M", sampledPixels in 1..6_000_000L)
        val memAfterSample = cache.get(key, memoryOnly = true, maxPixels = 16_000_000L)
        assertEquals(2000, memAfterSample?.width)
        assertEquals(3200, memAfterSample?.height)

        // Fresh cache instance reading from disk under 6M budget samples down and does not pollute memory.
        val fresh = SrBitmapCache(context)
        val freshSampled = fresh.get(key, memoryOnly = false, maxPixels = 6_000_000L)
        assertNotNull(freshSampled)
        assertTrue(freshSampled!!.width.toLong() * freshSampled.height.toLong() <= 6_000_000L)
        assertNull(fresh.get(key, memoryOnly = true, maxPixels = 16_000_000L))

        // Restoring 16M budget reads back the full 2000x3200 disk entry.
        val restored = fresh.get(key, memoryOnly = false, maxPixels = 16_000_000L)
        assertNotNull(restored)
        assertEquals(2000, restored?.width)
        assertEquals(3200, restored?.height)

        // Writing a smaller split-screen bitmap must not overwrite the HD memory or disk entry.
        val smallBitmap = Bitmap.createBitmap(1000, 1600, Bitmap.Config.ARGB_8888)
        cache.put(key, smallBitmap, interactive = false)
        cache.awaitPendingWrites()
        assertEquals(2000, cache.get(key, memoryOnly = true, maxPixels = 16_000_000L)?.width)
        val verifyDisk = SrBitmapCache(context).get(key, memoryOnly = false, maxPixels = 16_000_000L)
        assertEquals(2000, verifyDisk?.width)
        assertEquals(3200, verifyDisk?.height)

        // Force reload (remove) allows replacing with a new resolution.
        cache.remove(key)
        cache.put(key, smallBitmap, interactive = false)
        cache.awaitPendingWrites()
        val replaced = SrBitmapCache(context).get(key, memoryOnly = false, maxPixels = 16_000_000L)
        assertEquals(1000, replaced?.width)
        assertEquals(1600, replaced?.height)
    }

    @Test
    fun handlesOddDimensionsAndCorruptedFilesSafely() = runBlocking {
        val oddKey = testKey("odd-2001x3201")
        val oddBitmap = Bitmap.createBitmap(2001, 3201, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.BLUE)
        }
        cache.put(oddKey, oddBitmap, interactive = false)
        cache.awaitPendingWrites()
        val freshOdd = SrBitmapCache(context).get(oddKey, memoryOnly = false, maxPixels = 6_000_000L)
        assertNotNull(freshOdd)
        assertTrue(freshOdd!!.width.toLong() * freshOdd.height.toLong() <= 6_000_000L)

        val corruptKey = testKey("corrupt")
        val corruptFile = cache.fileFor(corruptKey)
        corruptFile.parentFile?.mkdirs()
        corruptFile.writeBytes(byteArrayOf(1, 2, 3, 4, 5))
        assertNull(SrBitmapCache(context).get(corruptKey, memoryOnly = false, maxPixels = 16_000_000L))
    }

    @Test
    fun concurrentLargeAndSmallWritesKeepTheLargeBitmapInMemoryAndOnDisk() = runBlocking {
        val key = testKey("concurrent")
        val large = Bitmap.createBitmap(1200, 1600, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        val small = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        val first = Thread { runBlocking { cache.put(key, large, interactive = false) } }
        val second = Thread { runBlocking { cache.put(key, small, interactive = false) } }
        first.start(); second.start(); first.join(); second.join()
        cache.awaitPendingWrites()

        val memory = cache.get(key, memoryOnly = true, maxPixels = 16_000_000L)
        assertEquals(1200, memory?.width)
        val disk = SrBitmapCache(context).get(key, memoryOnly = false, maxPixels = 16_000_000L)
        assertEquals(1200, disk?.width)
        assertEquals(1600, disk?.height)
    }

    @Test
    fun removeWinsOverALateCompressionQueuedBeforeIt() = runBlocking {
        val key = testKey("late-write")
        val bitmap = Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }
        cache.put(key, bitmap, interactive = false)
        cache.awaitPendingWrites()
        assertTrue(cache.fileFor(key).isFile)

        // A remove immediately after the put bumps the per-key generation; a writer that had not yet
        // acquired the single writer slot must drop its compressed copy instead of reviving the file.
        val late = Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888)
        cache.put(key, late, interactive = false)
        cache.remove(key)
        cache.awaitPendingWrites()
        assertFalse(cache.fileFor(key).exists())
        assertNull(cache.get(key, memoryOnly = true))
    }

    @Test
    fun recycledOrOddBitmapNeverThrowsFromTheAsyncWriter() = runBlocking {
        val key = testKey("recycled")
        val recycled = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { recycle() }
        cache.put(key, recycled, interactive = false)
        cache.awaitPendingWrites()
        assertFalse(cache.fileFor(key).exists())
        // The cache scope must still accept subsequent healthy writes after the skipped one.
        val healthy = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.YELLOW) }
        cache.put(key, healthy, interactive = false)
        cache.awaitPendingWrites()
        assertTrue(cache.fileFor(key).isFile)
    }
}
