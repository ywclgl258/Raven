package com.raven.app.feature.settings

import androidx.compose.runtime.Composable
import com.raven.app.core.database.model.OfflineAutoCleanupPolicy
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.ThemeMode
import java.io.File
import kotlinx.coroutines.flow.Flow

typealias SaveVerifiedPin = (
    newPin: String, currentPin: String?, biometricVerified: Boolean, onResult: (Boolean) -> Unit,
) -> Unit

typealias VerifyCurrentPin = (
    currentPin: String?, biometricVerified: Boolean, onResult: (Boolean) -> Unit,
) -> Unit

internal class SettingsPageActions(
    val onToggleReduceTransparency: (Boolean) -> Unit,
    val onToggleTranslateTags: (Boolean) -> Unit,
    val onToggleAutoFullscreen: (Boolean) -> Unit,
    val onSelectQuality: (String) -> Unit,
    val onSelectStartupDefaultSite: (SiteId?) -> Unit,
    val onChangeDefaultSpeed: (Float) -> Unit,
    val onToggleStreamCache: (Boolean) -> Unit,
    val onToggleSeekCache: (Boolean) -> Unit,
    val onClearReadingCache: () -> Unit,
    val onToggleDownloadUnmeteredOnly: (Boolean) -> Unit,
    val onSelectOfflineCleanup: (OfflineAutoCleanupPolicy) -> Unit,
    val onOpenDiagnostics: (SiteId?) -> Unit,
    val onRunLiveDiagnostics: (SiteId?) -> Unit,
    val onToggleAutoUpdateCheck: (Boolean) -> Unit,
    val onManualCheckUpdate: () -> Unit,
    val onDownloadUpdate: () -> Unit,
    val onInstallUpdate: (File) -> Unit,
    val onDismissUpdateSheet: () -> Unit,
    val feedback: Flow<SettingsFeedback?>,
    val onDismissFeedback: (Long) -> Unit,
    val onClearStreamingAndSeekCaches: () -> Unit,
    val onClearImageCache: () -> Unit,
    val onClearAllCaches: () -> Unit,
    val onToggleBackgroundSync: (Boolean) -> Unit,
    val onSeriesCacheCount: (Int) -> Unit,
    val onToggleUpdateNotifications: (Boolean) -> Unit,
    val onOpenNotificationSettings: (() -> Unit)?,
    val onToggleAutoplayVideo: (Boolean) -> Unit,
    val onToggleBackgroundAudio: (Boolean) -> Unit,
    val onToggleReaderTapZones: (Boolean) -> Unit,
    val onToggleReaderShowStatusBar: (Boolean) -> Unit,
    val onToggleReaderAutoSplit: (Boolean) -> Unit,
    val onChangeReaderPrefetch: (Int) -> Unit,
    val onChangeReaderMemoryBudget: (Int) -> Unit,
    val onToggleIncognitoMode: (Boolean) -> Unit,
    val onTogglePrivacyScreenSecure: (Boolean) -> Unit,
    val onToggleAppLock: (Boolean) -> Unit,
    val onSelectAppLockTimeout: (Int) -> Unit,
    val onResetMirrorLease: (SiteId) -> Unit,
    val onToggleUiSoundEffects: (Boolean) -> Unit,
    val onChangeImageLoadConcurrency: (Int) -> Unit,
    val onResetFeatureTutorials: () -> Unit,
    val onSelectSeriesRetentionMaxChapters: (Int) -> Unit,
    val onToggleAutoDeleteReadChapters: (Boolean) -> Unit,
    val onToggleSiteIncognito: (SiteId, Boolean) -> Unit,
    val onToggleSafeCoverMode: (Boolean) -> Unit,
    val onDisableAppLockVerified: VerifyCurrentPin,
    val onConfigureAppPinVerified: SaveVerifiedPin,
    val onClearAppPinVerified: VerifyCurrentPin,
    val onConfigureDecoyPin: SaveVerifiedPin,
    val onClearDecoyPin: VerifyCurrentPin,
    val privacyExtras: @Composable () -> Unit,
    val onSelectThemeMode: (ThemeMode) -> Unit,
    val onToggleDynamicColor: (Boolean) -> Unit,
    val onToggleReduceMotion: (Boolean) -> Unit = {},
    val onToggleHapticFeedback: (Boolean) -> Unit = {},
    val onChangeReaderImageUpscaleScale: (Int) -> Unit = {},
    val onToggleAutoPip: (Boolean) -> Unit = {},
)

