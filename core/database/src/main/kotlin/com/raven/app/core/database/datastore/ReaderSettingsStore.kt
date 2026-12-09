package com.raven.app.core.database.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.raven.app.core.database.datastore.SettingsKeys as Keys
import com.raven.app.core.database.datastore.SettingsSerialization.encodeNovelTypography
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.model.NovelTypographySettings
import com.raven.app.core.model.ImageUpscaleMode
import java.util.Locale

/** Reader behaviour: tap zones, prefetch, memory budget, typography and image loading. */
class ReaderSettingsStore internal constructor(private val store: DataStore<Preferences>) {

    suspend fun setReaderTapZonesEnabled(enabled: Boolean) = store.setPreference(Keys.READER_TAP_ZONES_ENABLED, enabled)

    suspend fun setReaderShowStatusBar(enabled: Boolean) = store.setPreference(Keys.READER_SHOW_STATUS_BAR, enabled)

    suspend fun setReaderPrefetchPages(pages: Int) = store.setPreference(
        Keys.READER_PREFETCH_PAGES,
        pages.coerceIn(AppSettings.MIN_READER_PREFETCH_PAGES, AppSettings.MAX_READER_PREFETCH_PAGES),
    )

    suspend fun setReaderMemoryBudgetMb(budgetMb: Int) = store.setPreference(
        Keys.READER_MEMORY_BUDGET_MB,
        budgetMb.coerceIn(AppSettings.MIN_READER_MEMORY_BUDGET_MB, AppSettings.MAX_READER_MEMORY_BUDGET_MB),
    )

    suspend fun setReaderAutoSplitWidePages(enabled: Boolean) =
        store.setPreference(Keys.READER_AUTO_SPLIT_WIDE_PAGES, enabled)

    suspend fun setReaderImageUpscaleScale(factor: Int) = store.setPreference(
        Keys.READER_IMAGE_UPSCALE_SCALE,
        ImageUpscaleMode.fromFactor(factor).factor,
    )

    suspend fun setNovelTypography(settings: NovelTypographySettings) =
        store.setPreference(Keys.NOVEL_TYPOGRAPHY, encodeNovelTypography(settings.sanitized()))

    suspend fun setImageLoadConcurrency(threads: Int) = store.setPreference(
        Keys.IMAGE_LOAD_CONCURRENCY,
        threads.coerceIn(AppSettings.MIN_IMAGE_CONCURRENCY, AppSettings.MAX_IMAGE_CONCURRENCY),
    )

    suspend fun setNovelFontFamily(family: String) = store.setPreference(
        Keys.NOVEL_FONT_FAMILY,
        family.trim().uppercase(Locale.ROOT).ifBlank { AppSettings.DEFAULT_NOVEL_FONT_FAMILY },
    )

    suspend fun setNovelPageAnimation(animation: String) = store.setPreference(
        Keys.NOVEL_PAGE_ANIMATION,
        animation.trim().uppercase(Locale.ROOT).ifBlank { AppSettings.DEFAULT_NOVEL_PAGE_ANIMATION },
    )
}
