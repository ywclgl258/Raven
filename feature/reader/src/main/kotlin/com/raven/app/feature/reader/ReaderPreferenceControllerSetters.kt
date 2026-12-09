package com.raven.app.feature.reader

import com.raven.app.core.designsystem.theme.ReaderBackgroundPalette
import com.raven.app.core.media.reader.ReaderGeometry
import com.raven.app.core.model.ReaderColorFilter
import com.raven.app.core.model.ReaderFit
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.ReaderStartPosition
import kotlinx.coroutines.launch

// ---- Preference edits (split from `ReaderPreferenceController`) ----

internal fun ReaderPreferenceController.setShowStatusBar(show: Boolean) {
    update { it.copy(showStatusBar = show) }
    scope.launch(dispatchers.io) {
        repository.reader.setReaderShowStatusBar(show)
    }
}

internal fun ReaderPreferenceController.setTapZonesEnabled(enabled: Boolean) {
    update { it.copy(tapZonesEnabled = enabled) }
    scope.launch(dispatchers.io) {
        repository.reader.setReaderTapZonesEnabled(enabled)
    }
}

internal fun ReaderPreferenceController.setAutoSplitWidePages(enabled: Boolean) {
    update { it.copy(autoSplitWidePages = enabled) }
    scope.launch(dispatchers.io) { repository.reader.setReaderAutoSplitWidePages(enabled) }
}

internal fun ReaderPreferenceController.setImageUpscaleMode(mode: com.raven.app.core.model.ImageUpscaleMode) {
    update { it.copy(imageUpscaleMode = mode) }
    scope.launch(dispatchers.io) { repository.reader.setReaderImageUpscaleScale(mode.factor) }
}

internal fun ReaderPreferenceController.setPerBookOverride(enabled: Boolean) {
    val current = state().preferences
    update { it.copy(isPerBookOverride = enabled, preferences = if (enabled) current else latestSourceDefault ?: current) }
    persistPreferences {
        if (enabled) {
            repository.reader.saveReaderPreferences(current.copy(siteId = siteId, mediaId = mediaId))
            notice("已启用本书独立阅读设置")
        } else {
            repository.reader.resetBookReaderPreferences(siteId, mediaId)
            notice("已切换为跟随来源默认设置")
        }
    }
}

internal fun ReaderPreferenceController.resetToSiteDefault() {
    update { it.copy(isPerBookOverride = false, preferences = latestSourceDefault ?: it.preferences) }
    persistPreferences {
        repository.reader.resetBookReaderPreferences(siteId, mediaId)
        notice("已恢复来源默认设置")
    }
}

internal fun ReaderPreferenceController.setReadingMode(mode: ReaderMode) {
    val currentState = state()
    val previousMode = currentState.preferences.mode
    val preservedPage = currentState.currentPage
    val preservedOffset = if (mode == ReaderMode.STRIP) currentState.stripScrollOffsetPx else 0
    updatePreferences { it.copy(mode = mode) }
    update { s ->
        val leavingStrip = previousMode == ReaderMode.STRIP && mode != ReaderMode.STRIP
        s.copy(
            autoWebtoonUndoFromMode = null,
            currentWidePageHalf = WidePageHalf.FULL,
            activeStripChapterId = if (leavingStrip) null else s.activeStripChapterId,
            activeStripChapterTitle = if (leavingStrip) null else s.activeStripChapterTitle,
            activeStripChapterPage = if (leavingStrip) null else s.activeStripChapterPage,
            activeStripChapterOffsetPx = if (leavingStrip) 0 else s.activeStripChapterOffsetPx,
            activeStripChapterTotalPages = if (leavingStrip) null else s.activeStripChapterTotalPages,
            pendingStripRestoreOffsetPx = if (previousMode != mode && mode == ReaderMode.STRIP && preservedOffset > 0) {
                preservedOffset
            } else {
                null
            },
        )
    }
    if (previousMode != mode && state().pageNumbers.isNotEmpty()) {
        val visible = state().currentSheetPages.toSet()
        pageBuffer.current()?.updateWindow(page = preservedPage, visible = visible)
        emitEvent(ReaderEvent.ScrollToPage(page = preservedPage, scrollOffsetPx = preservedOffset))
    }
}

