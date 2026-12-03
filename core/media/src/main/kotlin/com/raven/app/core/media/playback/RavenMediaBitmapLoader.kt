@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Size
import androidx.core.graphics.scale
import androidx.media3.common.Player
import androidx.media3.common.util.BitmapLoader
import androidx.media3.session.CommandButton
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.google.common.util.concurrent.SettableFuture
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.R
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.network.AvifBitmapDecoder
import com.raven.app.core.network.SiteRequestTag
import com.raven.app.core.network.awaitResponse
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteRequestKind
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import org.koin.core.context.GlobalContext

/**
 * Validated artwork URI routing decision for Media3 system notification & lockscreen artwork loading.
 */
internal sealed interface ArtworkUriTarget {
    data class Remote(val url: String, val host: String) : ArtworkUriTarget
    data class LocalFile(val path: String) : ArtworkUriTarget
    data class Rejected(val reason: String) : ArtworkUriTarget
}

/**
 * Pure Kotlin button specification shared between video & audio Media3 `MediaSession` builders.
 */
internal data class MediaSessionButtonSpec(
    val icon: Int,
    val playerCommand: Int,
    val labelResId: Int,
)

/**
 * Pure Kotlin media notification/lockscreen presentation summary used to enforce privacy redaction.
 */
internal data class MediaSessionPresentationSpec(
    val title: String,
    val artist: String?,
    val artworkUriString: String?,
    val isRedacted: Boolean,
)

/**
 * Thread-safe bounded LRU cache evicting by both entry count and estimated byte budget.
 */
internal class BoundedArtworkLruCache<K : Any, V : Any>(
    private val maxEntries: Int,
    private val maxBytes: Int,
    private val sizeOf: (V) -> Int,
) {
    private data class Entry<V>(val value: V, val bytes: Int)

    private val lock = Any()
    private val entries = LinkedHashMap<K, Entry<V>>(16, 0.75f, /* accessOrder = */ true)
    private var totalBytes: Int = 0

    fun get(key: K): V? = synchronized(lock) { entries[key]?.value }

    fun put(key: K, value: V) {
        if (maxEntries <= 0 || maxBytes <= 0) return
        val bytes = sizeOf(value).coerceAtLeast(1)
        if (bytes > maxBytes) return
        synchronized(lock) {
            entries.remove(key)?.let { previous -> totalBytes -= previous.bytes }
            entries[key] = Entry(value, bytes)
            totalBytes += bytes
            trimLocked()
        }
    }

    fun remove(key: K): V? = synchronized(lock) {
        entries.remove(key)?.also { removed -> totalBytes -= removed.bytes }?.value
    }

    fun clear() = synchronized(lock) {
        entries.clear()
        totalBytes = 0
    }

    fun size(): Int = synchronized(lock) { entries.size }

    fun currentBytes(): Int = synchronized(lock) { totalBytes }

    private fun trimLocked() {
        val iterator = entries.entries.iterator()
        while ((entries.size > maxEntries || totalBytes > maxBytes) && iterator.hasNext()) {
            val eldest = iterator.next()
            totalBytes -= eldest.value.bytes
            iterator.remove()
        }
    }
}

/**
 * Media3 [BitmapLoader] reusing Raven's shared `IMAGE` [OkHttpClient] (with system proxy,
 * DNS, site `Referer`/header strategy, and `CrossHostCredentialGuardInterceptor`) plus local
 * `file://` decoding, bounded downsampling, per-call timeouts, and lightweight LRU caching.
 *
 * Security & stability invariants:
 * - Never constructs a per-request [OkHttpClient].
 * - Never attaches `Cookie`, `Authorization`, or credential headers manually and never tags
 *   unregistered hosts with another site's `Referer` or identity.
 * - Fails returned futures cleanly on any network, timeout, URI, or decode error without throwing.
 */
