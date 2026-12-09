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

/** Reader / search / shelf enum columns: explicit names with forward-compatible fallbacks. */
class RavenReadingTypeConverters {

    @TypeConverter
    fun fromComicLanguage(value: ComicLanguage): String = value.name

    @TypeConverter
    fun toComicLanguage(raw: String): ComicLanguage =
        ComicLanguage.entries.firstOrNull { it.name == raw } ?: ComicLanguage.ALL

    @TypeConverter
    fun fromReaderMode(value: ReaderMode): String = value.name

    @TypeConverter
    fun toReaderMode(raw: String): ReaderMode =
        ReaderMode.entries.firstOrNull { it.name == raw } ?: ReaderMode.STRIP

    @TypeConverter
    fun fromReaderFit(value: ReaderFit): String = value.name

    @TypeConverter
    fun toReaderFit(raw: String): ReaderFit =
        ReaderFit.entries.firstOrNull { it.name == raw } ?: ReaderFit.WIDTH

    @TypeConverter
    fun fromReaderStartPosition(value: ReaderStartPosition): String = value.name

    @TypeConverter
    fun toReaderStartPosition(raw: String): ReaderStartPosition =
        ReaderStartPosition.entries.firstOrNull { it.name == raw } ?: ReaderStartPosition.RESUME

    @TypeConverter
    fun fromSearchScope(value: SearchScope): String = value.name

    @TypeConverter
    fun toSearchScope(raw: String): SearchScope =
        SearchScope.entries.firstOrNull { it.name == raw } ?: SearchScope.ALL

    @TypeConverter
    fun fromFeedSort(value: FeedSort): String = value.name

    @TypeConverter
    fun toFeedSort(raw: String): FeedSort =
        FeedSort.entries.firstOrNull { it.name == raw } ?: FeedSort.DEFAULT

    @TypeConverter
    fun fromSmartShelfRule(value: SmartShelfRule): String = value.name

    @TypeConverter
    fun toSmartShelfRule(raw: String): SmartShelfRule =
        SmartShelfRule.entries.firstOrNull { it.name == raw } ?: SmartShelfRule.UNFINISHED

    @TypeConverter
    fun fromTagTranslationSource(value: TagTranslationSource): String = value.name

    @TypeConverter
    fun toTagTranslationSource(raw: String): TagTranslationSource =
        TagTranslationSource.entries.firstOrNull { it.name == raw } ?: TagTranslationSource.USER_CUSTOM
}
