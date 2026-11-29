package com.raven.app.core.media.cast

import com.raven.app.core.model.SiteId

/**
 * What the LAN cast relay should serve to a DLNA renderer.
 *
 * Every source is streamed through [LanCastHttpProxy]; the renderer never receives a
 * `file://` path, an app-private cache handle, or an anti-hotlink protected origin URL.
 */
sealed interface LanCastSource {
    /** Optional explicit MIME type; the relay falls back to URL/upstream sniffing. */
    val mimeType: String?

    /** An online HTTP(S) stream, optionally owned by a [SiteId] for non-credential headers. */
    data class Remote(
        val url: String,
        val siteId: SiteId? = null,
        val headers: Map<String, String> = emptyMap(),
        val isHls: Boolean = false,
        override val mimeType: String? = null,
    ) : LanCastSource

    /** A completed download in the isolated Media3 cache. Its key is also used for playback. */
    data class Cached(
        val cacheKey: String,
        val sourceRoot: String = "",
        override val mimeType: String? = null,
    ) : LanCastSource

    /** A locally imported video file on app-private storage. */
    data class LocalFile(
        val path: String,
        override val mimeType: String? = null,
    ) : LanCastSource
}
