package com.raven.app.core.network

import android.content.Context
import android.os.Build
import android.util.Size
import coil3.ImageLoader
import coil3.Uri
import coil3.asImage
import coil3.decode.DecodeResult
import coil3.decode.DecodeUtils
import coil3.decode.Decoder
import coil3.disk.DiskCache
import coil3.fetch.SourceFetchResult
import coil3.getExtra
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.intercept.Interceptor
import coil3.memory.MemoryCache
import coil3.network.DeDupeConcurrentRequestStrategy
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageResult
import coil3.request.Options
import coil3.request.allowHardware
import coil3.request.maxBitmapSize
import coil3.util.component1
import coil3.util.component2
import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.sitespi.SiteAuthCancelledException
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteRequestKind
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.File
import java.io.IOException

/**
 * Coil 3 [Interceptor] that injects per-site `User-Agent`, `Referer`, browser image headers,
 * non-sensitive plugin headers, and site-partitioned memory/disk cache keys onto every HTTP image request.
 *
 * Removes credential headers before the request enters the dedicated image transport.
 */
class SiteImageHeadersInterceptor(
    private val siteRegistryProvider: () -> SiteRegistry,
) : Interceptor {

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val request = chain.request
        val urlString = when (val data = request.data) {
            is String -> data
            is Uri -> data.toString()
            else -> return chain.proceed()
        }
        val isHttp = urlString.startsWith("https://", ignoreCase = true) ||
            urlString.startsWith("http://", ignoreCase = true)
        if (!isHttp) {
            return chain.proceed()
        }

        val host = UrlSanitizer.extractHost(urlString).orEmpty()
        val registry = siteRegistryProvider()
        val explicitSiteId = request.getExtra(RavenImageExtras.SiteIdKey)
        val plugin: SitePlugin? = explicitSiteId?.let { registry.record(it) }
            ?: host.takeIf { it.isNotEmpty() }?.let { registry.findForMediaHost(it) }
        val descriptor = plugin?.descriptor

        val partitionId = explicitSiteId?.value ?: plugin?.id?.value ?: SitePartitionedUriKeyer.GLOBAL_PARTITION
        val partitionedKey = "$partitionId|$urlString"

        val existingHeaders = request.httpHeaders
        val headersBuilder = NetworkHeaders.Builder()
        copySanitizedHeaders(existingHeaders, headersBuilder)
        if (explicitSiteId != null) {
            headersBuilder.set(INTERNAL_SITE_ID_HEADER, explicitSiteId.value)
        }
        val setIfMissing: (String, String) -> Unit = { name, value ->
            if (value.isNotBlank() && existingHeaders.get(name) == null) {
                headersBuilder.set(name, value)
            }
        }
        val userAgent = descriptor?.networkProfile?.userAgent?.takeIf { it.isNotBlank() }
            ?: SiteNetworkProfile.DEFAULT_MOBILE_UA
        setIfMissing("User-Agent", userAgent)
        if (plugin != null && descriptor != null) {
            applyBrowserImageHeaders(setIfMissing, existingHeaders, descriptor, host, plugin.hostRouter.diagnostics().activeHost)
            applyPluginHeaders(setIfMissing, plugin, urlString, host)
        }

        val updatedRequest = request.newBuilder()
            .httpHeaders(headersBuilder.build())
            .apply {
                if (request.memoryCacheKey == null) memoryCacheKey(partitionedKey)
                if (request.diskCacheKey == null) diskCacheKey(partitionedKey)
            }
            .build()

        return chain.withRequest(updatedRequest).proceed()
    }

    /** Copies caller headers except credentials and the internal site id marker. */
    private fun copySanitizedHeaders(existing: NetworkHeaders, target: NetworkHeaders.Builder) {
        for ((name, values) in existing.asMap()) {
            if (isReservedHeader(name)) continue
            for (value in values) {
                target.add(name, value)
            }
        }
    }

    /** Browser-shaped image headers (Accept / Sec-Fetch-*) for the resolved site. */
    private fun applyBrowserImageHeaders(
        setIfMissing: (String, String) -> Unit,
        existing: NetworkHeaders,
        descriptor: SiteDescriptor,
        host: String,
        activeHost: String? = null,
    ) {
        val resolvedReferer = BrowserHeaders.resolveReferer(descriptor, SiteRequestKind.IMAGE, activeHost)
        if (resolvedReferer != null) {
            setIfMissing("Referer", resolvedReferer)
        }
        setIfMissing("Accept", BrowserHeaders.ACCEPT_IMAGE)
        setIfMissing("Accept-Language", BrowserHeaders.ACCEPT_LANGUAGE)
        setIfMissing("Sec-Fetch-Dest", "image")
        setIfMissing("Sec-Fetch-Mode", "no-cors")
        val effectiveReferer = existing.get("Referer") ?: resolvedReferer
        setIfMissing("Sec-Fetch-Site", BrowserHeaders.resolveFetchSite(descriptor, host, effectiveReferer))
    }

    /** Plugin-decorated + media-transport headers, credential headers stripped. */
    private fun applyPluginHeaders(
        setIfMissing: (String, String) -> Unit,
        plugin: SitePlugin,
        urlString: String,
        host: String,
    ) {
        val siteReq = SiteHttpRequest(
            url = urlString,
            siteId = plugin.id,
            method = SiteHttpMethod.GET,
            kind = SiteRequestKind.IMAGE,
        )
        for ((name, value) in decorateHeaders(plugin, siteReq, host)) {
            if (!isReservedHeader(name)) setIfMissing(name, value)
        }
        for ((name, value) in plugin.mediaTransportHook.extraMediaHeaders(urlString)) {
            if (!isReservedHeader(name)) setIfMissing(name, value)
        }
    }

    private fun decorateHeaders(
        plugin: SitePlugin,
        request: SiteHttpRequest,
        host: String,
    ): Map<String, String> = try {
        plugin.authProvider.decorateRequestHeaders(request, host)
    } catch (e: SiteAuthCancelledException) {
        throw e
    } catch (e: SiteException.Cancelled) {
        throw SiteAuthCancelledException(e.message.orEmpty(), siteId = e.siteId ?: plugin.id)
    } catch (e: SiteException) {
        throw IOException(e.message.orEmpty(), e)
    }

    private fun isReservedHeader(name: String): Boolean =
        CrossHostCredentialGuardInterceptor.isCredentialHeader(name) ||
            name.equals(INTERNAL_SITE_ID_HEADER, true)

    internal companion object {
        const val INTERNAL_SITE_ID_HEADER: String = "X-Raven-Site-Id"
    }
}