internal fun SettingsViewModel.settingsActions(
    navigator: SettingsNavigator,
    onToggleUpdateNotifications: (Boolean) -> Unit,
    onOpenNotificationSettings: (() -> Unit)?,
    privacyExtras: @Composable () -> Unit,
): SettingsPageActions = SettingsPageActions(
    onToggleReduceTransparency = ::setReduceTransparency,
    onToggleUiSoundEffects = ::setUiSoundEffectsEnabled,
    onToggleTranslateTags = ::setTranslateTags,
    onToggleAutoFullscreen = ::setAutoFullscreen,
    onSelectQuality = ::setPreferredQuality,
    onSelectStartupDefaultSite = ::setStartupDefaultSiteId,
    onChangeDefaultSpeed = ::setDefaultPlaybackSpeed,
    onToggleStreamCache = ::setStreamCacheEnabled,
    onToggleSeekCache = ::setSeekCacheEnabled,
    onClearReadingCache = ::clearAllReadingCaches,
    onClearStreamingAndSeekCaches = ::clearStreamingAndSeekCaches,
    onClearImageCache = ::clearImageCache,
    onClearAllCaches = ::clearAllCaches,
    onToggleDownloadUnmeteredOnly = ::setDownloadUnmeteredOnly,
    onSelectOfflineCleanup = ::setOfflineCleanup,
    onSelectSeriesRetentionMaxChapters = ::setSeriesRetentionMaxChapters,
    onToggleAutoDeleteReadChapters = ::setAutoDeleteReadChapters,
    onToggleBackgroundSync = ::setBackgroundSubscriptionSync,
    onSeriesCacheCount = ::setSeriesAutoCacheCount,
    onToggleAutoplayVideo = ::setAutoplayVideo,
    onToggleBackgroundAudio = ::setBackgroundAudioPlayback,
    onToggleReaderTapZones = ::setReaderTapZonesEnabled,
    onToggleReaderShowStatusBar = ::setReaderShowStatusBar,
    onToggleReaderAutoSplit = ::setReaderAutoSplitWidePages,
    onChangeReaderPrefetch = ::setReaderPrefetchPages,
    onChangeReaderMemoryBudget = ::setReaderMemoryBudgetMb,
    onChangeImageLoadConcurrency = ::setImageLoadConcurrency,
    onToggleIncognitoMode = ::setIncognitoMode,
    onToggleSiteIncognito = ::setSiteIncognito,
    onToggleSafeCoverMode = ::setSafeCoverMode,
    onTogglePrivacyScreenSecure = ::setPrivacyScreenSecure,
    onToggleAppLock = { enabled -> setAppLockEnabled(enabled) },
    onDisableAppLockVerified = { currentPin, bioOk, onResult ->
        setAppLockEnabled(
            enabled = false,
            currentPin = currentPin,
            biometricVerified = bioOk,
            onResult = onResult,
        )
    },
    onSelectAppLockTimeout = ::setAppLockTimeoutSeconds,
    onConfigureAppPinVerified = { newPin, currentPin, bioOk, onResult ->
        configureAppPin(
            pin = newPin,
            onResult = onResult,
            currentPin = currentPin,
            biometricVerified = bioOk,
        )
    },
    onClearAppPinVerified = { currentPin, bioOk, onResult ->
        clearAppPin(
            currentPin = currentPin,
            biometricVerified = bioOk,
            onResult = onResult,
        )
    },
    onConfigureDecoyPin = { decoyPin, mainPin, bioOk, onResult ->
        configureDecoyPin(
            decoyPin = decoyPin,
            currentMainPin = mainPin,
            biometricVerified = bioOk,
            onResult = onResult,
        )
    },
    onClearDecoyPin = { mainPin, bioOk, onResult ->
        clearDecoyPin(
            currentMainPin = mainPin,
            biometricVerified = bioOk,
            onResult = onResult,
        )
    },
    onOpenDiagnostics = ::prepareDiagnosticsSnapshot,
    onRunLiveDiagnostics = ::runLiveNetworkDiagnostics,
    onResetMirrorLease = ::resetMirrorLease,
    onToggleAutoUpdateCheck = ::setAutoUpdateCheck,
    onManualCheckUpdate = { checkForUpdates(manual = true) },
    onDownloadUpdate = ::downloadAvailableUpdate,
    onInstallUpdate = navigator::openAppUpdateInstaller,
    onDismissUpdateSheet = ::dismissUpdateSheet,
    feedback = feedbackEvents,
    onDismissFeedback = ::acknowledgeFeedback,
    onResetFeatureTutorials = ::resetAllFeatureTutorials,
    onToggleUpdateNotifications = onToggleUpdateNotifications,
    onOpenNotificationSettings = onOpenNotificationSettings,
    privacyExtras = privacyExtras,
    onSelectThemeMode = ::setThemeMode,
    onToggleDynamicColor = ::setDynamicColorEnabled,
    onToggleReduceMotion = ::setReduceMotion,
    onToggleHapticFeedback = ::setHapticFeedbackEnabled,
    onChangeReaderImageUpscaleScale = ::setReaderImageUpscaleScale,
    onToggleAutoPip = ::setAutoPipEnabled,
)