class RavenMediaBitmapLoader(
    private val imageClient: OkHttpClient,
    private val siteRegistryProvider: () -> SiteRegistry,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers(),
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
        val future = SettableFuture.create<Bitmap>()
        val job = scope.launch {
            try {
                val decoded = decodeBoundedBitmap(data, maxDimensionPx)
                    ?: throw IOException("Unable to decode media artwork bytes")
                future.set(decoded)
            } catch (ce: CancellationException) {
                future.cancel(false)
                throw ce
            } catch (error: Throwable) {
                future.setException(toException(error, "Artwork byte decode failed"))
            }
        }
        future.addListener(
            { if (future.isCancelled) job.cancel() },
            MoreExecutors.directExecutor(),
        )
        return future
    }

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
        val rawUri = runCatching { uri.toString() }.getOrDefault("")
        val target = resolveArtworkUriTarget(rawUri, fallbackFilePath = runCatching { uri.path }.getOrNull())
        if (target is ArtworkUriTarget.Rejected) {
            return Futures.immediateFailedFuture(IllegalArgumentException(target.reason))
        }

        val cached = cache.get(rawUri)
        if (cached != null) {
            if (!cached.isRecycled) {
                return Futures.immediateFuture(cached)
            }
            cache.remove(rawUri)
        }

        val future = SettableFuture.create<Bitmap>()
        val job = scope.launch {
            try {
                val bytes = withTimeout(timeoutMs.coerceAtLeast(MIN_ARTWORK_TIMEOUT_MS)) {
                    when (target) {
                        is ArtworkUriTarget.LocalFile -> readLocalArtworkBytes(target.path)
                        is ArtworkUriTarget.Remote -> fetchRemoteArtworkBytes(target.url, target.host)
                        is ArtworkUriTarget.Rejected -> throw IllegalArgumentException(target.reason)
                    }
                }
                val bitmap = decodeBoundedBitmap(bytes, maxDimensionPx)
                    ?: throw IOException("Unable to decode media artwork from URI")
                if (!bitmap.isRecycled) {
                    cache.put(rawUri, bitmap)
                }
                future.set(bitmap)
            } catch (timeout: TimeoutCancellationException) {
                RavenLog.w(LOG_TAG, "Artwork load timed out after ${timeoutMs}ms")
                future.setException(IOException("Artwork load timed out", timeout))
            } catch (ce: CancellationException) {
                future.cancel(false)
                throw ce
            } catch (error: Throwable) {
                RavenLog.w(LOG_TAG, "Artwork load failed: ${error.javaClass.simpleName}")
                future.setException(toException(error, "Artwork load failed"))
            }
        }
        future.addListener(
            { if (future.isCancelled) job.cancel() },
            MoreExecutors.directExecutor(),
        )
        return future
    }

    /** Clears in-memory cached artwork bitmaps (e.g. when entering strict privacy redaction). */
    fun clearCache() {
        cache.clear()
    }

    private fun readLocalArtworkBytes(path: String): ByteArray {
        val file = File(path)
        if (!file.isFile || !file.canRead()) {
            throw IOException("Local artwork file is unavailable")
        }
        val length = file.length()
        if (length <= 0L || length > maxEncodedBytes.toLong()) {
            throw IOException("Local artwork file size out of bounds ($length bytes)")
        }
        return file.inputStream().use { input ->
            readBoundedInputStream(input, maxEncodedBytes)
        }
    }

    private suspend fun fetchRemoteArtworkBytes(url: String, host: String): ByteArray {
        val registry = runCatching { siteRegistryProvider() }.getOrNull()
        val request = buildArtworkHttpRequest(url = url, host = host, siteRegistry = registry)
        val call = imageClient.newCall(request)
        call.timeout().timeout(timeoutMs.coerceAtLeast(MIN_ARTWORK_TIMEOUT_MS), TimeUnit.MILLISECONDS)
        return call.awaitResponse().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Artwork HTTP ${response.code}")
            }
            val body = response.body ?: throw IOException("Empty artwork response body")
            readBoundedResponseBody(body, maxEncodedBytes)
        }
    }

    companion object {
        private const val LOG_TAG: String = "MediaArtwork"
        const val DEFAULT_MAX_ARTWORK_DIMENSION_PX: Int = 512
        const val DEFAULT_MAX_ARTWORK_ENCODED_BYTES: Int = 12 * 1024 * 1024
        const val DEFAULT_ARTWORK_TIMEOUT_MS: Long = 10_000L
        private const val MIN_ARTWORK_TIMEOUT_MS: Long = 1_000L
        const val DEFAULT_CACHE_MAX_ENTRIES: Int = 12
        const val DEFAULT_CACHE_MAX_BYTES: Int = 8 * 1024 * 1024
        internal const val ARTWORK_ACCEPT_HEADER: String =
            "image/avif,image/webp,image/apng,image/*,*/*;q=0.8"
    }
}

/**
 * Resolves the shared Koin-managed [RavenMediaBitmapLoader] without throwing in unit tests or
 * non-Koin environments.
 */
