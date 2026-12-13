package com.raven.app.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class DownloadKind(val offlineMedia: Boolean) {
    VIDEO(false),
    COMIC(false),
    PHOTO(false),
    AUDIO(true),
    NOVEL(true);

    val isGallery: Boolean get() = this == COMIC || this == PHOTO
}

@Serializable
enum class DownloadStatus {
    QUEUED,
    DOWNLOADING,
    PAUSED,
    RETRY_WAIT,
    COMPLETED,
    FAILED,
    CANCELLED,
}

@Serializable
enum class DownloadErrorCategory {
    NETWORK,
    RATE_LIMITED,
    AUTH_REQUIRED,
    NOT_FOUND,
    QUOTA_EXCEEDED,
    STORAGE,
    TLS,
    SOURCE_CHANGED,
    UNKNOWN,
}

@Serializable
enum class StorageLocation {
    PRIVATE,
    SHARED,
}

@Serializable
data class LocalMediaMetadata(
    val localId: String,
    val title: String? = null,
    val author: String? = null,
    val series: String? = null,
    val language: String? = null,
    val tags: List<String> = emptyList(),
    val customCoverPage: Int? = null,
    val updatedAt: Long? = null,
)
