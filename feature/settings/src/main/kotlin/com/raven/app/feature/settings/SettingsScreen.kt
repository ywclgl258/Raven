package com.raven.app.feature.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenCollapsingLargeTitleTopBar
import com.raven.app.core.designsystem.component.RavenExpandableSection
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenFilterChipRow
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.component.RavenLargeTitleHeader
import com.raven.app.core.designsystem.component.RavenListDetailItem
import com.raven.app.core.designsystem.component.RavenListDetailLayout
import com.raven.app.core.designsystem.component.RavenScrollToTopButton
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.component.rememberRavenLargeTitleCollapseFraction
import com.raven.app.core.designsystem.component.resolveListDetailExpanded
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.rememberRavenWindowWidthDp
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.database.model.OfflineAutoCleanupPolicy
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.security.PrivacyLockStore
import java.io.File
import org.koin.androidx.compose.koinViewModel

private enum class SettingsSheetKind {
    NONE,
    STARTUP_DEFAULT_SITE,
    QUALITY,
    DIAGNOSTICS,
    LICENSES,
    PIN_SETUP,
    VERIFY_DISABLE_LOCK,
    DECOY_PIN_SETUP,
    SITE_INCOGNITO,
}

private enum class SettingsGroup(val key: String, val label: String) {
    GENERAL("section_general_appearance", "通用与外观"),
    PLAYBACK("section_video_playback", "视频播放"),
    READING("section_comic_photo_reading", "漫画与写真阅读"),
    STORAGE("section_download_storage_cache", "下载、存储与缓存"),
    SYNC("section_notification_background_sync", "通知与后台同步"),
    SITES("section_sites_filter_network", "站点、过滤与网络"),
    PRIVACY("section_privacy_security", "隐私与安全"),
    ABOUT("section_data_about", "数据与关于"),
}

private fun LazyListScope.settingsGroup(
    group: SettingsGroup,
    selectedGroup: SettingsGroup?,
    content: @Composable LazyItemScope.() -> Unit,
) {
    if (selectedGroup == null || selectedGroup == group) {
        item(key = group.key) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            ) {
                content()
            }
        }
    }
}