/**
 * Switches the active session into [ReaderMode.STRIP] after [com.raven.app.core.media.reader.AutoWebtoonDetector]
 * identifies a webtoon, without mutating site defaults, and exposes a 3-second undo affordance.
 */
internal fun ReaderPreferenceController.applyAutoWebtoonSwitch(fromMode: ReaderMode) {
    val currentState = state()
    if (currentState.preferences.mode == ReaderMode.STRIP || currentState.isPerBookOverride) return
    val preservedPage = currentState.currentPage
    val preservedOffset = currentState.stripScrollOffsetPx
    update { s ->
        s.copy(
            preferences = s.preferences.copy(mode = ReaderMode.STRIP),
            autoWebtoonUndoFromMode = fromMode,
            currentWidePageHalf = WidePageHalf.FULL,
            pendingStripRestoreOffsetPx = preservedOffset.takeIf { it > 0 },
        )
    }
    if (state().pageNumbers.isNotEmpty()) {
        val visible = state().currentSheetPages.toSet()
        pageBuffer.current()?.updateWindow(page = preservedPage, visible = visible)
        emitEvent(ReaderEvent.ScrollToPage(page = preservedPage, scrollOffsetPx = preservedOffset))
    }
}

internal fun ReaderPreferenceController.undoAutoWebtoonSwitch() {
    val fromMode = state().autoWebtoonUndoFromMode ?: return
    val preservedPage = state().currentPage
    update { s ->
        s.copy(
            preferences = s.preferences.copy(mode = fromMode),
            autoWebtoonUndoFromMode = null,
            currentWidePageHalf = WidePageHalf.FULL,
            pendingStripRestoreOffsetPx = null,
        )
    }
    if (state().pageNumbers.isNotEmpty()) {
        val visible = state().currentSheetPages.toSet()
        pageBuffer.current()?.updateWindow(page = preservedPage, visible = visible)
        emitEvent(ReaderEvent.ScrollToPage(page = preservedPage, scrollOffsetPx = 0))
    }
}

internal fun ReaderPreferenceController.dismissAutoWebtoonBanner() {
    if (state().autoWebtoonUndoFromMode != null) {
        update { it.copy(autoWebtoonUndoFromMode = null) }
    }
}

internal fun ReaderPreferenceController.setTapZonePreset(preset: TapZonePreset) {
    val currentConfig = state().tapZoneConfig
    val nextConfig = TapZoneConfig(
        preset = preset,
        reversed = if (preset == TapZonePreset.OFF) false else currentConfig.reversed,
    )
    val enabled = preset != TapZonePreset.OFF
    update { it.copy(tapZonesEnabled = enabled) }
    updatePreferences { it.copy(tapZonePreset = nextConfig.encode()) }
    scope.launch(dispatchers.io) {
        repository.reader.setReaderTapZonesEnabled(enabled)
    }
}

internal fun ReaderPreferenceController.setTapZonesReversed(reversed: Boolean) {
    val currentConfig = state().tapZoneConfig
    if (currentConfig.preset == TapZonePreset.OFF) return
    val nextConfig = currentConfig.copy(reversed = reversed)
    updatePreferences { it.copy(tapZonePreset = nextConfig.encode()) }
}

internal fun ReaderPreferenceController.setStripPageGapDp(gapDp: Int) {
    val clamped = gapDp.coerceIn(0, 24)
    updatePreferences { it.copy(stripPageGapDp = clamped) }
}

internal fun ReaderPreferenceController.setSmartEdgeBackground(enabled: Boolean) =
    updatePreferences { it.copy(smartEdgeBackground = enabled) }

/** Persists the background palette id; OBSIDIAN follows the live app theme. */
internal fun ReaderPreferenceController.setBackgroundPalette(palette: ReaderBackgroundPalette) =
    updatePreferences { it.copy(backgroundPalette = palette.id) }

