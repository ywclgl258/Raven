package com.raven.app.core.database.converter

import androidx.room.TypeConverter
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.MediaItem

class RoomRavenTypeConverters {
    private val values = RavenTypeConverters()

    @TypeConverter
    fun fromStringList(value: List<String>): String = values.fromStringList(value)

    @TypeConverter
    fun toStringList(raw: String): List<String> = values.toStringList(raw)

    @TypeConverter
    fun fromIntList(value: List<Int>): String = values.fromIntList(value)

    @TypeConverter
    fun toIntList(raw: String): List<Int> = values.toIntList(raw)

    @TypeConverter
    fun fromStringMap(value: Map<String, String>): String = values.fromStringMap(value)

    @TypeConverter
    fun toStringMap(raw: String): Map<String, String> = values.toStringMap(raw)

    @TypeConverter
    fun fromAdvancedSearchFilters(value: AdvancedSearchFilters): String = values.fromAdvancedSearchFilters(value)

    @TypeConverter
    fun toAdvancedSearchFilters(raw: String): AdvancedSearchFilters = values.toAdvancedSearchFilters(raw)

    @TypeConverter
    fun fromMediaItem(value: MediaItem): String = values.fromMediaItem(value)

    @TypeConverter
    fun toMediaItem(raw: String): MediaItem = values.toMediaItem(raw)
}
