package com.raven.app.feature.settings

import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.raven.app.core.database.model.OfflineAutoCleanupPolicy
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.ThemeMode
import java.io.File
import kotlinx.coroutines.flow.flowOf

@Composable
fun SettingsScreenContent(
    uiState: SettingsUiState,
    navigator: SettingsNavigator,
    modifier: Modifier = Modifier,
    route: RavenRoute.Settings = RavenRoute.Settings(),
    onToggleReduceTransparency: (Boolean) -> Unit,
    onToggleTranslateTags: (Boolean) -> Unit,
    onToggleAutoFullscreen: (Boolean) -> Unit,
    onSelectQuality: (String) -> Unit,
    onSelectStartupDefaultSite: (SiteId?) -> Unit,
    onChangeDefaultSpeed: (Float) -> Unit,
    onToggleStreamCache: (Boolean) -> Unit,
    onToggleSeekCache: (Boolean) -> Unit,
    onClearReadingCache: () -> Unit,
    onToggleDownloadUnmeteredOnly: (Boolean) -> Unit,
    onSelectOfflineCleanup: (OfflineAutoCleanupPolicy) -> Unit = {},
    onOpenDiagnostics: (SiteId?) -> Unit,
    onRunLiveDiagnostics: (SiteId?) -> Unit,
    onToggleAutoUpdateCheck: (Boolean) -> Unit,
    onManualCheckUpdate: () -> Unit,
    onDownloadUpdate: () -> Unit,
    onInstallUpdate: (File) -> Unit,
    onDismissUpdateSheet: () -> Unit,
    onDismissFeedback: () -> Unit,
    onClearStreamingAndSeekCaches: () -> Unit = {},
    onClearImageCache: () -> Unit = {},
    onClearAllCaches: () -> Unit = {},
    onToggleBackgroundSync: (Boolean) -> Unit = {},
    onSeriesCacheCount: (Int) -> Unit = {},
    onToggleUpdateNotifications: (Boolean) -> Unit = {},
    onOpenNotificationSettings: (() -> Unit)? = null,
    onToggleAutoplayVideo: (Boolean) -> Unit = {},
    onToggleBackgroundAudio: (Boolean) -> Unit = {},
    onToggleAutoPip: (Boolean) -> Unit = {},
    onToggleReaderTapZones: (Boolean) -> Unit = {},
    onToggleReaderShowStatusBar: (Boolean) -> Unit = {},
    onToggleReaderAutoSplit: (Boolean) -> Unit = {},
    onChangeReaderPrefetch: (Int) -> Unit = {},
    onChangeReaderMemoryBudget: (Int) -> Unit = {},
    onToggleIncognitoMode: (Boolean) -> Unit = {},
    onTogglePrivacyScreenSecure: (Boolean) -> Unit = {},
    onToggleAppLock: (Boolean) -> Unit = {},
    onSelectAppLockTimeout: (Int) -> Unit = {},
    onConfigureAppPin: (String, (Boolean) -> Unit) -> Unit = { _, onResult -> onResult(false) },
    onClearAppPin: () -> Unit = {},
    onResetMirrorLease: (SiteId) -> Unit = {},
    onToggleUiSoundEffects: (Boolean) -> Unit = {},
    onChangeImageLoadConcurrency: (Int) -> Unit = {},
    onResetFeatureTutorials: () -> Unit = {},
    onSelectSeriesRetentionMaxChapters: (Int) -> Unit = {},
    onToggleAutoDeleteReadChapters: (Boolean) -> Unit = {},
    onToggleSiteIncognito: (SiteId, Boolean) -> Unit = { _, _ -> },
    onToggleSafeCoverMode: (Boolean) -> Unit = {},
    onDisableAppLockVerified: VerifyCurrentPin = { _, _, done -> completePrivacyAction({ onToggleAppLock(false) }, done) },
    onConfigureAppPinVerified: SaveVerifiedPin = { newPin, _, _, onResult -> onConfigureAppPin(newPin, onResult) },
    onClearAppPinVerified: VerifyCurrentPin = { _, _, done -> completePrivacyAction(onClearAppPin, done) },
    onConfigureDecoyPin: SaveVerifiedPin = { _, _, _, onResult -> onResult(false) },
    onClearDecoyPin: VerifyCurrentPin = { _, _, onResult -> onResult(false) },
    onSelectThemeMode: (ThemeMode) -> Unit = {},
    onToggleDynamicColor: (Boolean) -> Unit = {},
    onToggleReduceMotion: (Boolean) -> Unit = {},
    onToggleHapticFeedback: (Boolean) -> Unit = {},
    onChangeReaderImageUpscaleScale: (Int) -> Unit = {},
    privacyExtras: @Composable () -> Unit = {},
) = SettingsPage(uiState, navigator, route, modifier, SettingsPageActions(
    onToggleReduceTransparency, onToggleTranslateTags, onToggleAutoFullscreen, onSelectQuality,
    onSelectStartupDefaultSite, onChangeDefaultSpeed, onToggleStreamCache, onToggleSeekCache, onClearReadingCache,
    onToggleDownloadUnmeteredOnly, onSelectOfflineCleanup, onOpenDiagnostics, onRunLiveDiagnostics,
    onToggleAutoUpdateCheck, onManualCheckUpdate, onDownloadUpdate, onInstallUpdate, onDismissUpdateSheet,
    remember(uiState.feedbackMessage) { flowOf(uiState.feedbackMessage?.let { SettingsFeedback(0L, it) }) },
    { onDismissFeedback() }, onClearStreamingAndSeekCaches, onClearImageCache, onClearAllCaches, onToggleBackgroundSync,
    onSeriesCacheCount, onToggleUpdateNotifications, onOpenNotificationSettings,
    onToggleAutoplayVideo, onToggleBackgroundAudio, onToggleReaderTapZones, onToggleReaderShowStatusBar,
    onToggleReaderAutoSplit, onChangeReaderPrefetch, onChangeReaderMemoryBudget, onToggleIncognitoMode,
    onTogglePrivacyScreenSecure, onToggleAppLock, onSelectAppLockTimeout, onResetMirrorLease,
    onToggleUiSoundEffects, onChangeImageLoadConcurrency, onResetFeatureTutorials,
    onSelectSeriesRetentionMaxChapters, onToggleAutoDeleteReadChapters, onToggleSiteIncognito,
    onToggleSafeCoverMode, onDisableAppLockVerified, onConfigureAppPinVerified, onClearAppPinVerified,
    onConfigureDecoyPin, onClearDecoyPin, privacyExtras, onSelectThemeMode, onToggleDynamicColor,
    onToggleReduceMotion, onToggleHapticFeedback, onChangeReaderImageUpscaleScale, onToggleAutoPip,
))

private fun completePrivacyAction(action: () -> Unit, onResult: (Boolean) -> Unit) {
    action()
    onResult(true)
}
