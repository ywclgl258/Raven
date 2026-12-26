package com.raven.app.core.media.reader

import android.content.ComponentCallbacks2
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM unit tests cannot instantiate [SrBitmapCache]: it is built on `android.util.LruCache`,
 * whose android.jar stub keeps nothing in `unitTests.isReturnDefaultValues` mode, and on
 * `BitmapFactory`/`Bitmap` stubs that always decode to null. The concurrency, generation-fencing
 * and fault-containment paths are therefore covered on-device by
 * `core/media/src/androidTest/.../SrBitmapCacheAndroidTest.kt`. This JVM test pins the pure
 * pixel-budget policy that [SrBitmapCache] delegates to [ImageStructureValidator].
 */
class SrBitmapCacheTest {
    @Test
    fun pixelBudgetSamplingMatchesTheCacheContract() = runBlocking {
        assertEquals(1, ImageStructureValidator.computeInSampleSize(2000, 3200, 16_000_000L))
        assertEquals(2, ImageStructureValidator.computeInSampleSize(2000, 3200, 6_000_000L))
        val sampled = 1000L * 1600L
        assertTrue(sampled <= 6_000_000L)
    }

    @Test
    fun memoryBudgetScalesDownOnLowRamDevices() {
        assertEquals(16 * 1024 * 1024, SrBitmapCache.defaultMemoryBudgetBytes(isLowRamDevice = true))
        assertEquals(48 * 1024 * 1024, SrBitmapCache.defaultMemoryBudgetBytes(isLowRamDevice = false))
    }

    @Test
    fun trimActiveMemoryIsSafeWhenNoInstanceRegistered() {
        @Suppress("DEPRECATION") // Older Android versions still deliver this memory pressure level.
        SrBitmapCache.trimActiveMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
        SrBitmapCache.trimActiveMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
    }
}