@Composable
fun SettingsScreen(
    navigator: SettingsNavigator,
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = koinViewModel(),
    route: RavenRoute.Settings = RavenRoute.Settings(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    val context = LocalContext.current
    var notificationsAllowed by remember(context) {
        mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled())
    }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notificationsAllowed = NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshOverview()
        notificationsAllowed = NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    SettingsScreenContent(
        uiState = uiState,
        navigator = navigator,
        route = route,
        onToggleReduceTransparency = viewModel::setReduceTransparency,
        onToggleUiSoundEffects = viewModel::setUiSoundEffectsEnabled,
        onToggleTranslateTags = viewModel::setTranslateTags,
        onToggleAutoFullscreen = viewModel::setAutoFullscreen,
        onSelectQuality = viewModel::setPreferredQuality,
        onSelectStartupDefaultSite = viewModel::setStartupDefaultSiteId,
        onChangeDefaultSpeed = viewModel::setDefaultPlaybackSpeed,
        onToggleStreamCache = viewModel::setStreamCacheEnabled,
        onToggleSeekCache = viewModel::setSeekCacheEnabled,
        onClearReadingCache = viewModel::clearAllReadingCaches,
        onClearStreamingAndSeekCaches = viewModel::clearStreamingAndSeekCaches,
        onClearImageCache = viewModel::clearImageCache,
        onClearAllCaches = viewModel::clearAllCaches,
        onToggleDownloadUnmeteredOnly = viewModel::setDownloadUnmeteredOnly,
        onSelectOfflineCleanup = viewModel::setOfflineCleanup,
        onSelectSeriesRetentionMaxChapters = viewModel::setSeriesRetentionMaxChapters,
        onToggleAutoDeleteReadChapters = viewModel::setAutoDeleteReadChapters,
        onToggleBackgroundSync = viewModel::setBackgroundSubscriptionSync,
        onSeriesCacheCount = viewModel::setSeriesAutoCacheCount,
        onToggleUpdateNotifications = { enabled ->
            viewModel.setUpdateNotificationsEnabled(enabled)
            if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        },
        onOpenNotificationSettings = if (notificationsAllowed) null else ({
            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            } else {
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
            }
            context.startActivity(intent)
        }),
        onToggleBlockedTermsEnabled = viewModel::setBlockedTermsEnabled,
        onToggleBlockTagsGlobally = viewModel::setBlockTagsGlobally,
        onToggleAutoplayVideo = viewModel::setAutoplayVideo,
        onToggleBackgroundAudio = viewModel::setBackgroundAudioPlayback,
        onToggleReaderTapZones = viewModel::setReaderTapZonesEnabled,
        onToggleReaderShowStatusBar = viewModel::setReaderShowStatusBar,
        onToggleReaderAutoSplit = viewModel::setReaderAutoSplitWidePages,
        onChangeReaderPrefetch = viewModel::setReaderPrefetchPages,
        onChangeReaderMemoryBudget = viewModel::setReaderMemoryBudgetMb,
        onChangeImageLoadConcurrency = viewModel::setImageLoadConcurrency,
        onToggleIncognitoMode = viewModel::setIncognitoMode,
        onToggleSiteIncognito = viewModel::setSiteIncognito,
        onToggleSafeCoverMode = viewModel::setSafeCoverMode,
        onTogglePrivacyScreenSecure = viewModel::setPrivacyScreenSecure,
        onToggleAppLock = { enabled -> viewModel.setAppLockEnabled(enabled) },
        onDisableAppLockVerified = { currentPin, bioOk, onResult ->
            viewModel.setAppLockEnabled(
                enabled = false,
                currentPin = currentPin,
                biometricVerified = bioOk,
                onResult = onResult,
            )
        },
        onSelectAppLockTimeout = viewModel::setAppLockTimeoutSeconds,
        onConfigureAppPin = { pin, onResult -> viewModel.configureAppPin(pin, onResult) },
        onConfigureAppPinVerified = { newPin, currentPin, bioOk, onResult ->
            viewModel.configureAppPin(
                pin = newPin,
                onResult = onResult,
                currentPin = currentPin,
                biometricVerified = bioOk,
            )
        },
        onClearAppPin = { viewModel.clearAppPin() },
        onClearAppPinVerified = { currentPin, bioOk, onResult ->
            viewModel.clearAppPin(
                currentPin = currentPin,
                biometricVerified = bioOk,
                onResult = onResult,
            )
        },
        onConfigureDecoyPin = { decoyPin, mainPin, bioOk, onResult ->
            viewModel.configureDecoyPin(
                decoyPin = decoyPin,
                currentMainPin = mainPin,
                biometricVerified = bioOk,
                onResult = onResult,
            )
        },
        onClearDecoyPin = { mainPin, bioOk, onResult ->
            viewModel.clearDecoyPin(
                currentMainPin = mainPin,
                biometricVerified = bioOk,
                onResult = onResult,
            )
        },
        privacyExtras = {
            LauncherAppearanceSettings()
            if (!uiState.isDecoySession) {
                PrivateSpaceSettings()
            }
        },
        onOpenDiagnostics = viewModel::prepareDiagnosticsSnapshot,
        onRunLiveDiagnostics = viewModel::runLiveNetworkDiagnostics,
        onResetMirrorLease = viewModel::resetMirrorLease,
        onToggleAutoUpdateCheck = viewModel::setAutoUpdateCheck,
        onManualCheckUpdate = { viewModel.checkForUpdates(manual = true) },
        onDownloadUpdate = viewModel::downloadAvailableUpdate,
        onInstallUpdate = navigator::openAppUpdateInstaller,
        onDismissUpdateSheet = viewModel::dismissUpdateSheet,
        onDismissFeedback = viewModel::clearFeedback,
        onResetFeatureTutorials = viewModel::resetAllFeatureTutorials,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreenContent(
    uiState: SettingsUiState,
    navigator: SettingsNavigator,
    route: RavenRoute.Settings = RavenRoute.Settings(),
    modifier: Modifier = Modifier,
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
    onToggleBlockTagsGlobally: (Boolean) -> Unit = {},
    onToggleAutoplayVideo: (Boolean) -> Unit = {},
    onToggleBackgroundAudio: (Boolean) -> Unit = {},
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
    onToggleBlockedTermsEnabled: (Boolean) -> Unit = {},
    onSelectSeriesRetentionMaxChapters: (Int) -> Unit = {},
    onToggleAutoDeleteReadChapters: (Boolean) -> Unit = {},
    onToggleSiteIncognito: (SiteId, Boolean) -> Unit = { _, _ -> },
    onToggleSafeCoverMode: (Boolean) -> Unit = {},
    onDisableAppLockVerified: (currentPin: String?, biometricVerified: Boolean, onResult: (Boolean) -> Unit) -> Unit =
        { _, _, onResult ->
            onToggleAppLock(false)
            onResult(true)
        },
    onConfigureAppPinVerified: (newPin: String, currentPin: String?, biometricVerified: Boolean, onResult: (Boolean) -> Unit) -> Unit =
        { newPin, _, _, onResult -> onConfigureAppPin(newPin, onResult) },
    onClearAppPinVerified: (currentPin: String?, biometricVerified: Boolean, onResult: (Boolean) -> Unit) -> Unit =
        { _, _, onResult ->
            onClearAppPin()
            onResult(true)
        },
    onConfigureDecoyPin: (decoyPin: String, currentMainPin: String?, biometricVerified: Boolean, onResult: (Boolean) -> Unit) -> Unit =
        { _, _, _, onResult -> onResult(false) },
    onClearDecoyPin: (currentMainPin: String?, biometricVerified: Boolean, onResult: (Boolean) -> Unit) -> Unit =
        { _, _, onResult -> onResult(false) },
    privacyExtras: @Composable () -> Unit = {},
) {
    val colors = LocalRavenColors.current
    val density = LocalDensity.current
    val isWide = resolveListDetailExpanded(rememberRavenWindowWidthDp())
    val compactListState = rememberLazyListState()
    val detailListState = rememberLazyListState()
    val compactCollapseFraction by rememberRavenLargeTitleCollapseFraction(listState = compactListState)
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    var measuredTopBarHeightDp by remember { mutableStateOf(0.dp) }
    val topBarClearance = if (measuredTopBarHeightDp > 0.dp) {
        measuredTopBarHeightDp
    } else {
        statusBarTop + 60.dp
    }
    val showAccounts = route.section == "accounts"
    val showPrivacy = route.section == "privacy"
    val requestedDiagnostics = route.diagnosticsSiteId?.takeIf(String::isNotBlank)?.let(SiteId::of)
    var selectedGroup by rememberSaveable(route.section, route.diagnosticsSiteId) {
        mutableStateOf(when {
            showPrivacy -> SettingsGroup.PRIVACY
            showAccounts || requestedDiagnostics != null -> SettingsGroup.SITES
            else -> SettingsGroup.GENERAL
        })
    }
    var activeSheet by rememberSaveable { mutableStateOf(SettingsSheetKind.NONE) }
    var accountsExpanded by rememberSaveable(route.section) { mutableStateOf(showAccounts) }
    LaunchedEffect(route) {
        // Item 0 in compact single-pane mode is RavenLargeTitleHeader.
        if (showAccounts) compactListState.scrollToItem(SettingsGroup.SITES.ordinal + 1)
        if (showPrivacy) compactListState.scrollToItem(SettingsGroup.PRIVACY.ordinal + 1)
        if (requestedDiagnostics != null) {
            onOpenDiagnostics(requestedDiagnostics)
            activeSheet = SettingsSheetKind.DIAGNOSTICS
        }
    }

    val activeSite = uiState.activeSite
    val activeSiteId = activeSite?.id ?: uiState.settings.activeSiteId
    val signedInCount = uiState.authSites.count { it.authState.isAuthenticated }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("settings_screen"),
    ) {
        val feedback = uiState.feedbackMessage
        val snackbarHost = remember { SnackbarHostState() }
        // 结果跟着用户当前位置走，不再只在列表顶部那条看不见的 banner 里。
        LaunchedEffect(feedback) {
            if (!feedback.isNullOrBlank()) {
                snackbarHost.showSnackbar(feedback, duration = SnackbarDuration.Short)
                onDismissFeedback()
            }
        }

        RavenListDetailLayout(
            modifier = Modifier.fillMaxSize(),
            listPane = {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().testTag("settings_category_list"),
                    contentPadding = PaddingValues(
                        start = 12.dp,
                        end = 12.dp,
                        top = topBarClearance + 12.dp,
                        bottom = 12.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(SettingsGroup.entries, key = { it.key }) { group ->
                        RavenListDetailItem(
                            label = group.label,
                            selected = selectedGroup == group,
                            onClick = {
                                if (selectedGroup != group) {
                                    selectedGroup = group
                                    detailListState.requestScrollToItem(0)
                                }
                            },
                        )
                    }
                }
            },
        ) { expanded ->
        val listState = if (expanded) detailListState else compactListState
        val groupFilter = selectedGroup.takeIf { expanded }
        Box(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(
                    top = if (expanded) topBarClearance + 14.dp else topBarClearance,
                    bottom = 24.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("settings_list"),
            ) {
            if (!expanded) {
                item(key = "settings_large_title_header") {
                    RavenLargeTitleHeader(
                        title = "设置",
                        subtitle = "渡鸦 Raven 偏好与安全中心",
                        collapseFraction = compactCollapseFraction,
                        topSpacerHeight = 0.dp,
                        applyStatusBarsPadding = false,
                    )
                }
            }
            // 1. 通用与外观
            settingsGroup(SettingsGroup.GENERAL, groupFilter) {
                SettingsGeneralGroup(
                    title = SettingsGroup.GENERAL.label,
                    uiState = uiState,
                    onOpenStartupDefaultSitePicker = { activeSheet = SettingsSheetKind.STARTUP_DEFAULT_SITE },
                    onToggleReduceTransparency = onToggleReduceTransparency,
                    onToggleUiSoundEffects = onToggleUiSoundEffects,
                    onToggleTranslateTags = onToggleTranslateTags,
                    onOpenTagDictionary = navigator::openTagDictionary,
                    onResetFeatureTutorials = onResetFeatureTutorials,
                )
            }

            // 2. 视频播放
            settingsGroup(SettingsGroup.PLAYBACK, groupFilter) {
                SettingsVideoPlaybackGroup(
                    title = SettingsGroup.PLAYBACK.label,
                    uiState = uiState,
                    onOpenQualityPicker = { activeSheet = SettingsSheetKind.QUALITY },
                    onChangeDefaultSpeed = onChangeDefaultSpeed,
                    onToggleAutoplayVideo = onToggleAutoplayVideo,
                    onToggleAutoFullscreen = onToggleAutoFullscreen,
                    onToggleBackgroundAudio = onToggleBackgroundAudio,
                    onToggleStreamCache = onToggleStreamCache,
                    onToggleSeekCache = onToggleSeekCache,
                )
            }

            // 3. 漫画与写真阅读
            settingsGroup(SettingsGroup.READING, groupFilter) {
                SettingsReadingGroup(
                    title = SettingsGroup.READING.label,
                    uiState = uiState,
                    onToggleReaderTapZones = onToggleReaderTapZones,
                    onToggleReaderShowStatusBar = onToggleReaderShowStatusBar,
                    onToggleReaderAutoSplit = onToggleReaderAutoSplit,
                    onChangeReaderPrefetch = onChangeReaderPrefetch,
                    onChangeReaderMemoryBudget = onChangeReaderMemoryBudget,
                    onChangeImageLoadConcurrency = onChangeImageLoadConcurrency,
                )
            }

            // 4. 下载、存储与缓存
            settingsGroup(SettingsGroup.STORAGE, groupFilter) {
                SettingsStorageCacheGroup(
                    title = SettingsGroup.STORAGE.label,
                    uiState = uiState,
                    onToggleDownloadUnmeteredOnly = onToggleDownloadUnmeteredOnly,
                    onSelectOfflineCleanup = onSelectOfflineCleanup,
                    onSelectSeriesRetentionMaxChapters = onSelectSeriesRetentionMaxChapters,
                    onToggleAutoDeleteReadChapters = onToggleAutoDeleteReadChapters,
                    onOpenStorageMigration = navigator::openStorageMigration,
                    onOpenStorageHealth = navigator::openStorageHealth,
                    onOpenDuplicateScanner = navigator::openDuplicateScanner,
                    onClearReadingCache = onClearReadingCache,
                    onClearStreamingAndSeekCaches = onClearStreamingAndSeekCaches,
                    onClearImageCache = onClearImageCache,
                    onClearAllCaches = onClearAllCaches,
                )
            }

            // 5. 通知与后台同步
            settingsGroup(SettingsGroup.SYNC, groupFilter) {
                RavenGroupedSection(
                    title = SettingsGroup.SYNC.label,
                    footer = "后台同步仅在联网时执行；通知摘要遵循隐私红线，开启应用锁或无痕模式时自动脱敏。",
                ) {
                    RavenGroupedSwitchRow(
                        title = "后台检查订阅更新",
                        subtitle = "联网时约每 12 小时检查标签、保存的搜索和追更作品",
                        icon = RavenIcons.Outlined.Sync,
                        checked = uiState.settings.backgroundSubscriptionSync,
                        onCheckedChange = onToggleBackgroundSync,
                        modifier = Modifier.testTag("settings_background_sync_switch"),
                    )
                    RavenGroupedDivider(insetWithIcon = true)
                    SeriesAutoCacheSettings(uiState.settings.seriesAutoCacheCount, onSeriesCacheCount)
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedSwitchRow(
                        title = "收件箱更新通知",
                        subtitle = "后台发现新内容时发送摘要",
                        icon = RavenIcons.Outlined.Notifications,
                        checked = uiState.settings.updateNotificationsEnabled,
                        onCheckedChange = onToggleUpdateNotifications,
                        modifier = Modifier.testTag("settings_update_notifications_switch"),
                    )
                    if (uiState.settings.updateNotificationsEnabled && onOpenNotificationSettings != null) {
                        RavenGroupedDivider(insetWithIcon = true)
                        RavenGroupedRow(
                            title = "开启系统通知权限",
                            icon = RavenIcons.Outlined.Notifications,
                            showChevron = true,
                            onClick = onOpenNotificationSettings,
                        )
                    }
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedRow(
                        title = "WebDAV 云同步",
                        subtitle = if (uiState.settings.webDavAutoSync.hasConflict) "发现远端更新，需要确认合并" else "配置或查看加密同步状态",
                        icon = RavenIcons.Outlined.Sync,
                        showChevron = true,
                        onClick = navigator::openWebDav,
                    )
                }
            }

            // 6. 站点、过滤与网络
            settingsGroup(SettingsGroup.SITES, groupFilter) {
                RavenGroupedSection(
                    title = SettingsGroup.SITES.label,
                    footer = "所有站点 Cookie 与 Bearer 令牌统一经 AndroidKeyStore AES-256-GCM 加密隔离，绝不发往媒体 CDN 或更新服务器。",
                ) {
                    RavenExpandableSection(
                        expanded = accountsExpanded,
                        onExpandedChange = { accountsExpanded = it },
                        title = "管理站点账号",
                        subtitle = "支持 ${uiState.authSites.size} 个认证站点的独立登录与注销",
                        value = "$signedInCount / ${uiState.authSites.size} 已登录",
                        icon = RavenIcons.Outlined.Security,
                        modifier = Modifier.testTag("settings_manage_accounts_toggle"),
                    ) {
                        uiState.authSites.sortedByDescending { it.descriptor.id == activeSiteId }.forEach { entry ->
                            RavenGroupedDivider(insetWithIcon = true)
                            RavenGroupedRow(
                                title = entry.descriptor.displayName,
                                iconTint = if (entry.descriptor.id == activeSiteId) colors.crimson else colors.inkPrimary,
                                subtitle = if (entry.authState.isAuthenticated) {
                                    entry.authState.username ?: "已加密登录"
                                } else {
                                    entry.descriptor.defaultHost
                                },
                                showChevron = true,
                                trailingContent = {
                                    RavenStatusPill(
                                        text = if (entry.authState.isAuthenticated) "已登录" else "未登录",
                                        tone = if (entry.authState.isAuthenticated) {
                                            RavenStatusTone.SUCCESS
                                        } else {
                                            RavenStatusTone.NEUTRAL
                                        },
                                    )
                                },
                                onClick = { navigator.openSiteAccount(entry.descriptor.id) },
                                modifier = Modifier.testTag("settings_account_site_${entry.descriptor.id.value}"),
                            )
                        }
                    }

                    RavenGroupedDivider(insetWithIcon = true)
                    ChallengeSessionSettingsRow(
                        onLaunchChallenge = { siteId -> navigator.launchChallengeVerification(siteId) },
                        snackbarHostState = snackbarHost,
                    )

                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedRow(
                        title = "站点屏蔽词",
                        subtitle = activeSite?.let { "管理 ${it.displayName} 的标签与关键词屏蔽规则" }
                            ?: "管理当前站点屏蔽词",
                        value = "${uiState.activeSiteBlockedTermsCount} 条",
                        icon = RavenIcons.Outlined.Block,
                        showChevron = true,
                        onClick = { navigator.openBlockedTerms(activeSiteId) },
                        modifier = Modifier.testTag("settings_blocked_terms_row"),
                    )
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedSwitchRow(
                        title = "启用屏蔽词过滤",
                        subtitle = "关闭后可临时查看全部条目，保留规则列表不丢失",
                        icon = RavenIcons.Outlined.VisibilityOff,
                        checked = uiState.settings.blockedTermsEnabled,
                        onCheckedChange = onToggleBlockedTermsEnabled,
                        modifier = Modifier.testTag("settings_blocked_terms_enabled_switch"),
                    )
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedSwitchRow(
                        title = "长按屏蔽默认作用于全局",
                        subtitle = "开启后长按作品标签屏蔽会默认加入全局规则，否则仅对当前站点生效",
                        icon = RavenIcons.Outlined.Public,
                        checked = uiState.settings.blockTagsGlobally,
                        onCheckedChange = onToggleBlockTagsGlobally,
                        modifier = Modifier.testTag("settings_block_tags_globally_switch"),
                    )
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedRow(
                        title = "网络诊断与镜像状态",
                        subtitle = "查看系统代理、路由纪元 #${uiState.routeEpoch}、站点镜像租约与 DNS/TLS 实测",
                        value = if (uiState.isConnectedNetwork) "在线" else "离线",
                        icon = RavenIcons.Outlined.NetworkCheck,
                        showChevron = true,
                        onClick = {
                            onOpenDiagnostics(activeSiteId)
                            activeSheet = SettingsSheetKind.DIAGNOSTICS
                        },
                        modifier = Modifier.testTag("settings_network_diagnostics_row"),
                    )
                }
            }

            // 7. 隐私与安全
            settingsGroup(SettingsGroup.PRIVACY, groupFilter) {
                RavenGroupedSection(
                    title = SettingsGroup.PRIVACY.label,
                    footer = "无痕模式会停止写入新的搜索、观影与阅读历史；PIN 锁与访客 PIN 均使用加盐 PBKDF2 + AndroidKeyStore 加密校验，绝不纳入导出备份。",
                ) {
                    RavenGroupedSwitchRow(
                        title = "无痕模式",
                        subtitle = "暂停写入新历史记录与搜索联想痕迹",
                        icon = RavenIcons.Outlined.VisibilityOff,
                        checked = uiState.settings.incognitoMode,
                        onCheckedChange = onToggleIncognitoMode,
                        modifier = Modifier.testTag("settings_incognito_switch"),
                    )
                    RavenGroupedDivider(insetWithIcon = true)
                    val incognitoCount = uiState.settings.incognitoSiteIds.size
                    RavenGroupedRow(
                        title = "按站点自动无痕",
                        subtitle = "为指定敏感站点独立启用无痕浏览，不记录历史与首页续看",
                        value = if (incognitoCount > 0) "已选 $incognitoCount 站" else "未设置",
                        icon = RavenIcons.Outlined.Public,
                        showChevron = true,
                        onClick = { activeSheet = SettingsSheetKind.SITE_INCOGNITO },
                        modifier = Modifier.testTag("settings_site_incognito_row"),
                    )
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedSwitchRow(
                        title = "一键封面模糊（安全视图）",
                        subtitle = if (uiState.isDecoySession) {
                            "当前处于访客安全视图，已强制启用封面模糊保护"
                        } else {
                            "公共场合瞬时对全应用封面启用高斯模糊或深曜石遮罩（Boss Key）"
                        },
                        icon = RavenIcons.Outlined.BlurOn,
                        checked = uiState.safeCoverMode,
                        enabled = !uiState.isDecoySession,
                        onCheckedChange = onToggleSafeCoverMode,
                        modifier = Modifier.testTag("settings_safe_cover_mode_switch"),
                    )
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedSwitchRow(
                        title = "全局防截屏保护 (FLAG_SECURE)",
                        subtitle = "禁止系统截屏、录屏及多任务最近列表缩略图预览",
                        icon = RavenIcons.Outlined.PrivacyTip,
                        checked = uiState.settings.privacyScreenSecure,
                        onCheckedChange = onTogglePrivacyScreenSecure,
                        modifier = Modifier.testTag("settings_screen_secure_switch"),
                    )
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedSwitchRow(
                        title = "应用启动 PIN 锁",
                        subtitle = if (uiState.hasAppPin) "已配置 4–8 位数字解锁码（关闭前需校验主 PIN 或生物识别）" else "需先点击下方设置解锁 PIN",
                        icon = RavenIcons.Outlined.Lock,
                        checked = uiState.settings.appLockEnabled,
                        onCheckedChange = { enabled ->
                            if (!enabled && uiState.hasAppPin) {
                                activeSheet = SettingsSheetKind.VERIFY_DISABLE_LOCK
                            } else {
                                onToggleAppLock(enabled)
                            }
                        },
                        modifier = Modifier.testTag("settings_app_lock_switch"),
                    )
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedRow(
                        title = if (uiState.hasAppPin) "修改或清除解锁 PIN" else "设置应用锁 PIN",
                        subtitle = if (uiState.hasAppPin) "修改或清除前均需校验当前主 PIN 或生物识别" else "设置 4 至 8 位数字密码保护本地资料库与浏览记录",
                        value = if (uiState.hasAppPin) "已配置" else "未设置",
                        icon = RavenIcons.Outlined.Security,
                        showChevron = true,
                        onClick = { activeSheet = SettingsSheetKind.PIN_SETUP },
                        modifier = Modifier.testTag("settings_pin_setup_row"),
                    )
                    if (uiState.hasAppPin && !uiState.isDecoySession) {
                        RavenGroupedDivider(insetWithIcon = true)
                        RavenGroupedRow(
                            title = "访客 / 伪装 PIN（Decoy Vault）",
                            subtitle = "锁屏输入访客 PIN 后自动进入安全封面模糊 + 隐藏私密空间的访客视图（不纳入备份）",
                            value = if (uiState.hasDecoyPin) "已配置" else "未设置",
                            icon = RavenIcons.Outlined.Shield,
                            showChevron = true,
                            onClick = { activeSheet = SettingsSheetKind.DECOY_PIN_SETUP },
                            modifier = Modifier.testTag("settings_decoy_pin_row"),
                        )
                    }
                    val pinTimeoutMotionReduced = LocalMotionReduced.current
                    AnimatedVisibility(
                        visible = uiState.hasAppPin,
                        enter = if (pinTimeoutMotionReduced) {
                            EnterTransition.None
                        } else {
                            expandVertically(tween(200, easing = RavenMotion.HarmonyDecelerationEasing)) +
                                fadeIn(tween(160, easing = RavenMotion.HarmonyDecelerationEasing))
                        },
                        exit = if (pinTimeoutMotionReduced) {
                            ExitTransition.None
                        } else {
                            shrinkVertically(tween(170, easing = RavenMotion.HarmonyDecelerationEasing)) +
                                fadeOut(tween(120, easing = RavenMotion.HarmonyDecelerationEasing))
                        },
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            RavenGroupedDivider(insetWithIcon = true)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "后台自动锁定超时",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.inkPrimary,
                                )
                                val timeoutChoices = listOf(0 to "立即", 30 to "30 秒", 60 to "1 分钟", 300 to "5 分钟")
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    timeoutChoices.forEach { (sec, label) ->
                                        RavenFilterChip(
                                            label = label,
                                            selected = uiState.settings.appLockTimeoutSeconds == sec,
                                            onClick = { onSelectAppLockTimeout(sec) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    privacyExtras()
                }
            }

            // 8. 数据与关于
            settingsGroup(SettingsGroup.ABOUT, groupFilter) {
                RavenGroupedSection(
                    title = SettingsGroup.ABOUT.label,
                    footer = "备份仅包含收藏、历史、片单、书签、订阅、屏蔽词及可迁移设置，绝不包含账号凭据或媒体文件。",
                ) {
                    RavenGroupedRow(
                        title = "加密备份与恢复",
                        subtitle = "支持 Raven 原生 (RVNBK01) 及旧版 R34V (R34VBK01) 加密备份导入",
                        icon = RavenIcons.Outlined.Backup,
                        showChevron = true,
                        onClick = navigator::openBackupRestore,
                        modifier = Modifier.testTag("settings_backup_restore_row"),
                    )
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedRow(
                        title = "局域网多设备同步",
                        subtitle = "同一 Wi-Fi 自动发现附近渡鸦设备，端到端加密同步收藏、进度与片单",
                        icon = RavenIcons.Outlined.Devices,
                        showChevron = true,
                        onClick = navigator::openLanSync,
                        modifier = Modifier.testTag("settings_lan_sync_row"),
                    )
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedRow(
                        title = "反馈问题",
                        subtitle = "描述问题并上传诊断日志到官网后台",
                        icon = RavenIcons.Outlined.BugReport,
                        showChevron = true,
                        onClick = navigator::openFeedback,
                        modifier = Modifier.testTag("settings_feedback_row"),
                    )
                }
                Spacer(modifier = Modifier.height(20.dp))
                SettingsAboutGroup(
                    title = "版本与更新",
                    uiState = uiState,
                    onToggleAutoUpdateCheck = onToggleAutoUpdateCheck,
                    onManualCheckUpdate = onManualCheckUpdate,
                    onOpenLicenses = { activeSheet = SettingsSheetKind.LICENSES },
                )
            }
            }
            RavenScrollToTopButton(
                listState = listState,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 18.dp, bottom = 22.dp),
            )
            SnackbarHost(
                hostState = snackbarHost,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 12.dp),
            )
        }
        }

        val topBarBackButton: @Composable () -> Unit = {
            IconButton(
                onClick = navigator::navigateBack,
                modifier = Modifier.testTag("settings_back_button"),
            ) {
                Icon(
                    imageVector = RavenIcons.AutoMirrored.ArrowBack,
                    contentDescription = "返回",
                    tint = colors.inkPrimary,
                )
            }
        }
        val topBarMeasureModifier = Modifier
            .align(Alignment.TopCenter)
            .onSizeChanged { size ->
                if (size.height > 0) {
                    measuredTopBarHeightDp = with(density) { size.height.toDp() }
                }
            }
        if (isWide) {
            RavenTopBar(
                title = "设置",
                subtitle = "渡鸦 Raven 偏好与安全中心",
                frosted = true,
                navigationIcon = topBarBackButton,
                modifier = topBarMeasureModifier,
            )
        } else {
            RavenCollapsingLargeTitleTopBar(
                title = "设置",
                subtitle = "渡鸦 Raven 偏好与安全中心",
                collapseFraction = compactCollapseFraction,
                navigationIcon = topBarBackButton,
                modifier = topBarMeasureModifier,
            )
        }
    }

    // Startup default and quality selection bottom sheets
    when (activeSheet) {
        SettingsSheetKind.STARTUP_DEFAULT_SITE -> {
            RavenBottomSheet(
                onDismissRequest = { activeSheet = SettingsSheetKind.NONE },
                detent = com.raven.app.core.designsystem.component.RavenSheetDetent.Large,
                title = "启动默认站点",
                subtitle = "每次冷启动进入首页时应用，不会在返回首页或配置变化时重置当前站点",
                modifier = Modifier.testTag("settings_startup_default_site_sheet"),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                ) {
                    RavenGroupedSection {
                        val rememberLastUsed = uiState.settings.startupDefaultSiteId == null
                        RavenGroupedRow(
                            title = "记住上次使用",
                            subtitle = "沿用退出前最后使用的站点",
                            trailingContent = if (rememberLastUsed) {
                                {
                                    Icon(
                                        imageVector = RavenIcons.Outlined.Check,
                                        contentDescription = "已选中",
                                        tint = colors.crimson,
                                    )
                                }
                            } else {
                                null
                            },
                            onClick = {
                                onSelectStartupDefaultSite(null)
                                activeSheet = SettingsSheetKind.NONE
                            },
                            modifier = Modifier.testTag("settings_startup_default_site_remember"),
                        )
                        uiState.allSites.forEach { descriptor ->
                            RavenGroupedDivider()
                            val selected = uiState.settings.startupDefaultSiteId == descriptor.id
                            RavenGroupedRow(
                                title = descriptor.displayName,
                                subtitle = descriptor.defaultHost,
                                trailingContent = if (selected) {
                                    {
                                        Icon(
                                            imageVector = RavenIcons.Outlined.Check,
                                            contentDescription = "已选中",
                                            tint = colors.crimson,
                                        )
                                    }
                                } else {
                                    null
                                },
                                onClick = {
                                    onSelectStartupDefaultSite(descriptor.id)
                                    activeSheet = SettingsSheetKind.NONE
                                },
                                modifier = Modifier.testTag(
                                    "settings_startup_default_site_${descriptor.id.value}",
                                ),
                            )
                        }
                    }
                }
            }
        }

        SettingsSheetKind.QUALITY -> {
            RavenBottomSheet(
                onDismissRequest = { activeSheet = SettingsSheetKind.NONE },
                detent = com.raven.app.core.designsystem.component.RavenSheetDetent.Medium,
                title = "默认播放清晰度",
                subtitle = "若片源无对应分辨率，将自动回落至最接近画质",
                modifier = Modifier.testTag("settings_quality_sheet"),
            ) {
                RavenGroupedSection {
                    SettingsFormatters.QUALITY_OPTIONS.forEachIndexed { idx, (key, label) ->
                        if (idx > 0) RavenGroupedDivider()
                        val selected = uiState.settings.preferredQuality.equals(key, ignoreCase = true)
                        RavenGroupedRow(
                            title = label,
                            trailingContent = if (selected) {
                                {
                                    Icon(
                                        imageVector = RavenIcons.Outlined.Check,
                                        contentDescription = "已选中",
                                        tint = colors.crimson,
                                    )
                                }
                            } else {
                                null
                            },
                            onClick = {
                                onSelectQuality(key)
                                activeSheet = SettingsSheetKind.NONE
                            },
                            modifier = Modifier.testTag("settings_quality_option_$key"),
                        )
                    }
                }
            }
        }

        SettingsSheetKind.DIAGNOSTICS -> {
            NetworkDiagnosticsSheet(
                state = uiState.diagnostics,
                sites = uiState.allSites,
                fallbackSiteId = activeSiteId,
                onSelectSite = { siteId -> onOpenDiagnostics(siteId) },
                onRunProbe = { siteId -> onRunLiveDiagnostics(siteId) },
                onResetMirrorLease = onResetMirrorLease,
                onDismiss = { activeSheet = SettingsSheetKind.NONE },
            )
        }

        SettingsSheetKind.LICENSES -> {
            LicensesAndDisclaimerSheet(
                appInfo = uiState.appInfo,
                onDismiss = { activeSheet = SettingsSheetKind.NONE },
            )
        }

        SettingsSheetKind.PIN_SETUP -> {
            PrivacyPinSetupSheet(
                hasExistingPin = uiState.hasAppPin,
                onSavePin = { newPin, currentPin, bioOk, onResult ->
                    onConfigureAppPinVerified(newPin, currentPin, bioOk) { saved ->
                        if (saved) activeSheet = SettingsSheetKind.NONE
                        onResult(saved)
                    }
                },
                onClearPin = { currentPin, bioOk, onResult ->
                    onClearAppPinVerified(currentPin, bioOk) { cleared ->
                        if (cleared) activeSheet = SettingsSheetKind.NONE
                        onResult(cleared)
                    }
                },
                onDismiss = { activeSheet = SettingsSheetKind.NONE },
            )
        }

        SettingsSheetKind.VERIFY_DISABLE_LOCK -> {
            VerifyDisableAppLockSheet(
                onConfirmDisable = { currentPin, bioOk, onResult ->
                    onDisableAppLockVerified(currentPin, bioOk) { ok ->
                        if (ok) activeSheet = SettingsSheetKind.NONE
                        onResult(ok)
                    }
                },
                onDismiss = { activeSheet = SettingsSheetKind.NONE },
            )
        }

        SettingsSheetKind.DECOY_PIN_SETUP -> {
            DecoyPinSetupSheet(
                hasDecoyPin = uiState.hasDecoyPin,
                onSaveDecoyPin = { decoyPin, mainPin, bioOk, onResult ->
                    onConfigureDecoyPin(decoyPin, mainPin, bioOk) { saved ->
                        if (saved) activeSheet = SettingsSheetKind.NONE
                        onResult(saved)
                    }
                },
                onClearDecoyPin = { mainPin, bioOk, onResult ->
                    onClearDecoyPin(mainPin, bioOk) { cleared ->
                        if (cleared) activeSheet = SettingsSheetKind.NONE
                        onResult(cleared)
                    }
                },
                onDismiss = { activeSheet = SettingsSheetKind.NONE },
            )
        }

        SettingsSheetKind.SITE_INCOGNITO -> {
            SiteIncognitoSheet(
                sites = uiState.allSites,
                incognitoSiteIds = uiState.settings.incognitoSiteIds,
                globalIncognitoEnabled = uiState.settings.incognitoMode,
                onToggleSiteIncognito = onToggleSiteIncognito,
                onDismiss = { activeSheet = SettingsSheetKind.NONE },
            )
        }

        SettingsSheetKind.NONE -> Unit
    }

    // Update Available Bottom Sheet
    val availableUpdate = uiState.updateState as? UpdateUiState.Available
    if (availableUpdate != null) {
        UpdateAvailableSheet(
            state = availableUpdate,
            onDownload = onDownloadUpdate,
            onInstall = onInstallUpdate,
            onDismiss = onDismissUpdateSheet,
        )
    }
}