/**
 * Builds Raven's single global Coil 3 [ImageLoader], replacing R34V's 19-instance `ImageLoader` map.
 *
 * Uses the shared `IMAGE` [RavenHttpClient], [SiteImageHeadersInterceptor], site-partitioned keyers,
 * 48 MiB memory cache, 64 MiB disk cache (`cacheDir/coil-covers`), and API-appropriate GIF decoder.
 */
class RavenImageLoaderFactory(
    private val context: Context,
    private val imageHttpClient: RavenHttpClient,
    private val siteRegistryProvider: () -> SiteRegistry,
    private val memoryCacheBytes: Long = DEFAULT_MEMORY_CACHE_BYTES,
    private val diskCacheBytes: Long = DEFAULT_DISK_CACHE_BYTES,
    private val originCalls: (RavenHttpClient) -> RavenHttpClient = { it },
    private val imageLoadStats: ImageLoadStats? = null,
) {
    @OptIn(coil3.annotation.ExperimentalCoilApi::class)
    fun create(): ImageLoader {
        val appContext = context.applicationContext
        val imageOriginCalls = originCalls(imageHttpClient)
        return ImageLoader.Builder(appContext)
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizeBytes(memoryCacheBytes)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(appContext.cacheDir, COVER_DISK_CACHE_DIR).toOkioPath())
                    .maxSizeBytes(diskCacheBytes)
                    .build()
            }
            .components {
                add(SiteImageHeadersInterceptor(siteRegistryProvider))
                add(SitePartitionedUriKeyer(siteRegistryProvider), Uri::class)
                add(SitePartitionedStringKeyer(siteRegistryProvider), String::class)
                add(
                    coil3.network.NetworkFetcher.Factory(
                        networkClient = { RustCoilNetworkClient(imageLoadStats = imageLoadStats) { imageOriginCalls } },
                        cacheStrategy = { NoFailureCacheStrategy },
                        concurrentRequestStrategy = ::DeDupeConcurrentRequestStrategy,
                    ),
                )
                add(AvifCoilDecoderFactory())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    add(AnimatedImageDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
            }
            .build()
    }

    companion object {
        const val COVER_DISK_CACHE_DIR: String = "coil-covers"
        const val DEFAULT_MEMORY_CACHE_BYTES: Long = 48L * 1024 * 1024
        const val DEFAULT_DISK_CACHE_BYTES: Long = 64L * 1024 * 1024

        private const val MIB: Long = 1024L * 1024L
        private const val GIB: Long = 1024L * MIB

        fun resolveMemoryCacheBytes(memoryClassMb: Int, isLowRamDevice: Boolean): Long = when {
            isLowRamDevice || memoryClassMb < 256 -> 48L * MIB
            memoryClassMb < 384 -> 64L * MIB
            memoryClassMb < 512 -> 96L * MIB
            else -> 128L * MIB
        }

        fun resolveDiskCacheBytes(usableSpaceBytes: Long): Long = when {
            usableSpaceBytes < GIB -> 64L * MIB
            usableSpaceBytes < 4L * GIB -> 128L * MIB
            else -> 192L * MIB
        }
    }
}

