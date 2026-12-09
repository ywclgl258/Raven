package com.raven.app.feature.reader.novel

import com.raven.app.core.database.model.NovelTypographySettings
import com.raven.app.core.database.repository.NovelPreferencesRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Resolves novel typography through the per-book > per-site > global cascade and persists edits.
 * Also seeds the global Room row from the legacy DataStore value once.
 */
internal class NovelTypographyDelegate(
    private val scope: CoroutineScope,
    private val siteId: SiteId,
    private val mediaId: String,
    private val preferencesRepository: PreferencesRepository,
    private val novelPreferences: NovelPreferencesRepository?,
    private val state: () -> NovelReaderUiState,
    private val applyState: ((NovelReaderUiState) -> NovelReaderUiState) -> Unit,
    private val onResolved: (NovelTypographySettings) -> Unit,
) {
    fun observe() {
        scope.launch {
            preferencesRepository.settings.first().let { settings ->
                novelPreferences?.seedGlobalOnce(settings.novelTypography)
            }
            val cascade = novelPreferences?.observeEffective(siteId, mediaId)
            if (cascade != null) {
                cascade.collectLatest { typography ->
                    onResolved(typography)
                    applyState { s -> s.copy(typography = typography) }
                }
            } else {
                preferencesRepository.settings.collectLatest { settings ->
                    onResolved(settings.novelTypography)
                    applyState { s -> s.copy(typography = settings.novelTypography) }
                }
            }
        }
    }

    fun update(transform: (NovelTypographySettings) -> NovelTypographySettings) {
        val next = transform(state().typography).sanitized()
        onResolved(next)
        applyState { s -> s.copy(typography = next) }
        scope.launch {
            val repo = novelPreferences
            if (repo != null) repo.saveBook(siteId, mediaId, next) else preferencesRepository.reader.setNovelTypography(next)
        }
    }
}
