@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.graphics.Bitmap
import android.net.Uri
import androidx.media3.common.util.BitmapLoader
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.google.common.util.concurrent.SettableFuture
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.common.ResponseLimitExceeded
import com.raven.app.core.common.ResponseStreams
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.network.awaitResponse
import com.raven.app.core.network.executePublicCall
import com.raven.app.core.network.forPublicImageRead
import com.raven.app.core.sitespi.SiteRegistry
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import com.raven.app.core.network.RavenHttpCall
import com.raven.app.core.network.RavenHttpClient
import org.koin.core.context.GlobalContext

/** Loads notification and lockscreen artwork through the shared image client or from a local file. */
class RavenMediaBitmapLoader(
    private val imageClient: RavenHttpClient,
    private val siteRegistryProvider: () -> SiteRegistry,
    dispatchers: AppDispatchers = DefaultAppDispatchers(),
    private val maxDimensionPx: Int = DEFAULT_MAX_ARTWORK_DIMENSION_PX,
    private val maxEncodedBytes: Int = DEFAULT_MAX_ARTWORK_ENCODED_BYTES,
    private val timeoutMs: Long = DEFAULT_ARTWORK_TIMEOUT_MS,
    maxCacheEntries: Int = DEFAULT_CACHE_MAX_ENTRIES,
    maxCacheBytes: Int = DEFAULT_CACHE_MAX_BYTES,
) : BitmapLoader {
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)
    private val cache = BoundedArtworkLruCache<String, Bitmap>(
        maxEntries = maxCacheEntries,
        maxBytes = maxCacheBytes,
        sizeOf = { bitmap -> bitmap.allocationByteCount.coerceAtLeast(1) },
    )

    override fun supportsMimeType(mimeType: String): Boolean = isSupportedMediaArtworkMimeType(mimeType)

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> {
        if (data.isEmpty() || data.size > maxEncodedBytes) {
            return Futures.immediateFailedFuture(
                IllegalArgumentException("Artwork byte array is empty or exceeds maxEncodedBytes ($maxEncodedBytes)"),
            )
        }
        return launchBitmap("Artwork byte decode failed") {
            decodeBoundedBitmap(data, maxDimensionPx) ?: throw IOException("Unable to decode media artwork bytes")
        }
    }

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
        val rawUri = tryMediaOperation(LOG_TAG, "Could not read artwork URI", uri::toString).orEmpty()
        val filePath = tryMediaOperation(LOG_TAG, "Could not read artwork URI path") { uri.path }
        val target = resolveArtworkUriTarget(rawUri, fallbackFilePath = filePath)
        if (target is ArtworkUriTarget.Rejected) {
            return Futures.immediateFailedFuture(IllegalArgumentException(target.reason))
        }

        cache.get(rawUri)?.let { cached ->
            if (!cached.isRecycled) return Futures.immediateFuture(cached)
            cache.remove(rawUri)
        }

        return launchBitmap("Artwork load failed") {
            val bytes = withTimeoutOrNull(timeoutMs.coerceAtLeast(MIN_ARTWORK_TIMEOUT_MS)) {
                when (target) {
                    is ArtworkUriTarget.LocalFile -> readLocalArtworkBytes(target.path)
                    is ArtworkUriTarget.Remote -> fetchRemoteArtworkBytes(target.url, target.host)
                    is ArtworkUriTarget.Rejected -> throw IllegalArgumentException(target.reason)
                }
            } ?: throw IOException("Artwork load timed out")
            val bitmap = decodeBoundedBitmap(bytes, maxDimensionPx)
                ?: throw IOException("Unable to decode media artwork from URI")
            if (!bitmap.isRecycled) cache.put(rawUri, bitmap)
            bitmap
        }
    }

    private fun launchBitmap(failureMessage: String, load: suspend () -> Bitmap): ListenableFuture<Bitmap> {
        val future = SettableFuture.create<Bitmap>()
        val job = scope.launch {
            try {
                future.set(load())
            } catch (cancelled: CancellationException) {
                future.cancel(false)
                throw cancelled
            } catch (error: Throwable) {
                RavenLog.w(LOG_TAG, failureMessage, error)
                future.setException(error as? Exception ?: IOException(failureMessage, error))
            }
        }
        future.addListener({ if (future.isCancelled) job.cancel() }, MoreExecutors.directExecutor())
        return future
    }

    /** Clears in-memory artwork when entering strict privacy redaction. */
    fun clearCache() = cache.clear()

    private fun readLocalArtworkBytes(path: String): ByteArray {
        val file = File(path)
        if (!file.isFile || !file.canRead()) throw IOException("Local artwork file is unavailable")
        val length = file.length()
        if (length <= 0L || length > maxEncodedBytes.toLong()) {
            throw IOException("Local artwork file size out of bounds ($length bytes)")
        }
        return file.inputStream().use(::readBoundedInputStream)
    }

    private suspend fun fetchRemoteArtworkBytes(url: String, host: String): ByteArray {
        val registry = tryMediaOperation(LOG_TAG, "Could not resolve artwork site registry", siteRegistryProvider)
        val request = buildArtworkHttpRequest(url = url, host = host, siteRegistry = registry)
            .forPublicImageRead(maxEncodedBytes)
        return executePublicCall(imageClient, request, timeoutMs.coerceAtLeast(MIN_ARTWORK_TIMEOUT_MS)) { call ->
            val opened = try {
                call.awaitResponse()
            } catch (error: ResponseLimitExceeded) {
                throw IOException(payloadLimitMessage, error)
            }
            opened.use { response ->
                if (!response.isSuccessful) throw IOException("Artwork HTTP ${response.code}")
                val body = response.body
                val declaredLength = body.contentLength()
                if (declaredLength > maxEncodedBytes.toLong()) {
                    throw IOException("Artwork response exceeds max size ($declaredLength > $maxEncodedBytes)")
                }
                body.byteStream().use(::readBoundedInputStream)
            }
        }
    }

    private val payloadLimitMessage get() = "Artwork payload exceeds max size ($maxEncodedBytes bytes)"

    private fun readBoundedInputStream(stream: InputStream): ByteArray =
        ResponseStreams.readBounded(stream, maxEncodedBytes, payloadLimitMessage) {}

    companion object {
        private const val LOG_TAG = "MediaArtwork"
        const val DEFAULT_MAX_ARTWORK_DIMENSION_PX: Int = 512
        const val DEFAULT_MAX_ARTWORK_ENCODED_BYTES: Int = 12 * 1024 * 1024
        const val DEFAULT_ARTWORK_TIMEOUT_MS: Long = 10_000L
        private const val MIN_ARTWORK_TIMEOUT_MS: Long = 1_000L
        const val DEFAULT_CACHE_MAX_ENTRIES: Int = 12
        const val DEFAULT_CACHE_MAX_BYTES: Int = 8 * 1024 * 1024
        internal const val ARTWORK_ACCEPT_HEADER: String = "image/avif,image/webp,image/apng,image/*,*/*;q=0.8"
    }
}

/** Resolves the shared loader when Koin provides one. */
internal fun resolveSharedMediaBitmapLoader(): BitmapLoader? =
    tryMediaOperation("MediaArtwork", "Could not resolve session artwork loader") {
        GlobalContext.getOrNull()?.getOrNull<RavenMediaBitmapLoader>()
    }