@OptIn(coil3.annotation.ExperimentalCoilApi::class)
private class AvifCoilDecoderFactory : Decoder.Factory {
    override fun create(result: SourceFetchResult, options: Options, imageLoader: ImageLoader): Decoder? {
        if (!AvifBitmapDecoder.matches(result.source.source())) return null
        return Decoder {
            val requestedSize: (Int, Int) -> Size = { width, height ->
                val (dstWidth, dstHeight) = DecodeUtils.computeDstSize(
                    width, height, options.size, options.scale, options.maxBitmapSize,
                )
                val scale = DecodeUtils.computeSizeMultiplier(
                    width, height, dstWidth, dstHeight, options.scale, options.maxBitmapSize,
                ).coerceIn(0.0, 1.0)
                Size((width * scale).toInt().coerceAtLeast(1), (height * scale).toInt().coerceAtLeast(1))
            }
            val allowHardware = options.allowHardware
            val decoded = result.source.use { imageSource ->
                val diskFile = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    imageSource.fileSystem == FileSystem.SYSTEM
                ) {
                    imageSource.fileOrNull()?.toFile()
                } else {
                    null
                }
                if (diskFile != null) {
                    AvifBitmapDecoder.decode(
                        file = diskFile,
                        maxBytes = MAX_ENCODED_BYTES,
                        maxPixels = MAX_COVER_PIXELS,
                        allowHardware = allowHardware,
                        requestedSize = requestedSize,
                    )
                } else {
                    AvifBitmapDecoder.decode(
                        source = imageSource.source(),
                        maxBytes = MAX_ENCODED_BYTES,
                        maxPixels = MAX_COVER_PIXELS,
                        allowHardware = allowHardware,
                        requestedSize = requestedSize,
                    )
                }
            } ?: throw IOException("AVIF cover is invalid or exceeds the decode limits")
            DecodeResult(decoded.bitmap.asImage(), decoded.isSampled)
        }
    }

    private companion object {
        const val MAX_ENCODED_BYTES = 24L * 1024 * 1024
        const val MAX_COVER_PIXELS = 2_000_000L
    }
}
