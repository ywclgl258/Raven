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

/** 播放行为与动效偏好。 */
internal class SettingsPlaybackActions(
    val onToggleAutoFullscreen: (Boolean) -> Unit,
    val onSelectQuality: (String) -> Unit,
    val onChangeDefaultSpeed: (Float) -> Unit,
    val onToggleAutoplayVideo: (Boolean) -> Unit,
    val onToggleBackgroundAudio: (Boolean) -> Unit,
    val onToggleAutoPip: (Boolean) -> Unit = {},
    val onToggleReduceMotion: (Boolean) -> Unit = {},
    val onToggleHapticFeedback: (Boolean) -> Unit = {},
)

/** 缓存清理与离线下载策略。 */
internal class SettingsCacheActions(
    val onToggleStreamCache: (Boolean) -> Unit,
    val onToggleSeekCache: (Boolean) -> Unit,
    val onClearReadingCache: () -> Unit,
    val onClearStreamingAndSeekCaches: () -> Unit,
    val onClearImageCache: () -> Unit,
    val onClearAllCaches: () -> Unit,
    val onToggleDownloadUnmeteredOnly: (Boolean) -> Unit,
    val onSelectOfflineCleanup: (OfflineAutoCleanupPolicy) -> Unit,
)

/** 阅读器偏好。 */
internal class SettingsReaderActions(
    val onToggleReaderTapZones: (Boolean) -> Unit,
    val onToggleReaderShowStatusBar: (Boolean) -> Unit,
    val onToggleReaderAutoSplit: (Boolean) -> Unit,
    val onChangeReaderPrefetch: (Int) -> Unit,
    val onChangeReaderMemoryBudget: (Int) -> Unit,
    val onChangeReaderImageUpscaleScale: (Int) -> Unit = {},
    val onToggleTranslateTags: (Boolean) -> Unit,
)

/** 应用锁与 PIN 验证。 */
internal class SettingsSecurityActions(
    val onToggleAppLock: (Boolean) -> Unit,
    val onSelectAppLockTimeout: (Int) -> Unit,
    val onDisableAppLockVerified: VerifyCurrentPin,
    val onConfigureAppPinVerified: SaveVerifiedPin,
    val onClearAppPinVerified: VerifyCurrentPin,
    val onConfigureDecoyPin: SaveVerifiedPin,
    val onClearDecoyPin: VerifyCurrentPin,
)

/** 隐私与无痕模式。 */
internal class SettingsPrivacyActions(
    val onToggleIncognitoMode: (Boolean) -> Unit,
    val onToggleSiteIncognito: (SiteId, Boolean) -> Unit,
    val onToggleSafeCoverMode: (Boolean) -> Unit,
    val onTogglePrivacyScreenSecure: (Boolean) -> Unit,
    val onToggleReduceTransparency: (Boolean) -> Unit,
)

/** 应用更新与通知。 */
internal class SettingsUpdateActions(
    val onToggleAutoUpdateCheck: (Boolean) -> Unit,
    val onManualCheckUpdate: () -> Unit,
    val onDownloadUpdate: () -> Unit,
    val onInstallUpdate: (File) -> Unit,
    val onDismissUpdateSheet: () -> Unit,
    val onToggleUpdateNotifications: (Boolean) -> Unit,
    val onOpenNotificationSettings: (() -> Unit)?,
)

/** 诊断、镜像租约与并发。 */
internal class SettingsDiagnosticsActions(
    val onCopyDirectChange: (Boolean) -> Unit,
    val onOpenDiagnostics: (SiteId?) -> Unit,
    val onRunLiveDiagnostics: (SiteId?) -> Unit,
    val onResetMirrorLease: (SiteId) -> Unit,
    val onChangeImageLoadConcurrency: (Int) -> Unit,
    val onSeriesCacheCount: (Int) -> Unit,
    val onBackupMediaCdnChange: (Boolean) -> Unit = {},
    val onSelectDohPreset: (com.raven.app.core.network.DohPreset) -> Unit = {},
    val onRunDohProbe: (SiteId) -> Unit = {},
    val onBenchmarkMirrors: (SiteId) -> Unit = {},
)

/** 后台同步与剧集保留策略。 */
internal class SettingsSyncActions(
    val onToggleBackgroundSync: (Boolean) -> Unit,
    val onSelectSeriesRetentionMaxChapters: (Int) -> Unit,
    val onToggleAutoDeleteReadChapters: (Boolean) -> Unit,
    val onSelectStartupDefaultSite: (SiteId?) -> Unit,
)

/** 主题、动态色与新手引导。 */
internal class SettingsAppearanceActions(
    val onSelectThemeMode: (ThemeMode) -> Unit,
    val onToggleDynamicColor: (Boolean) -> Unit,
    val onToggleUiSoundEffects: (Boolean) -> Unit,
    val onResetFeatureTutorials: () -> Unit,
)

/** 反馈流与页面级扩展插槽。 */
internal class SettingsPageExtras(
    val feedback: Flow<SettingsFeedback?>,
    val onDismissFeedback: (Long) -> Unit,
    val privacyExtras: @Composable () -> Unit,
)

