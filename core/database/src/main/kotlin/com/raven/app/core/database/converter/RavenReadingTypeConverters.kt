package com.raven.app.core.database.converter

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

    fun fromComicLanguage(value: ComicLanguage): String = value.name

    fun toComicLanguage(raw: String): ComicLanguage =
        ComicLanguage.entries.firstOrNull { it.name == raw } ?: ComicLanguage.ALL

    fun fromReaderMode(value: ReaderMode): String = value.name

    fun toReaderMode(raw: String): ReaderMode =
        ReaderMode.entries.firstOrNull { it.name == raw } ?: ReaderMode.STRIP

    fun fromReaderFit(value: ReaderFit): String = value.name

    fun toReaderFit(raw: String): ReaderFit =
        ReaderFit.entries.firstOrNull { it.name == raw } ?: ReaderFit.WIDTH

    fun fromReaderStartPosition(value: ReaderStartPosition): String = value.name

    fun toReaderStartPosition(raw: String): ReaderStartPosition =
        ReaderStartPosition.entries.firstOrNull { it.name == raw } ?: ReaderStartPosition.RESUME

    fun fromSearchScope(value: SearchScope): String = value.name

    fun toSearchScope(raw: String): SearchScope =
        SearchScope.entries.firstOrNull { it.name == raw } ?: SearchScope.ALL

    fun fromFeedSort(value: FeedSort): String = value.name

    fun toFeedSort(raw: String): FeedSort =
        FeedSort.entries.firstOrNull { it.name == raw } ?: FeedSort.DEFAULT

    fun fromSmartShelfRule(value: SmartShelfRule): String = value.name

    fun toSmartShelfRule(raw: String): SmartShelfRule =
        SmartShelfRule.entries.firstOrNull { it.name == raw } ?: SmartShelfRule.UNFINISHED

    fun fromTagTranslationSource(value: TagTranslationSource): String = value.name

    fun toTagTranslationSource(raw: String): TagTranslationSource =
        TagTranslationSource.entries.firstOrNull { it.name == raw } ?: TagTranslationSource.USER_CUSTOM
}
