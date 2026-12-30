package com.raven.app.core.database.converter

import com.raven.app.core.model.DownloadErrorCategory
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.StorageLocation

/** Media / download / storage enum columns: explicit names with forward-compatible fallbacks. */
class RavenMediaTypeConverters {

    fun fromMediaKind(value: MediaKind): String = value.name

    fun toMediaKind(raw: String): MediaKind =
        MediaKind.entries.firstOrNull { it.name == raw } ?: MediaKind.VIDEO

    fun fromFavoriteKind(value: FavoriteKind): String = value.name

    fun toFavoriteKind(raw: String): FavoriteKind =
        FavoriteKind.entries.firstOrNull { it.name == raw } ?: FavoriteKind.VIDEO

    fun fromInboxSourceKind(value: InboxSourceKind): String = value.name

    fun toInboxSourceKind(raw: String): InboxSourceKind =
        InboxSourceKind.entries.firstOrNull { it.name == raw } ?: InboxSourceKind.TAG_SUBSCRIPTION

    fun fromDownloadKind(value: DownloadKind): String = value.name

    fun toDownloadKind(raw: String): DownloadKind =
        DownloadKind.entries.firstOrNull { it.name == raw } ?: DownloadKind.VIDEO

    fun fromDownloadStatus(value: DownloadStatus): String = value.name

    fun toDownloadStatus(raw: String): DownloadStatus =
        DownloadStatus.entries.firstOrNull { it.name == raw } ?: DownloadStatus.QUEUED

    fun fromDownloadErrorCategory(value: DownloadErrorCategory): String = value.name

    fun toDownloadErrorCategory(raw: String): DownloadErrorCategory =
        DownloadErrorCategory.entries.firstOrNull { it.name == raw } ?: DownloadErrorCategory.UNKNOWN

    fun fromStorageLocation(value: StorageLocation): String = value.name

    fun toStorageLocation(raw: String): StorageLocation =
        StorageLocation.entries.firstOrNull { it.name == raw } ?: StorageLocation.PRIVATE
}