internal fun resolveSharedMediaBitmapLoader(): BitmapLoader? =
    runCatching { GlobalContext.getOrNull()?.getOrNull<RavenMediaBitmapLoader>() }.getOrNull()

internal fun isSupportedMediaArtworkMimeType(mimeType: String): Boolean {
    val normalized = mimeType.trim().substringBefore(';').trim().lowercase(Locale.ROOT)
    return normalized in SUPPORTED_ARTWORK_MIME_TYPES
}

internal fun resolveArtworkUriTarget(
    rawUri: String,
    fallbackFilePath: String? = null,
): ArtworkUriTarget {
    val trimmed = rawUri.trim()
    if (trimmed.isEmpty()) return ArtworkUriTarget.Rejected("Blank artwork URI")
    val parsed = runCatching { URI(trimmed) }.getOrNull()
        ?: return ArtworkUriTarget.Rejected("Malformed artwork URI")
    val scheme = parsed.scheme?.lowercase(Locale.ROOT)
        ?: return ArtworkUriTarget.Rejected("Missing artwork URI scheme")
    return when (scheme) {
        "http", "https" -> {
            if (!parsed.rawUserInfo.isNullOrEmpty()) {
                return ArtworkUriTarget.Rejected("Artwork URI must not embed credentials")
            }
            val host = parsed.host?.trim().orEmpty()
            if (host.isEmpty()) {
                ArtworkUriTarget.Rejected("Remote artwork URI missing host")
            } else {
                ArtworkUriTarget.Remote(url = trimmed, host = host)
            }
        }
        "file" -> {
            if (!parsed.host.isNullOrBlank()) {
                return ArtworkUriTarget.Rejected("Remote file URI authority is not allowed")
            }
            val path = parsed.path?.takeIf { it.isNotBlank() }
                ?: fallbackFilePath?.takeIf { it.isNotBlank() }
                ?: return ArtworkUriTarget.Rejected("Local file artwork URI missing path")
            ArtworkUriTarget.LocalFile(path = path)
        }
        else -> ArtworkUriTarget.Rejected("Unsupported artwork URI scheme: $scheme")
    }
}

/**
 * Computes a power-of-two `BitmapFactory.Options.inSampleSize` so decoded dimensions never exceed
 * [maxDimensionPx] (preventing OOM on high-resolution covers in system media notifications).
 */
internal fun computeArtworkInSampleSize(
    srcWidth: Int,
    srcHeight: Int,
    maxDimensionPx: Int = RavenMediaBitmapLoader.DEFAULT_MAX_ARTWORK_DIMENSION_PX,
): Int {
    if (srcWidth <= 0 || srcHeight <= 0 || maxDimensionPx <= 0) return 1
    var sampleSize = 1
    while (sampleSize <= Int.MAX_VALUE / 2 &&
        (srcWidth / sampleSize > maxDimensionPx || srcHeight / sampleSize > maxDimensionPx)
    ) {
        sampleSize *= 2
    }
    return sampleSize
}

/**
 * Computes aspect-preserving target dimensions bounded within [maxDimensionPx].
 */
internal fun computeScaledArtworkDimensions(
    srcWidth: Int,
    srcHeight: Int,
    maxDimensionPx: Int = RavenMediaBitmapLoader.DEFAULT_MAX_ARTWORK_DIMENSION_PX,
): Pair<Int, Int> {
    if (srcWidth <= 0 || srcHeight <= 0 || maxDimensionPx <= 0) return 1 to 1
    val longest = max(srcWidth, srcHeight)
    if (longest <= maxDimensionPx) return srcWidth to srcHeight
    val scale = maxDimensionPx.toFloat() / longest.toFloat()
    val dstWidth = (srcWidth * scale).roundToInt().coerceIn(1, maxDimensionPx)
    val dstHeight = (srcHeight * scale).roundToInt().coerceIn(1, maxDimensionPx)
    return dstWidth to dstHeight
}

/**
 * Credential and identity headers that must NEVER be manually attached onto artwork requests.
 */
internal fun isRestrictedArtworkHeader(name: String): Boolean {
    val lower = name.trim().lowercase(Locale.ROOT)
    return lower in RESTRICTED_ARTWORK_HEADERS
}

/**
 * Builds an artwork HTTP request with site-scoped `Referer`, `User-Agent`, and non-credential
 * extra media headers ONLY when [host] belongs to a registered [SitePlugin]. Never leaks cookies,
 * authorization headers, or another site's `Referer` to unmatched domains.
 */
