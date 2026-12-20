package com.raven.app.feature.reader.novel

import androidx.compose.ui.text.font.FontFamily
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.designsystem.theme.RavenFontFamily
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Global novel body font, mapped from the persisted `novel_font_family` string. */
enum class NovelFontFamily(val id: String, val label: String) {
    SANS("SANS", "无衬线"),
    SERIF("SERIF", "衬线"),
    MONO("MONO", "等宽"),
    SYSTEM("SYSTEM", "系统");

    fun resolve(): FontFamily = when (this) {
        SANS -> RavenFontFamily
        SYSTEM -> FontFamily.SansSerif
        SERIF -> FontFamily.Serif
        MONO -> FontFamily.Monospace
    }

    companion object {
        fun fromId(raw: String?): NovelFontFamily =
            entries.firstOrNull { it.id == raw?.trim()?.uppercase() } ?: SANS
    }
}

/** Global novel page-turn animation for the paged LTR/RTL reader, from `novel_page_animation`. */
enum class NovelPageAnimation(val id: String, val label: String) {
    SLIDE("SLIDE", "滑动"),
    FADE("FADE", "淡入"),
    NONE("NONE", "无动画");

    companion object {
        fun fromId(raw: String?): NovelPageAnimation =
            entries.firstOrNull { it.id == raw?.trim()?.uppercase() } ?: SLIDE
    }
}

/** Novel-only display preferences consumed by the reader body and pager. */
data class NovelReaderDisplay(
    val fontFamily: NovelFontFamily = NovelFontFamily.SANS,
    val pageAnimation: NovelPageAnimation = NovelPageAnimation.SLIDE,
) {
    val textFontFamily: FontFamily get() = fontFamily.resolve()
}

/** Mirrors the global font/page-animation keys into [NovelReaderUiState] and persists edits. */
internal class NovelReaderDisplayDelegate(
    private val scope: CoroutineScope,
    private val preferencesRepository: PreferencesRepository,
    private val applyState: ((NovelReaderUiState) -> NovelReaderUiState) -> Unit,
) {
    fun observe() {
        scope.launch {
            preferencesRepository.settings.collectLatest { settings ->
                val display = NovelReaderDisplay(
                    fontFamily = NovelFontFamily.fromId(settings.novelFontFamily),
                    pageAnimation = NovelPageAnimation.fromId(settings.novelPageAnimation),
                )
                applyState { state -> state.copy(display = display) }
            }
        }
    }

    fun updateFontFamily(family: NovelFontFamily) {
        applyState { state -> state.copy(display = state.display.copy(fontFamily = family)) }
        scope.launch { preferencesRepository.reader.setNovelFontFamily(family.id) }
    }

    fun updatePageAnimation(animation: NovelPageAnimation) {
        applyState { state -> state.copy(display = state.display.copy(pageAnimation = animation)) }
        scope.launch { preferencesRepository.reader.setNovelPageAnimation(animation.id) }
    }
}