/** Persists the comic page-turn animation; `NONE` swaps pages instantly. */
internal fun ReaderPreferenceController.setPageAnimation(animation: ReaderPageAnimation) =
    updatePreferences { it.copy(pageAnimation = animation.id) }

/** Persists the custom tap map (`null` clears it and restores preset-only behavior). */
internal fun ReaderPreferenceController.setTapZoneActions(actions: TapZoneActionsMap?) =
    updatePreferences { it.copy(tapZoneActions = actions?.takeUnless { map -> map.isEmpty }?.encode()) }

internal fun ReaderPreferenceController.setAutoWebtoonDetect(enabled: Boolean) =
    updatePreferences { it.copy(autoWebtoonDetect = enabled) }

internal fun ReaderPreferenceController.setMemoryBudgetMb(budgetMb: Int) {
    val clamped = budgetMb.coerceIn(READER_MEMORY_BUDGET_MIN_MB, READER_MEMORY_BUDGET_MAX_MB)
    update { it.copy(offscreenMemoryBudgetMb = clamped) }
    scope.launch(dispatchers.io) {
        repository.reader.setReaderMemoryBudgetMb(clamped)
    }
}

internal fun ReaderPreferenceController.setReaderFit(fit: ReaderFit) = updatePreferences { it.copy(fit = fit) }

internal fun ReaderPreferenceController.setCropPercent(cropPercent: Int) =
    updatePreferences { it.copy(cropPercent = ReaderGeometry.clampCropPercent(cropPercent)) }

internal fun ReaderPreferenceController.setColorFilter(filter: ReaderColorFilter) =
    updatePreferences { it.copy(colorFilter = filter) }

internal fun ReaderPreferenceController.setColorFilterIntensity(percent: Int) =
    updatePreferences { it.copy(colorFilterIntensity = ReaderColorFilterMath.clampIntensity(percent)) }

internal fun ReaderPreferenceController.setAutoTrimMargins(enabled: Boolean) =
    updatePreferences { it.copy(autoTrimMargins = enabled) }

internal fun ReaderPreferenceController.setCombineCover(combineCover: Boolean) {
    updatePreferences { it.copy(combineCover = combineCover) }
    val updated = state()
    if (updated.pageNumbers.isNotEmpty()) {
        pageBuffer.current()?.updateWindow(page = updated.currentPage, visible = updated.currentSheetPages.toSet())
    }
}

/**
 * Session-only facing-page direction toggle. Passing the language-derived value clears the
 * override; otherwise the explicit choice only mirrors the two columns of each sheet.
 */
internal fun ReaderPreferenceController.setSpreadRtl(rtl: Boolean) {
    val languageDefault = resolveSpreadRtl(explicitRtl = null, language = state().activeDetail?.item?.language)
    update { it.copy(spreadRtlOverride = rtl.takeIf { it != languageDefault }) }
}

internal fun ReaderPreferenceController.setPreferOriginalImages(preferOriginal: Boolean) {
    if (!supportsOriginalImages) return
    updatePreferences { it.copy(preferOriginalImages = preferOriginal) }
}

internal fun ReaderPreferenceController.setVolumeKeyPaging(enabled: Boolean) =
    updatePreferences { it.copy(volumeKeyPaging = enabled) }

internal fun ReaderPreferenceController.setReverseVolumeKeys(reversed: Boolean) =
    updatePreferences { it.copy(reverseVolumeKeys = reversed) }

internal fun ReaderPreferenceController.setKeepScreenOn(enabled: Boolean) =
    updatePreferences { it.copy(keepScreenOn = enabled) }

/** `-1` = follow system brightness, `0..100` = explicit percent. */
internal fun ReaderPreferenceController.setBrightnessPercent(percent: Int) {
    val clamped = if (percent < 0) -1 else percent.coerceIn(0, 100)
    updatePreferences { it.copy(brightnessPercent = clamped) }
}

internal fun ReaderPreferenceController.setStartPosition(position: ReaderStartPosition) =
    updatePreferences { it.copy(startPosition = position) }