internal fun buildArtworkHttpRequest(
    url: String,
    host: String,
    siteRegistry: SiteRegistry?,
): Request {
    val plugin: SitePlugin? = if (host.isNotBlank()) siteRegistry?.findForMediaHost(host) else null
    val descriptor = plugin?.descriptor
    val builder = Request.Builder()
        .url(url)
        .get()
        .header("Accept", RavenMediaBitmapLoader.ARTWORK_ACCEPT_HEADER)

    val userAgent = descriptor?.networkProfile?.userAgent?.takeIf { it.isNotBlank() }
        ?: SiteNetworkProfile.DEFAULT_MOBILE_UA
    builder.header("User-Agent", userAgent)

    if (plugin != null && descriptor != null) {
        builder.tag(
            SiteRequestTag::class.java,
            SiteRequestTag(
                siteId = plugin.id,
                siteRequest = SiteHttpRequest(
                    url = url,
                    siteId = plugin.id,
                    kind = SiteRequestKind.IMAGE,
                ),
            ),
        )
        val referer = descriptor.networkProfile.mediaReferer.ifBlank { descriptor.networkProfile.referer }
            .ifBlank { descriptor.baseUrl.takeIf { it.isNotBlank() }?.let { "$it/" }.orEmpty() }
        if (referer.isNotBlank()) {
            builder.header("Referer", referer)
        }
        val extraHeaders = plugin.mediaTransportHook.extraMediaHeaders(url)
        for ((name, value) in extraHeaders) {
            if (name.isBlank() || value.isBlank() || isRestrictedArtworkHeader(name)) continue
            builder.header(name, value)
        }
    }

    return builder.build()
}

/**
 * Maps a seek increment in milliseconds to the closest Media3 [CommandButton] skip icon constant.
 */
internal fun resolveSeekButtonIcon(incrementMs: Long, forward: Boolean): Int {
    val seconds = (incrementMs / 1_000L).coerceAtLeast(0L)
    return if (forward) {
        when (seconds) {
            5L -> CommandButton.ICON_SKIP_FORWARD_5
            10L -> CommandButton.ICON_SKIP_FORWARD_10
            15L -> CommandButton.ICON_SKIP_FORWARD_15
            30L -> CommandButton.ICON_SKIP_FORWARD_30
            else -> CommandButton.ICON_SKIP_FORWARD
        }
    } else {
        when (seconds) {
            5L -> CommandButton.ICON_SKIP_BACK_5
            10L -> CommandButton.ICON_SKIP_BACK_10
            15L -> CommandButton.ICON_SKIP_BACK_15
            30L -> CommandButton.ICON_SKIP_BACK_30
            else -> CommandButton.ICON_SKIP_BACK
        }
    }
}

internal fun buildAudioMediaButtonSpecs(
    seekBackMs: Long = AudioPlaybackController.SEEK_BACK_MS,
    seekForwardMs: Long = AudioPlaybackController.SEEK_FORWARD_MS,
): List<MediaSessionButtonSpec> = listOf(
    MediaSessionButtonSpec(
        icon = resolveSeekButtonIcon(seekBackMs, forward = false),
        playerCommand = Player.COMMAND_SEEK_BACK,
        labelResId = R.string.raven_playback_seek_back,
    ),
    MediaSessionButtonSpec(
        icon = resolveSeekButtonIcon(seekForwardMs, forward = true),
        playerCommand = Player.COMMAND_SEEK_FORWARD,
        labelResId = R.string.raven_playback_seek_forward,
    ),
)

internal fun buildVideoMediaButtonSpecs(): List<MediaSessionButtonSpec> = listOf(
    MediaSessionButtonSpec(
        icon = CommandButton.ICON_SKIP_BACK_5,
        playerCommand = Player.COMMAND_SEEK_BACK,
        labelResId = R.string.raven_playback_seek_back,
    ),
    MediaSessionButtonSpec(
        icon = CommandButton.ICON_SKIP_FORWARD_15,
        playerCommand = Player.COMMAND_SEEK_FORWARD,
        labelResId = R.string.raven_playback_seek_forward,
    ),
)

internal fun List<MediaSessionButtonSpec>.toCommandButtons(context: Context): List<CommandButton> = map { spec ->
    CommandButton.Builder(spec.icon)
        .setPlayerCommand(spec.playerCommand)
        .setDisplayName(context.getString(spec.labelResId))
        .build()
}

