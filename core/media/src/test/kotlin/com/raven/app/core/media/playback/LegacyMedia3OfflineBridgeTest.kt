@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.media.MediaDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacyMedia3OfflineBridgeTest {

    private class FakeLegacyStore : LegacySimpleCacheStore {
        val entries = linkedMapOf<String, LegacyOfflineVideoDescriptor>()
        var lastRemovedKey: String? = null
        var openedSpecCount: Int = 0

        override fun probe(cacheKey: String, sourceRoot: String): LegacyOfflineVideoDescriptor? =
            entries[cacheKey]

        override fun openReadOnlySpec(cacheKey: String, sourceRoot: String): LegacyOfflinePlaybackSpec? {
            val descriptor = entries[cacheKey] ?: return null
            openedSpecCount++
            val dummyFactory = DataSource.Factory {
                object : DataSource {
                    override fun addTransferListener(transferListener: androidx.media3.datasource.TransferListener) = Unit
                    override fun open(dataSpec: DataSpec): Long = 0L
                    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = -1
                    override fun getUri(): android.net.Uri? = null
                    override fun close() = Unit
                }
            }
            return if (descriptor.isHls) {
                LegacyOfflinePlaybackSpec(
                    cacheKey = cacheKey,
                    uri = descriptor.hlsManifestUri.orEmpty(),
                    isHls = true,
                    dataSourceFactory = dummyFactory,
                    hlsDataSourceFactory = { dummyFactory.createDataSource() },
                )
            } else {
                LegacyOfflinePlaybackSpec(
                    cacheKey = cacheKey,
                    uri = "${LegacyMedia3OfflineBridge.LEGACY_CACHE_URI_PREFIX}$cacheKey",
                    isHls = false,
                    dataSourceFactory = dummyFactory,
                    hlsDataSourceFactory = null,
                )
            }
        }

        override fun removeDownload(cacheKey: String) {
            lastRemovedKey = cacheKey
            entries.remove(cacheKey)
        }

        override fun openOfflineMp4Preview(cacheKey: String, sourceRoot: String): MediaDataSource? = null
    }

    @Test
    fun probeOpenReadOnlyAndDeleteCoverMp4HlsAndMissingKeys() {
        val store = FakeLegacyStore()
        store.entries["mp4-1"] = LegacyOfflineVideoDescriptor(
            cacheKey = "mp4-1",
            sourceRoot = "/storage/private",
            isHls = false,
            hlsManifestUri = null,
            contentLengthBytes = 1024L * 1024L,
        )
        store.entries["hls-1"] = LegacyOfflineVideoDescriptor(
            cacheKey = "hls-1",
            sourceRoot = "/storage/shared",
            isHls = true,
            hlsManifestUri = "https://cdn.example.invalid/master.m3u8",
            contentLengthBytes = 0L,
        )
        val bridge = LegacyMedia3OfflineBridge(store)

        assertNull(bridge.probe("  "))
        assertNull(bridge.probe("missing"))

        val mp4Desc = bridge.probe("mp4-1")
        assertNotNull(mp4Desc)
        assertFalse(mp4Desc?.isHls == true)
        val mp4Spec = bridge.openReadOnlyPlayback("mp4-1")
        assertNotNull(mp4Spec)
        assertEquals("raven-legacy-cache:///mp4-1", mp4Spec?.uri)
        assertNull(mp4Spec?.hlsDataSourceFactory)
        assertEquals("mp4-1", LegacyMedia3OfflineBridge.parseLegacyCacheKey(mp4Spec?.uri.orEmpty()))

        val hlsSpec = bridge.openReadOnlyPlayback("hls-1")
        assertNotNull(hlsSpec)
        assertTrue(hlsSpec?.isHls == true)
        assertNotNull(hlsSpec?.hlsDataSourceFactory)
        assertEquals("https://cdn.example.invalid/master.m3u8", hlsSpec?.uri)

        assertTrue(bridge.deleteLegacyVideo("mp4-1"))
        assertEquals("mp4-1", store.lastRemovedKey)
        assertNull(bridge.probe("mp4-1"))
        assertFalse(bridge.deleteLegacyVideo(""))
    }

    @Test
    fun proxyLoopbackGuardAllowsOnlyLoopback127001WithValidPortAndDetectsHls() {
        assertTrue(ProxyLoopbackDataSourceFactory.isLoopbackProxyUrl("http://127.0.0.1:41234/stream/abc?token=123"))
        assertTrue(ProxyLoopbackDataSourceFactory.isLoopbackProxyUrl("http://127.0.0.1:8080/hls/master.m3u8?token=xyz"))

        assertFalse(ProxyLoopbackDataSourceFactory.isLoopbackProxyUrl("https://127.0.0.1:8080/stream/abc"))
        assertFalse(ProxyLoopbackDataSourceFactory.isLoopbackProxyUrl("http://127.0.0.2:8080/stream/abc"))
        assertFalse(ProxyLoopbackDataSourceFactory.isLoopbackProxyUrl("https://cdn.example.invalid/video.mp4"))
        assertFalse(ProxyLoopbackDataSourceFactory.isLoopbackProxyUrl("http://127.0.0.1/stream/abc"))
        assertFalse(ProxyLoopbackDataSourceFactory.isLoopbackProxyUrl("not a url"))

        assertTrue(ProxyLoopbackDataSourceFactory.looksLikeHls("http://127.0.0.1:8080/hls/index.m3u8?token=abc"))
        assertFalse(ProxyLoopbackDataSourceFactory.looksLikeHls("http://127.0.0.1:8080/stream/video.mp4?ext=.m3u8"))
    }
}