/** Settings page callbacks grouped by concern. */
internal class SettingsPageActions(
    val playback: SettingsPlaybackActions,
    val cache: SettingsCacheActions,
    val reader: SettingsReaderActions,
    val security: SettingsSecurityActions,
    val privacy: SettingsPrivacyActions,
    val update: SettingsUpdateActions,
    val diagnostics: SettingsDiagnosticsActions,
    val sync: SettingsSyncActions,
    val appearance: SettingsAppearanceActions,
    val extras: SettingsPageExtras,
)

internal fun SettingsViewModel.settingsActions(
    navigator: SettingsNavigator,
    onToggleUpdateNotifications: (Boolean) -> Unit,
    onOpenNotificationSettings: (() -> Unit)?,
    privacyExtras: @Composable () -> Unit,
): SettingsPageActions = SettingsPageActions(
    playback = SettingsPlaybackActions(
        onToggleAutoFullscreen = ::setAutoFullscreen,
        onSelectQuality = ::setPreferredQuality,
        onChangeDefaultSpeed = ::setDefaultPlaybackSpeed,
        onToggleAutoplayVideo = ::setAutoplayVideo,
        onToggleBackgroundAudio = ::setBackgroundAudioPlayback,
        onToggleAutoPip = ::setAutoPipEnabled,
        onToggleReduceMotion = ::setReduceMotion,
        onToggleHapticFeedback = ::setHapticFeedbackEnabled,
    ),
    cache = SettingsCacheActions(
        onToggleStreamCache = ::setStreamCacheEnabled,
        onToggleSeekCache = ::setSeekCacheEnabled,
        onClearReadingCache = ::clearAllReadingCaches,
        onClearStreamingAndSeekCaches = ::clearStreamingAndSeekCaches,
        onClearImageCache = ::clearImageCache,
        onClearAllCaches = ::clearAllCaches,
        onToggleDownloadUnmeteredOnly = ::setDownloadUnmeteredOnly,
        onSelectOfflineCleanup = ::setOfflineCleanup,
    ),
    reader = SettingsReaderActions(
        onToggleReaderTapZones = ::setReaderTapZonesEnabled,
        onToggleReaderShowStatusBar = ::setReaderShowStatusBar,
        onToggleReaderAutoSplit = ::setReaderAutoSplitWidePages,
        onChangeReaderPrefetch = ::setReaderPrefetchPages,
        onChangeReaderMemoryBudget = ::setReaderMemoryBudgetMb,
        onChangeReaderImageUpscaleScale = ::setReaderImageUpscaleScale,
        onToggleTranslateTags = ::setTranslateTags,
    ),
    security = SettingsSecurityActions(
        onToggleAppLock = { enabled -> setAppLockEnabled(enabled) },
        onSelectAppLockTimeout = ::setAppLockTimeoutSeconds,
        onDisableAppLockVerified = { currentPin, bioOk, onResult ->
            setAppLockEnabled(
                enabled = false,
                currentPin = currentPin,
                biometricVerified = bioOk,
                onResult = onResult,
            )
        },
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
    ),
    privacy = SettingsPrivacyActions(
        onToggleIncognitoMode = ::setIncognitoMode,
        onToggleSiteIncognito = ::setSiteIncognito,
        onToggleSafeCoverMode = ::setSafeCoverMode,
        onTogglePrivacyScreenSecure = ::setPrivacyScreenSecure,
        onToggleReduceTransparency = ::setReduceTransparency,
    ),
    update = SettingsUpdateActions(
        onToggleAutoUpdateCheck = ::setAutoUpdateCheck,
        onManualCheckUpdate = { checkForUpdates(manual = true) },
        onDownloadUpdate = ::downloadAvailableUpdate,
        onInstallUpdate = navigator::openAppUpdateInstaller,
        onDismissUpdateSheet = ::dismissUpdateSheet,
        onToggleUpdateNotifications = onToggleUpdateNotifications,
        onOpenNotificationSettings = onOpenNotificationSettings,
    ),
    diagnostics = SettingsDiagnosticsActions(
        onCopyDirectChange = ::setCopyDirectEnabled,
        onOpenDiagnostics = ::prepareDiagnosticsSnapshot,
        onRunLiveDiagnostics = ::runLiveNetworkDiagnostics,
        onResetMirrorLease = ::resetMirrorLease,
        onChangeImageLoadConcurrency = ::setImageLoadConcurrency,
        onSeriesCacheCount = ::setSeriesAutoCacheCount,
        onBackupMediaCdnChange = ::setBackupMediaCdnEnabled,
        onSelectDohPreset = ::selectDohPreset,
        onRunDohProbe = ::runDohProbe,
        onBenchmarkMirrors = ::runMirrorBenchmark,
    ),
    sync = SettingsSyncActions(
        onToggleBackgroundSync = ::setBackgroundSubscriptionSync,
        onSelectSeriesRetentionMaxChapters = ::setSeriesRetentionMaxChapters,
        onToggleAutoDeleteReadChapters = ::setAutoDeleteReadChapters,
        onSelectStartupDefaultSite = ::setStartupDefaultSiteId,
    ),
    appearance = SettingsAppearanceActions(
        onSelectThemeMode = ::setThemeMode,
        onToggleDynamicColor = ::setDynamicColorEnabled,
        onToggleUiSoundEffects = ::setUiSoundEffectsEnabled,
        onResetFeatureTutorials = ::resetAllFeatureTutorials,
    ),
    extras = SettingsPageExtras(
        feedback = feedbackEvents,
        onDismissFeedback = ::acknowledgeFeedback,
        privacyExtras = privacyExtras,
    ),
)
