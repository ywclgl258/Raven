package com.raven.app.core.database.converter

import androidx.room.TypeConverter
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.ReaderFit
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.ReaderStartPosition
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SmartShelfRule
import com.raven.app.core.model.TagTranslationSource

class RoomRavenReadingTypeConverters {
    private val values = RavenReadingTypeConverters()

    @TypeConverter
    fun fromComicLanguage(value: ComicLanguage): String = values.fromComicLanguage(value)

    @TypeConverter
    fun toComicLanguage(raw: String): ComicLanguage = values.toComicLanguage(raw)

    @TypeConverter
    fun fromReaderMode(value: ReaderMode): String = values.fromReaderMode(value)

    @TypeConverter
    fun toReaderMode(raw: String): ReaderMode = values.toReaderMode(raw)

    @TypeConverter
    fun fromReaderFit(value: ReaderFit): String = values.fromReaderFit(value)

    @TypeConverter
    fun toReaderFit(raw: String): ReaderFit = values.toReaderFit(raw)

    @TypeConverter
    fun fromReaderStartPosition(value: ReaderStartPosition): String = values.fromReaderStartPosition(value)

    @TypeConverter
    fun toReaderStartPosition(raw: String): ReaderStartPosition = values.toReaderStartPosition(raw)

    @TypeConverter
    fun fromSearchScope(value: SearchScope): String = values.fromSearchScope(value)

    @TypeConverter
    fun toSearchScope(raw: String): SearchScope = values.toSearchScope(raw)

    @TypeConverter
    fun fromFeedSort(value: FeedSort): String = values.fromFeedSort(value)

    @TypeConverter
    fun toFeedSort(raw: String): FeedSort = values.toFeedSort(raw)

    @TypeConverter
    fun fromSmartShelfRule(value: SmartShelfRule): String = values.fromSmartShelfRule(value)

    @TypeConverter
    fun toSmartShelfRule(raw: String): SmartShelfRule = values.toSmartShelfRule(raw)

    @TypeConverter
    fun fromTagTranslationSource(value: TagTranslationSource): String = values.fromTagTranslationSource(value)

    @TypeConverter
    fun toTagTranslationSource(raw: String): TagTranslationSource = values.toTagTranslationSource(raw)
}
