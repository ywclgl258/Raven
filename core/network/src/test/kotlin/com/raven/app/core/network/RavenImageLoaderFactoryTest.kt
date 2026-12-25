package com.raven.app.core.network

import org.junit.Assert.assertEquals
import org.junit.Test

class RavenImageLoaderFactoryTest {
    private val mib = 1024L * 1024L
    private val gib = 1024L * mib

    @Test
    fun resolveMemoryCacheBytesSelectsExpectedTiersAndRespectsLowRam() {
        assertEquals(48L * mib, RavenImageLoaderFactory.resolveMemoryCacheBytes(0, isLowRamDevice = false))
        assertEquals(48L * mib, RavenImageLoaderFactory.resolveMemoryCacheBytes(-128, isLowRamDevice = false))
        assertEquals(48L * mib, RavenImageLoaderFactory.resolveMemoryCacheBytes(255, isLowRamDevice = false))
        assertEquals(48L * mib, RavenImageLoaderFactory.resolveMemoryCacheBytes(1024, isLowRamDevice = true))
        assertEquals(64L * mib, RavenImageLoaderFactory.resolveMemoryCacheBytes(256, isLowRamDevice = false))
        assertEquals(64L * mib, RavenImageLoaderFactory.resolveMemoryCacheBytes(383, isLowRamDevice = false))
        assertEquals(96L * mib, RavenImageLoaderFactory.resolveMemoryCacheBytes(384, isLowRamDevice = false))
        assertEquals(96L * mib, RavenImageLoaderFactory.resolveMemoryCacheBytes(511, isLowRamDevice = false))
        assertEquals(128L * mib, RavenImageLoaderFactory.resolveMemoryCacheBytes(512, isLowRamDevice = false))
        assertEquals(128L * mib, RavenImageLoaderFactory.resolveMemoryCacheBytes(1024, isLowRamDevice = false))
    }

    @Test
    fun resolveDiskCacheBytesSelectsExpectedTiers() {
        assertEquals(64L * mib, RavenImageLoaderFactory.resolveDiskCacheBytes(-1L))
        assertEquals(64L * mib, RavenImageLoaderFactory.resolveDiskCacheBytes(0L))
        assertEquals(64L * mib, RavenImageLoaderFactory.resolveDiskCacheBytes(gib - 1L))
        assertEquals(128L * mib, RavenImageLoaderFactory.resolveDiskCacheBytes(gib))
        assertEquals(128L * mib, RavenImageLoaderFactory.resolveDiskCacheBytes(4L * gib - 1L))
        assertEquals(192L * mib, RavenImageLoaderFactory.resolveDiskCacheBytes(4L * gib))
        assertEquals(192L * mib, RavenImageLoaderFactory.resolveDiskCacheBytes(64L * gib))
    }
}
