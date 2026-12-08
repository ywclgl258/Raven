package com.raven.app.feature.reader

import com.raven.app.core.designsystem.theme.ReaderBackgroundPalette
import com.raven.app.core.model.ImageUpscaleMode
import com.raven.app.core.model.ReaderColorFilter
import com.raven.app.core.model.ReaderFit
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.ReaderStartPosition

/**
 * Reader preference edit delegates. Split from `ReaderViewModel.kt` so the ViewModel file stays
 * under the 250-line budget; every function is a one-line pass-through to the controllers.
 */

fun ReaderViewModel.setShowStatusBar(show: Boolean) = preferences.setShowStatusBar(show)
fun ReaderViewModel.setTapZonesEnabled(enabled: Boolean) = preferences.setTapZonesEnabled(enabled)
fun ReaderViewModel.setAutoSplitWidePages(enabled: Boolean) = preferences.setAutoSplitWidePages(enabled)
fun ReaderViewModel.setImageUpscaleMode(mode: ImageUpscaleMode) = preferences.setImageUpscaleMode(mode)
fun ReaderViewModel.setPerBookOverride(enabled: Boolean) = preferences.setPerBookOverride(enabled)
fun ReaderViewModel.resetToSiteDefault() = preferences.resetToSiteDefault()
fun ReaderViewModel.setReadingMode(mode: ReaderMode) = preferences.setReadingMode(mode)
fun ReaderViewModel.setReaderFit(fit: ReaderFit) = preferences.setReaderFit(fit)
fun ReaderViewModel.setCropPercent(cropPercent: Int) = preferences.setCropPercent(cropPercent)
fun ReaderViewModel.setColorFilter(filter: ReaderColorFilter) = preferences.setColorFilter(filter)
fun ReaderViewModel.setColorFilterIntensity(percent: Int) = preferences.setColorFilterIntensity(percent)
fun ReaderViewModel.setAutoTrimMargins(enabled: Boolean) = preferences.setAutoTrimMargins(enabled)
fun ReaderViewModel.toggleSpreadPageShift() = toggleSpreadPageOffset()
fun ReaderViewModel.setSpreadRtl(rtl: Boolean) = preferences.setSpreadRtl(rtl)
fun ReaderViewModel.setTapZonePreset(preset: TapZonePreset) = preferences.setTapZonePreset(preset)
fun ReaderViewModel.setTapZonesReversed(reversed: Boolean) = preferences.setTapZonesReversed(reversed)
fun ReaderViewModel.setStripPageGapDp(gapDp: Int) = preferences.setStripPageGapDp(gapDp)
fun ReaderViewModel.setSmartEdgeBackground(enabled: Boolean) = preferences.setSmartEdgeBackground(enabled)
fun ReaderViewModel.setBackgroundPalette(palette: ReaderBackgroundPalette) = preferences.setBackgroundPalette(palette)
fun ReaderViewModel.setPageAnimation(animation: ReaderPageAnimation) = preferences.setPageAnimation(animation)
fun ReaderViewModel.setTapZoneActions(actions: TapZoneActionsMap?) = preferences.setTapZoneActions(actions)
fun ReaderViewModel.setAutoWebtoonDetect(enabled: Boolean) = preferences.setAutoWebtoonDetect(enabled)
fun ReaderViewModel.undoAutoWebtoonSwitch() = preferences.undoAutoWebtoonSwitch()
fun ReaderViewModel.dismissAutoWebtoonBanner() = preferences.dismissAutoWebtoonBanner()
fun ReaderViewModel.setMemoryBudgetMb(budgetMb: Int) = preferences.setMemoryBudgetMb(budgetMb)
fun ReaderViewModel.setAutoScrollSpeedDp(speed: Int) =
    preferences.updatePreferences { it.copy(autoScrollSpeedDp = speed.coerceIn(STRIP_SCROLL_SPEED_RANGE)) }
fun ReaderViewModel.setCombineCover(combineCover: Boolean) = preferences.setCombineCover(combineCover)
fun ReaderViewModel.setPreferOriginalImages(preferOriginal: Boolean) = preferences.setPreferOriginalImages(preferOriginal)
fun ReaderViewModel.setVolumeKeyPaging(enabled: Boolean) = preferences.setVolumeKeyPaging(enabled)
fun ReaderViewModel.setReverseVolumeKeys(reversed: Boolean) = preferences.setReverseVolumeKeys(reversed)
fun ReaderViewModel.setKeepScreenOn(enabled: Boolean) = preferences.setKeepScreenOn(enabled)
fun ReaderViewModel.setBrightnessPercent(percent: Int) = preferences.setBrightnessPercent(percent)
fun ReaderViewModel.setStartPosition(position: ReaderStartPosition) = preferences.setStartPosition(position)