/**
 * Resolves the exact metadata fields exposed to Android system media controls & lockscreen.
 * When [redacted] is `true`, strips title, artist, and artwork URI completely so neither
 * MediaSession metadata nor [RavenMediaBitmapLoader] can leak private media.
 */
internal fun resolveMediaSessionPresentation(
    title: String,
    artist: String?,
    artworkUrl: String,
    privatePlaceholderTitle: String,
    redacted: Boolean,
): MediaSessionPresentationSpec {
    if (redacted) {
        return MediaSessionPresentationSpec(
            title = privatePlaceholderTitle,
            artist = null,
            artworkUriString = null,
            isRedacted = true,
        )
    }
    val safeArtwork = when (resolveArtworkUriTarget(artworkUrl)) {
        is ArtworkUriTarget.Remote,
        is ArtworkUriTarget.LocalFile,
        -> artworkUrl.trim()
        is ArtworkUriTarget.Rejected -> null
    }
    return MediaSessionPresentationSpec(
        title = title.ifBlank { privatePlaceholderTitle },
        artist = artist?.takeIf { it.isNotBlank() },
        artworkUriString = safeArtwork,
        isRedacted = false,
    )
}

private fun decodeBoundedBitmap(bytes: ByteArray, maxDimensionPx: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth > 0 && bounds.outHeight > 0) {
        val sampleSize = computeArtworkInSampleSize(bounds.outWidth, bounds.outHeight, maxDimensionPx)
        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOptions)
        if (decoded != null) {
            return scaleDownIfNeeded(decoded, maxDimensionPx)
        }
    }
    // Fallback for AVIF covers on API 24-30 where BitmapFactory lacks native AVIF support.
    val avif = runCatching {
        AvifBitmapDecoder.decode(
            bytes = bytes,
            maxPixels = MAX_AVIF_PIXELS,
        ) { width, height ->
            val (dstWidth, dstHeight) = computeScaledArtworkDimensions(width, height, maxDimensionPx)
            Size(dstWidth, dstHeight)
        }
    }.getOrNull()
    return avif?.bitmap?.let { scaleDownIfNeeded(it, maxDimensionPx) }
}

private fun scaleDownIfNeeded(bitmap: Bitmap, maxDimensionPx: Int): Bitmap {
    if (maxDimensionPx <= 0 || (bitmap.width <= maxDimensionPx && bitmap.height <= maxDimensionPx)) {
        return bitmap
    }
    val (dstWidth, dstHeight) = computeScaledArtworkDimensions(bitmap.width, bitmap.height, maxDimensionPx)
    if (dstWidth == bitmap.width && dstHeight == bitmap.height) return bitmap
    val scaled = bitmap.scale(dstWidth, dstHeight)
    if (scaled !== bitmap) {
        bitmap.recycle()
    }
    return scaled
}

private fun readBoundedResponseBody(body: ResponseBody, maxBytes: Int): ByteArray {
    val declaredLength = body.contentLength()
    if (declaredLength > maxBytes.toLong()) {
        throw IOException("Artwork response exceeds max size ($declaredLength > $maxBytes)")
    }
    return body.byteStream().use { stream ->
        readBoundedInputStream(stream, maxBytes)
    }
}

private fun readBoundedInputStream(stream: java.io.InputStream, maxBytes: Int): ByteArray {
    val out = ByteArrayOutputStream(minOf(maxBytes, 32 * 1024))
    val buffer = ByteArray(8 * 1024)
    var total = 0
    while (true) {
        val read = stream.read(buffer)
        if (read < 0) break
        total += read
        if (total > maxBytes) {
            throw IOException("Artwork payload exceeds max size ($maxBytes bytes)")
        }
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}

private fun toException(error: Throwable, fallbackMessage: String): Exception =
    error as? Exception ?: IOException(fallbackMessage, error)

private const val MAX_AVIF_PIXELS: Long = 4_000_000L

private val SUPPORTED_ARTWORK_MIME_TYPES: Set<String> = setOf(
    "image/jpeg",
    "image/jpg",
    "image/png",
    "image/webp",
    "image/gif",
    "image/bmp",
    "image/x-ms-bmp",
    "image/heif",
    "image/heic",
    "image/avif",
)

private val RESTRICTED_ARTWORK_HEADERS: Set<String> = setOf(
    "authorization",
    "cookie",
    "proxy-authorization",
    "x-auth-token",
    "x-api-key",
    "x-access-token",
    "x-csrf-token",
)
