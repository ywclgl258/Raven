package com.raven.app.core.sitespi

import com.raven.app.core.model.GalleryPage

fun interface SiteOriginalImageSource {
    /** Called once per explicitly requested original page. The origin may charge image quota. */
    suspend fun fetchOriginalImage(page: GalleryPage, maxBytes: Long): SiteOriginalImage
}

sealed interface SiteOriginalImage {
    /** Bounded response bytes for validation by the gallery fetcher. */
    class Bytes(val bytes: ByteArray) : SiteOriginalImage

    /** A site-validated HTTPS media URL to fetch without account credentials. */
    class Location(val url: String) : SiteOriginalImage
}
