package com.raven.app.sites.gallery

import com.raven.app.core.model.GalleryDetail

internal data class ParsedAlbumImage(
    val imageUuid: String,
    val imageUrl: String,
    val thumbUrl: String?,
    val originalImageUrl: String?,
)

internal data class ParsedAlbumPage(
    val detail: GalleryDetail,
    val extraPageUrls: Map<Int, String>,
)

internal data class PicVariant(
    val imageUuid: String,
    val variant: String,
    val url: String,
    val rank: Int,
)
