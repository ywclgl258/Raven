package com.raven.app.core.sitespi

data class UnwrappedMedia(
    val bytes: ByteArray,
    val contentType: String,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is UnwrappedMedia) return false
        return bytes.contentEquals(other.bytes) && contentType == other.contentType
    }

    override fun hashCode(): Int = 31 * bytes.contentHashCode() + contentType.hashCode()
}

/** Site-specific media classification, response unwrapping and non-credential headers. */
interface MediaTransportHook {
    fun isHlsUrl(url: String): Boolean =
        url.substringBefore('?').substringBefore('#').endsWith(".m3u8", ignoreCase = true)

    /** Whether this URL can carry a wrapped response. */
    fun requiresFullResponseUnwrap(url: String): Boolean = false

    /** Maximum prefix to read before deciding whether a candidate playback response needs buffering. */
    val responseProbeBytes: Int get() = 0

    /**
     * Decide whether to buffer a candidate playback response. [prefix] may be shorter than requested at EOF.
     * A null [contentLength] means the upstream length is unknown. The default buffers only small,
     * known-length responses. The caller still enforces its own byte limit while reading the response.
     */
    fun shouldBufferResponse(prefix: ByteArray, contentLength: Long?): Boolean =
        contentLength != null && contentLength in 0L..DEFAULT_BUFFERABLE_RESPONSE_BYTES

    /** Return null to keep the response bytes and content type. */
    fun unwrapMediaBytes(url: String, bytes: ByteArray): UnwrappedMedia? = null

    fun extraMediaHeaders(url: String): Map<String, String> = emptyMap()

    data object None : MediaTransportHook
}

/** Optional capability. The caller owns and clears the returned per-request key. */
interface CbcImageTransportHook : MediaTransportHook {
    fun imageDrainKey(url: String): ByteArray?
}

private const val DEFAULT_BUFFERABLE_RESPONSE_BYTES = 8L * 1024L * 1024L
