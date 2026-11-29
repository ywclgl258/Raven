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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.FileCopy
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.ManageAccounts
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.platform.LocalContext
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
import com.raven.app.core.designsystem.component.RavenExpandableSection
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenFilterChipRow
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.component.RavenListDetailItem
import com.raven.app.core.designsystem.component.RavenListDetailLayout
import com.raven.app.core.designsystem.component.RavenScrollToTopButton
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.StorageLocation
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
}

private enum class SettingsGroup(val key: String, val label: String) {
    APPEARANCE("section_appearance_reading", "外观与阅读"),
    PLAYBACK("section_playback_cache", "播放与缓存"),
    STORAGE("section_downloads_storage", "下载与存储"),
    SITES("section_sites_security", "站点与安全"),
    PRIVACY("section_privacy_app_lock", "隐私与应用锁"),
    BACKUP("section_data_backup", "数据与备份"),
    ABOUT("section_about_raven", "关于渡鸦 Raven"),
}

private fun LazyListScope.settingsGroup(
    group: SettingsGroup,
    selectedGroup: SettingsGroup?,
    content: @Composable LazyItemScope.() -> Unit,
) {
    if (selectedGroup == null || selectedGroup == group) item(key = group.key, content = content)
}

@Composable
fun SettingsScreen(
    navigator: SettingsNavigator,
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = koinViewModel(),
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
        onToggleBackgroundSync = viewModel::setBackgroundSubscriptionSync,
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
        onTogglePrivacyScreenSecure = viewModel::setPrivacyScreenSecure,
        onToggleAppLock = viewModel::setAppLockEnabled,
        onSelectAppLockTimeout = viewModel::setAppLockTimeoutSeconds,
        onConfigureAppPin = { pin, onResult -> viewModel.configureAppPin(pin, onResult) },
        onClearAppPin = viewModel::clearAppPin,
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
) {
    val colors = LocalRavenColors.current
    val compactListState = rememberLazyListState()
    val detailListState = rememberLazyListState()
    var selectedGroup by rememberSaveable { mutableStateOf(SettingsGroup.APPEARANCE) }
    var activeSheet by rememberSaveable { mutableStateOf(SettingsSheetKind.NONE) }
    var accountsExpanded by rememberSaveable { mutableStateOf(false) }

    val activeSite = uiState.activeSite
    val activeSiteId = activeSite?.id ?: uiState.settings.activeSiteId
    val startupDefaultSiteLabel = uiState.settings.startupDefaultSiteId?.let { id ->
        uiState.allSites.firstOrNull { it.id == id }?.displayName ?: id.value
    } ?: "记住上次使用"
    val signedInCount = uiState.authSites.count { it.authState.isAuthenticated }
    val storageStatus = uiState.storageStatus

    val storageSummary = when {
        storageStatus == null -> if (uiState.settings.storageLocation == StorageLocation.SHARED) "公共目录" else "应用内存储"
        storageStatus.pendingLocation != null -> "重启后切换"
        storageStatus.activeLocation == StorageLocation.SHARED -> "公共目录"
        else -> "应用内存储"
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("settings_screen"),
    ) {
        RavenTopBar(
            title = "设置",
            subtitle = "渡鸦 Raven 偏好与安全中心",
            navigationIcon = {
                IconButton(
                    onClick = navigator::navigateBack,
                    modifier = Modifier.testTag("settings_back_button"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "返回",
                        tint = colors.inkPrimary,
                    )
                }
            },
        )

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
            modifier = Modifier.weight(1f),
            listPane = {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().testTag("settings_category_list"),
                    contentPadding = PaddingValues(12.dp),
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
            SnackbarHost(hostState = snackbarHost, modifier = Modifier.align(Alignment.BottomCenter))
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("settings_list"),
            ) {
            // 1. 外观与阅读
            settingsGroup(SettingsGroup.APPEARANCE, groupFilter) {
                SettingsAppearanceGroup(
                    title = SettingsGroup.APPEARANCE.label,
                    uiState = uiState,
                    onToggleReduceTransparency = onToggleReduceTransparency,
                    onToggleUiSoundEffects = onToggleUiSoundEffects,
                    onToggleTranslateTags = onToggleTranslateTags,
                    onOpenTagDictionary = navigator::openTagDictionary,
                    onToggleAutoFullscreen = onToggleAutoFullscreen,
                    onToggleAutoplayVideo = onToggleAutoplayVideo,
                    onToggleBackgroundAudio = onToggleBackgroundAudio,
                    onToggleReaderTapZones = onToggleReaderTapZones,
                    onToggleReaderShowStatusBar = onToggleReaderShowStatusBar,
                    onToggleReaderAutoSplit = onToggleReaderAutoSplit,
                    onChangeReaderPrefetch = onChangeReaderPrefetch,
                    onChangeReaderMemoryBudget = onChangeReaderMemoryBudget,
                    onChangeImageLoadConcurrency = onChangeImageLoadConcurrency,
                )
            }

            // 2. 播放与缓存
            settingsGroup(SettingsGroup.PLAYBACK, groupFilter) {
                SettingsPlaybackGroup(
                    title = SettingsGroup.PLAYBACK.label,
                    uiState = uiState,
                    onOpenQualityPicker = { activeSheet = SettingsSheetKind.QUALITY },
                    onChangeDefaultSpeed = onChangeDefaultSpeed,
                    onToggleStreamCache = onToggleStreamCache,
                    onToggleSeekCache = onToggleSeekCache,
                    onClearReadingCache = onClearReadingCache,
                    onClearStreamingAndSeekCaches = onClearStreamingAndSeekCaches,
                    onClearImageCache = onClearImageCache,
                    onClearAllCaches = onClearAllCaches,
                )
            }

            // 3. 下载与存储
            settingsGroup(SettingsGroup.STORAGE, groupFilter) {
                RavenGroupedSection(
                    title = SettingsGroup.STORAGE.label,
                    footer = if (uiState.isMeteredNetwork && uiState.settings.downloadUnmeteredOnly) {
                        "当前处于计费网络，下载任务将自动等待非计费网络恢复。"
                    } else {
                        "切换到公共存储目录时采用 SHA-256 逐文件校验并保留原文件回退。"
                    },
                ) {
                    RavenGroupedSwitchRow(
                        title = "仅非计费网络下载",
                        subtitle = "使用移动数据等计费网络时自动暂停后台下载",
                        icon = Icons.Outlined.Wifi,
                        checked = uiState.settings.downloadUnmeteredOnly,
                        onCheckedChange = onToggleDownloadUnmeteredOnly,
                        modifier = Modifier.testTag("settings_download_unmetered"),
                    )
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedRow(
                        title = "存储位置管理",
                        subtitle = storageStatus?.note?.ifBlank { storageStatus.activePath }
                            ?: "查看应用内与公共目录路径并执行校验迁移",
                        value = storageSummary,
                        icon = Icons.Outlined.Folder,
                        showChevron = true,
                        onClick = navigator::openStorageMigration,
                        modifier = Modifier.testTag("settings_storage_migration_row"),
                    )
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedRow(
                        title = "存储空间体检",
                        subtitle = "查看下载、本地导入、缓存和日志的磁盘占用",
                        icon = Icons.Outlined.Folder,
                        showChevron = true,
                        onClick = navigator::openStorageHealth,
                        modifier = Modifier.testTag("settings_storage_health_row"),
                    )
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedRow(
                        title = "重复漫画检查",
                        subtitle = "按页数与逐页 SHA-256 精确识别已下载和本地导入的重复整本",
                        icon = Icons.Outlined.FileCopy,
                        showChevron = true,
                        onClick = navigator::openDuplicateScanner,
                        modifier = Modifier.testTag("settings_duplicate_scanner_row"),
                    )
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedSwitchRow(
                        title = "后台检查订阅更新",
                        subtitle = "联网时约每 12 小时检查标签、保存的搜索和追更作品",
                        icon = Icons.Outlined.Sync,
                        checked = uiState.settings.backgroundSubscriptionSync,
                        onCheckedChange = onToggleBackgroundSync,
                        modifier = Modifier.testTag("settings_background_sync_switch"),
                    )
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedSwitchRow(
                        title = "收件箱更新通知",
                        subtitle = "后台发现新内容时发送摘要",
                        icon = Icons.Outlined.Notifications,
                        checked = uiState.settings.updateNotificationsEnabled,
                        onCheckedChange = onToggleUpdateNotifications,
                        modifier = Modifier.testTag("settings_update_notifications_switch"),
                    )
                    if (uiState.settings.updateNotificationsEnabled && onOpenNotificationSettings != null) {
                        RavenGroupedDivider(insetWithIcon = true)
                        RavenGroupedRow(
                            title = "开启系统通知权限",
                            icon = Icons.Outlined.Notifications,
                            showChevron = true,
                            onClick = onOpenNotificationSettings,
                        )
                    }
                }
            }

            // 4. 站点与安全
            settingsGroup(SettingsGroup.SITES, groupFilter) {
                RavenGroupedSection(
                    title = SettingsGroup.SITES.label,
                    footer = "所有站点 Cookie 与 Bearer 令牌统一经 AndroidKeyStore AES-256-GCM 加密隔离，绝不发往媒体 CDN 或更新服务器。",
                ) {
                    RavenGroupedRow(
                        title = "启动默认站点",
                        subtitle = startupDefaultSiteLabel,
                        icon = Icons.Outlined.Home,
                        showChevron = true,
                        onClick = { activeSheet = SettingsSheetKind.STARTUP_DEFAULT_SITE },
                        modifier = Modifier.testTag("settings_startup_default_site_row"),
                    )
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedRow(
                        title = "当前站点快捷偏好",
                        subtitle = activeSite?.let { "管理 ${it.displayName} 的语言、阅读模式与本站内容" }
                            ?: "管理当前站点语言、阅读模式与本站内容",
                        value = activeSite?.shortName,
                        icon = Icons.Outlined.Tune,
                        showChevron = true,
                        onClick = { navigator.openSiteFunctions(activeSiteId) },
                        modifier = Modifier.testTag("settings_site_preferences_row"),
                    )
                    RavenGroupedDivider(insetWithIcon = true)

                    if (uiState.activeSiteSupportsAuth && activeSite != null) {
                        val activeAuth = uiState.authSites.firstOrNull { it.descriptor.id == activeSite.id }
                        RavenGroupedRow(
                            title = "当前站点账号（${activeSite.shortName}）",
                            subtitle = if (activeAuth?.authState?.isAuthenticated == true) {
                                activeAuth.authState.username ?: "已保持加密会话"
                            } else {
                                "点击登录或管理此站点加密会话"
                            },
                            value = if (activeAuth?.authState?.isAuthenticated == true) "已登录" else "未登录",
                            icon = Icons.Outlined.ManageAccounts,
                            iconTint = if (activeAuth?.authState?.isAuthenticated == true) colors.success else colors.crimson,
                            showChevron = true,
                            onClick = { navigator.openSiteAccount(activeSite.id) },
                            modifier = Modifier.testTag("settings_active_site_account_row"),
                        )
                        RavenGroupedDivider(insetWithIcon = true)
                    }

                    RavenExpandableSection(
                        expanded = accountsExpanded,
                        onExpandedChange = { accountsExpanded = it },
                        title = "管理站点账号",
                        subtitle = "支持 ${uiState.authSites.size} 个认证站点的独立登录与注销",
                        value = "$signedInCount / ${uiState.authSites.size} 已登录",
                        icon = Icons.Outlined.Security,
                        modifier = Modifier.testTag("settings_manage_accounts_toggle"),
                    ) {
                        uiState.authSites.forEach { entry ->
                            RavenGroupedDivider(insetWithIcon = true)
                            RavenGroupedRow(
                                title = entry.descriptor.displayName,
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
                    RavenGroupedRow(
                        title = "站点屏蔽词",
                        subtitle = activeSite?.let { "管理 ${it.displayName} 的标签与关键词屏蔽规则" }
                            ?: "管理当前站点屏蔽词",
                        value = "${uiState.activeSiteBlockedTermsCount} 条",
                        icon = Icons.Outlined.Block,
                        showChevron = true,
                        onClick = { navigator.openBlockedTerms(activeSiteId) },
                        modifier = Modifier.testTag("settings_blocked_terms_row"),
                    )
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedSwitchRow(
                        title = "全局启用屏蔽词过滤",
                        subtitle = "关闭后可临时查看全部条目，保留规则列表不丢失",
                        icon = Icons.Outlined.VisibilityOff,
                        checked = uiState.settings.blockTagsGlobally,
                        onCheckedChange = onToggleBlockTagsGlobally,
                        modifier = Modifier.testTag("settings_block_tags_globally_switch"),
                    )
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedRow(
                        title = "网络诊断与镜像状态",
                        subtitle = "查看系统代理、路由纪元 #${uiState.routeEpoch}、站点镜像租约与 DNS/TLS 实测",
                        value = if (uiState.isConnectedNetwork) "在线" else "离线",
                        icon = Icons.Outlined.NetworkCheck,
                        showChevron = true,
                        onClick = {
                            onOpenDiagnostics(activeSiteId)
                            activeSheet = SettingsSheetKind.DIAGNOSTICS
                        },
                        modifier = Modifier.testTag("settings_network_diagnostics_row"),
                    )
                }
            }

            // 4.5 隐私与应用锁
            settingsGroup(SettingsGroup.PRIVACY, groupFilter) {
                RavenGroupedSection(
                    title = SettingsGroup.PRIVACY.label,
                    footer = "无痕模式会停止写入新的搜索、观影与阅读历史；PIN 锁使用加盐 PBKDF2 + AndroidKeyStore 加密校验，不纳入导出备份。",
                ) {
                    RavenGroupedSwitchRow(
                        title = "无痕模式",
                        subtitle = "暂停写入新历史记录与搜索联想痕迹",
                        icon = Icons.Outlined.VisibilityOff,
                        checked = uiState.settings.incognitoMode,
                        onCheckedChange = onToggleIncognitoMode,
                        modifier = Modifier.testTag("settings_incognito_switch"),
                    )
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedSwitchRow(
                        title = "全局防截屏保护 (FLAG_SECURE)",
                        subtitle = "禁止系统截屏、录屏及多任务最近列表缩略图预览",
                        icon = Icons.Outlined.PrivacyTip,
                        checked = uiState.settings.privacyScreenSecure,
                        onCheckedChange = onTogglePrivacyScreenSecure,
                        modifier = Modifier.testTag("settings_screen_secure_switch"),
                    )
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedSwitchRow(
                        title = "应用启动 PIN 锁",
                        subtitle = if (uiState.hasAppPin) "已配置 4–8 位数字解锁码（支持生物识别）" else "需先点击下方设置解锁 PIN",
                        icon = Icons.Outlined.Lock,
                        checked = uiState.settings.appLockEnabled,
                        onCheckedChange = onToggleAppLock,
                        modifier = Modifier.testTag("settings_app_lock_switch"),
                    )
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedRow(
                        title = if (uiState.hasAppPin) "修改或清除解锁 PIN" else "设置应用锁 PIN",
                        subtitle = if (uiState.hasAppPin) "修改数字解锁码或清除并关闭应用锁" else "设置 4 至 8 位数字密码保护本地资料库与浏览记录",
                        value = if (uiState.hasAppPin) "已配置" else "未设置",
                        icon = Icons.Outlined.Security,
                        showChevron = true,
                        onClick = { activeSheet = SettingsSheetKind.PIN_SETUP },
                        modifier = Modifier.testTag("settings_pin_setup_row"),
                    )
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
                }
            }

            // 5. 数据与备份
            settingsGroup(SettingsGroup.BACKUP, groupFilter) {
                RavenGroupedSection(
                    title = SettingsGroup.BACKUP.label,
                    footer = "备份仅包含收藏、历史、片单、书签、订阅、屏蔽词及可迁移设置，绝不包含账号凭据或媒体文件。",
                ) {
                    RavenGroupedRow(
                        title = "加密备份与恢复",
                        subtitle = "支持 Raven 原生 (RVNBK01) 及旧版 R34V (R34VBK01) 加密备份导入",
                        icon = Icons.Outlined.Backup,
                        showChevron = true,
                        onClick = navigator::openBackupRestore,
                        modifier = Modifier.testTag("settings_backup_restore_row"),
                    )
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedRow(
                        title = "局域网多设备同步",
                        subtitle = "同一 Wi-Fi 自动发现附近渡鸦设备，端到端加密同步收藏、进度与片单",
                        icon = Icons.Outlined.Devices,
                        showChevron = true,
                        onClick = navigator::openLanSync,
                        modifier = Modifier.testTag("settings_lan_sync_row"),
                    )
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedRow(
                        title = "反馈问题",
                        subtitle = "描述问题并上传诊断日志到官网后台",
                        icon = Icons.Outlined.BugReport,
                        showChevron = true,
                        onClick = navigator::openFeedback,
                        modifier = Modifier.testTag("settings_feedback_row"),
                    )
                }
            }

            // 6. 关于渡鸦 Raven
            settingsGroup(SettingsGroup.ABOUT, groupFilter) {
                SettingsAboutGroup(
                    title = SettingsGroup.ABOUT.label,
                    uiState = uiState,
                    onToggleAutoUpdateCheck = onToggleAutoUpdateCheck,
                    onManualCheckUpdate = onManualCheckUpdate,
                    onResetFeatureTutorials = onResetFeatureTutorials,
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
        }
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
                                        imageVector = Icons.Rounded.Check,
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
                                            imageVector = Icons.Rounded.Check,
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
                                        imageVector = Icons.Rounded.Check,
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
                onSavePin = { pin, onResult ->
                    onConfigureAppPin(pin) { saved ->
                        if (saved) activeSheet = SettingsSheetKind.NONE
                        onResult(saved)
                    }
                },
                onClearPin = {
                    onClearAppPin()
                    activeSheet = SettingsSheetKind.NONE
                },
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
