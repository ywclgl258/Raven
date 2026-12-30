package com.raven.app.core.database.converter

import androidx.room.TypeConverter
import com.raven.app.core.model.DownloadErrorCategory
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.StorageLocation

class RoomRavenMediaTypeConverters {
    private val values = RavenMediaTypeConverters()

    @TypeConverter
    fun fromMediaKind(value: MediaKind): String = values.fromMediaKind(value)

    @TypeConverter
    fun toMediaKind(raw: String): MediaKind = values.toMediaKind(raw)

    @TypeConverter
    fun fromFavoriteKind(value: FavoriteKind): String = values.fromFavoriteKind(value)

    @TypeConverter
    fun toFavoriteKind(raw: String): FavoriteKind = values.toFavoriteKind(raw)

    @TypeConverter
    fun fromInboxSourceKind(value: InboxSourceKind): String = values.fromInboxSourceKind(value)

    @TypeConverter
    fun toInboxSourceKind(raw: String): InboxSourceKind = values.toInboxSourceKind(raw)

    @TypeConverter
    fun fromDownloadKind(value: DownloadKind): String = values.fromDownloadKind(value)

    @TypeConverter
    fun toDownloadKind(raw: String): DownloadKind = values.toDownloadKind(raw)

    @TypeConverter
    fun fromDownloadStatus(value: DownloadStatus): String = values.fromDownloadStatus(value)

    @TypeConverter
    fun toDownloadStatus(raw: String): DownloadStatus = values.toDownloadStatus(raw)

    @TypeConverter
    fun fromDownloadErrorCategory(value: DownloadErrorCategory): String = values.fromDownloadErrorCategory(value)

    @TypeConverter
    fun toDownloadErrorCategory(raw: String): DownloadErrorCategory = values.toDownloadErrorCategory(raw)

    @TypeConverter
    fun fromStorageLocation(value: StorageLocation): String = values.fromStorageLocation(value)

    @TypeConverter
    fun toStorageLocation(raw: String): StorageLocation = values.toStorageLocation(raw)
}
