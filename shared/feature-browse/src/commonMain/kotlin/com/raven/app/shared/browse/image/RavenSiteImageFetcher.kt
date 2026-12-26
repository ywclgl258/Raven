package com.raven.app.shared.browse.image

import coil3.ImageLoader
import coil3.PlatformContext
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.key.Keyer
import coil3.request.Options
import com.raven.app.shared.bridge.RavenCoreBridge
import okio.Buffer

/** Fetches raw encoded image bytes for a site-partitioned [RavenSiteImageRequest]. */
fun interface RavenImageBytesLoader {
    suspend fun fetchBytes(request: RavenSiteImageRequest): ByteArray
}

/** Optional validation/unscrambling stage executed on raw image bytes before decoding. */
fun interface RavenImagePostProcessor {
    fun process(request: RavenSiteImageRequest, rawBytes: ByteArray): Pair<ByteArray, String?>
}

/**
 * Validates raw image bytes via [RavenCoreBridge] and unscrambles JM-sliced images when both
 * `jmChapterId` and `jmFilenameStem` are present on the request.
 */
class BridgeImagePostProcessor(
    private val bridge: RavenCoreBridge,
) : RavenImagePostProcessor {
    override fun process(
        request: RavenSiteImageRequest,
        rawBytes: ByteArray,
    ): Pair<ByteArray, String?> {
        val validation = bridge.validateImageBytes(rawBytes)
        val chapterId = request.jmChapterId
        val filenameStem = request.jmFilenameStem
        if (chapterId != null && !filenameStem.isNullOrBlank()) {
            val unscrambled = bridge.unscrambleJmImage(
                bytes = rawBytes,
                chapterId = chapterId,
                filenameStem = filenameStem,
            )
            return unscrambled to "image/png"
        }
        return rawBytes to validation.mimeType
    }
}

/**
 * Strictly partitions Coil 3 memory/disk cache keys by `<siteId>|<url>`.
 */
class RavenSiteImageKeyer : Keyer<RavenSiteImageRequest> {
    override fun key(data: RavenSiteImageRequest, options: Options): String =
        ravenImageCacheKey(data.siteId, data.url)
}

/**
 * Custom Coil 3 fetcher delegating transport to [RavenImageBytesLoader] and optional
 * validation/unscrambling to [RavenImagePostProcessor].
 */
class RavenSiteImageFetcher(
    private val request: RavenSiteImageRequest,
    private val options: Options,
    private val loader: RavenImageBytesLoader,
    private val postProcessor: RavenImagePostProcessor? = null,
) : Fetcher {
    override suspend fun fetch(): FetchResult {
        val rawBytes = loader.fetchBytes(request)
        val (bytes, mimeType) = postProcessor?.process(request, rawBytes) ?: (rawBytes to null)
        val buffer = Buffer().write(bytes)
        return SourceFetchResult(
            source = ImageSource(source = buffer, fileSystem = options.fileSystem),
            mimeType = mimeType,
            dataSource = DataSource.NETWORK,
        )
    }

    class Factory(
        private val loader: RavenImageBytesLoader,
        private val postProcessor: RavenImagePostProcessor? = null,
    ) : Fetcher.Factory<RavenSiteImageRequest> {
        override fun create(
            data: RavenSiteImageRequest,
            options: Options,
            imageLoader: ImageLoader,
        ): Fetcher = RavenSiteImageFetcher(
            request = data,
            options = options,
            loader = loader,
            postProcessor = postProcessor,
        )
    }
}

/** Builds a Coil 3 [ImageLoader] registered with [RavenSiteImageKeyer] and [RavenSiteImageFetcher]. */
fun buildRavenImageLoader(
    context: PlatformContext,
    loader: RavenImageBytesLoader,
    postProcessor: RavenImagePostProcessor? = null,
): ImageLoader = ImageLoader.Builder(context)
    .components {
        add(RavenSiteImageKeyer())
        add(RavenSiteImageFetcher.Factory(loader, postProcessor))
    }
    .build()
