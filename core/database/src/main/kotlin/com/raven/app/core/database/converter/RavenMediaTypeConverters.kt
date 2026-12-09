package com.raven.app.core.database.converter

import androidx.room.TypeConverter
import com.raven.app.core.model.DownloadErrorCategory
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.StorageLocation

/** Media / download / storage enum columns: explicit names with forward-compatible fallbacks. */
class RavenMediaTypeConverters {

    @TypeConverter
    fun fromMediaKind(value: MediaKind): String = value.name

    @TypeConverter
    fun toMediaKind(raw: String): MediaKind =
        MediaKind.entries.firstOrNull { it.name == raw } ?: MediaKind.VIDEO

    @TypeConverter
    fun fromFavoriteKind(value: FavoriteKind): String = value.name

    @TypeConverter
    fun toFavoriteKind(raw: String): FavoriteKind =
        FavoriteKind.entries.firstOrNull { it.name == raw } ?: FavoriteKind.VIDEO

    @TypeConverter
    fun fromInboxSourceKind(value: InboxSourceKind): String = value.name

    @TypeConverter
    fun toInboxSourceKind(raw: String): InboxSourceKind =
        InboxSourceKind.entries.firstOrNull { it.name == raw } ?: InboxSourceKind.TAG_SUBSCRIPTION

    @TypeConverter
    fun fromDownloadKind(value: DownloadKind): String = value.name

    @TypeConverter
    fun toDownloadKind(raw: String): DownloadKind =
        DownloadKind.entries.firstOrNull { it.name == raw } ?: DownloadKind.VIDEO

    @TypeConverter
    fun fromDownloadStatus(value: DownloadStatus): String = value.name

    @TypeConverter
    fun toDownloadStatus(raw: String): DownloadStatus =
        DownloadStatus.entries.firstOrNull { it.name == raw } ?: DownloadStatus.QUEUED

    @TypeConverter
    fun fromDownloadErrorCategory(value: DownloadErrorCategory): String = value.name

    @TypeConverter
    fun toDownloadErrorCategory(raw: String): DownloadErrorCategory =
        DownloadErrorCategory.entries.firstOrNull { it.name == raw } ?: DownloadErrorCategory.UNKNOWN

    @TypeConverter
    fun fromStorageLocation(value: StorageLocation): String = value.name

    @TypeConverter
    fun toStorageLocation(raw: String): StorageLocation =
        StorageLocation.entries.firstOrNull { it.name == raw } ?: StorageLocation.PRIVATE
}
