package com.raven.app.feature.settings

import com.raven.app.core.database.model.OfflineAutoCleanupPolicy
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.ThemeMode

/**
 * Settings write actions, kept as same-package extensions so the settings UI keeps calling
 * `viewModel.setX(...)` while [SettingsViewModel] itself stays a small coordinator.
 */
internal fun SettingsViewModel.setThemeMode(mode: ThemeMode) = writePreference { appearance.setThemeMode(mode) }

internal fun SettingsViewModel.setDynamicColorEnabled(enabled: Boolean) = writePreference { appearance.setDynamicColorEnabled(enabled) }

internal fun SettingsViewModel.setReduceTransparency(enabled: Boolean) = writePreference { appearance.setReduceTransparency(enabled) }

internal fun SettingsViewModel.setReduceMotion(enabled: Boolean) = writePreference { appearance.setReduceMotion(enabled) }

internal fun SettingsViewModel.setHapticFeedbackEnabled(enabled: Boolean) = writePreference { appearance.setHapticFeedbackEnabled(enabled) }

internal fun SettingsViewModel.setUiSoundEffectsEnabled(enabled: Boolean) = writePreference { appearance.setUiSoundEffectsEnabled(enabled) }

internal fun SettingsViewModel.setTranslateTags(enabled: Boolean) = writePreference { sites.setTranslateTags(enabled) }

internal fun SettingsViewModel.setAutoFullscreen(enabled: Boolean) = writePreference { playback.setAutoFullscreen(enabled) }

internal fun SettingsViewModel.setPreferredQuality(quality: String) = writePreference { playback.setPreferredQuality(quality) }

internal fun SettingsViewModel.setDefaultPlaybackSpeed(speed: Float) {
        val snapped = SettingsFormatters.snapPlaybackSpeed(speed)
        writePreference { playback.setDefaultPlaybackSpeed(snapped) }
    }

internal fun SettingsViewModel.setStreamCacheEnabled(enabled: Boolean) = writePreference { playback.setStreamCacheEnabled(enabled) }

internal fun SettingsViewModel.setSeekCacheEnabled(enabled: Boolean) = writePreference { playback.setSeekCacheEnabled(enabled) }

internal fun SettingsViewModel.setAutoplayVideo(enabled: Boolean) = writePreference { playback.setAutoplayVideo(enabled) }

internal fun SettingsViewModel.setBackgroundAudioPlayback(enabled: Boolean) = writePreference { playback.setBackgroundAudioPlayback(enabled) }

internal fun SettingsViewModel.setAutoPipEnabled(enabled: Boolean) = writePreference { playback.setAutoPipEnabled(enabled) }

internal fun SettingsViewModel.setReaderTapZonesEnabled(enabled: Boolean) = writePreference { reader.setReaderTapZonesEnabled(enabled) }

internal fun SettingsViewModel.setReaderShowStatusBar(enabled: Boolean) = writePreference { reader.setReaderShowStatusBar(enabled) }

internal fun SettingsViewModel.setReaderPrefetchPages(pages: Int) = writePreference { reader.setReaderPrefetchPages(pages) }

internal fun SettingsViewModel.setReaderMemoryBudgetMb(budgetMb: Int) = writePreference { reader.setReaderMemoryBudgetMb(budgetMb) }

internal fun SettingsViewModel.setReaderAutoSplitWidePages(enabled: Boolean) = writePreference { reader.setReaderAutoSplitWidePages(enabled) }

internal fun SettingsViewModel.setReaderImageUpscaleScale(factor: Int) = writePreference { reader.setReaderImageUpscaleScale(factor) }

internal fun SettingsViewModel.setImageLoadConcurrency(threads: Int) = writePreference { reader.setImageLoadConcurrency(threads) }

internal fun SettingsViewModel.setOfflineCleanup(policy: OfflineAutoCleanupPolicy) = writePreference { downloads.setOfflineCleanup(policy) }

internal fun SettingsViewModel.setSeriesRetentionMaxChapters(maxChapters: Int) = writePreference {
        downloads.setSeriesRetentionMaxChapters(maxChapters.coerceAtLeast(0))
    }

internal fun SettingsViewModel.setAutoDeleteReadChapters(enabled: Boolean) = writePreference { downloads.setAutoDeleteReadChapters(enabled) }

internal fun SettingsViewModel.setSeriesAutoCacheCount(count: Int) = writePreference { downloads.setSeriesAutoCacheCount(count) }

internal fun SettingsViewModel.setBackgroundSubscriptionSync(enabled: Boolean) = writePreference { sync.setBackgroundSubscriptionSync(enabled) }

internal fun SettingsViewModel.setUpdateNotificationsEnabled(enabled: Boolean) = writePreference { sync.setUpdateNotificationsEnabled(enabled) }

internal fun SettingsViewModel.setAppLockTimeoutSeconds(seconds: Int) = writePreference {
        if (appLockCoordinator?.state?.value?.allowsOwnerAccess != false) privacy.setAppLockTimeoutSeconds(seconds)
    }

internal fun SettingsViewModel.setPrivacyScreenSecure(enabled: Boolean) = writePreference { privacy.setPrivacyScreenSecure(enabled) }

internal fun SettingsViewModel.setIncognitoMode(enabled: Boolean) = writePreference { privacy.setIncognitoMode(enabled) }

internal fun SettingsViewModel.setSiteIncognito(siteId: SiteId, enabled: Boolean) = writePreference { privacy.setSiteIncognito(siteId, enabled) }

internal fun SettingsViewModel.resetAllFeatureTutorials() = writePreference("已重置全部功能新手引导，重新进入对应页面即可再次查看") {
        tutorials.resetAllTutorials()
    }

internal fun SettingsViewModel.setDownloadUnmeteredOnly(enabled: Boolean) = writePreference { downloads.setDownloadUnmeteredOnly(enabled) }


internal fun SettingsViewModel.setStartupDefaultSiteId(siteId: SiteId?) {
        if (siteId != null && siteRegistry.get(siteId) == null) return
        writePreference { sites.setStartupDefaultSiteId(siteId) }
    }


internal fun SettingsViewModel.setAutoUpdateCheck(enabled: Boolean) = writePreference { sync.setAutoUpdateCheck(enabled) }
