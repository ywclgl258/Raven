package com.raven.app.feature.settings

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable

/** 每个小节同时提供详情内容和搜索入口，搜索结果沿用相同的权限与操作。 */
internal enum class SettingsSection(
    val group: SettingsGroup,
    @StringRes val title: Int,
    val keywords: String,
    val ownerKeywords: String = "",
    val ownerOnly: Boolean = false,
    @StringRes val footer: Int? = null,
    val rows: @Composable SettingsListContent.() -> Unit,
) {
    STARTUP(
        SettingsGroup.GENERAL, R.string.settings_startup, "启动默认站点 首页 重置新手引导 重置功能新手引导 教程",
        rows = { StartupRows() },
    ),
    THEME(
        SettingsGroup.GENERAL, R.string.settings_theme, "深色 浅色 夜间 暗黑 黑夜 日间 跟随系统 动态配色 动态取色 theme dynamic dark light",
        rows = {
            ThemeAppearanceSettings(
                mode = uiState.settings.themeMode,
                dynamicColorEnabled = uiState.settings.dynamicColorEnabled,
                onSelectMode = actions.appearance.onSelectThemeMode,
                onToggleDynamicColor = actions.appearance.onToggleDynamicColor,
            )
        },
    ),
    INTERACTION(
        SettingsGroup.GENERAL, R.string.settings_interaction,
        "减少透明效果 降低透明度 磨砂 减弱动效 动画 交互短音效 音效 触感反馈 震动 振动 震感 motion haptic blur",
        rows = { GeneralExperienceSwitches(uiState, actions) },
    ),
    TAGS(
        SettingsGroup.GENERAL, R.string.settings_translation, "翻译标签 中文标签词典翻译 标签中文词典 译名 字典",
        rows = { TranslationRows() },
    ),
    BROWSING(
        SettingsGroup.PRIVACY, R.string.settings_browsing,
        "无痕模式 按站点自动无痕 站点无痕 一键封面模糊 模糊封面 安全视图 boss key 全局防截屏保护 截图 录屏 flag_secure 历史",
        rows = { BrowsingPrivacyRows() },
    ),
    LOCK(
        SettingsGroup.PRIVACY, R.string.settings_lock,
        "启动时验证 pin 应用启动 设置应用锁 应用锁 锁屏 修改或清除解锁 密码 生物识别 指纹 lock",
        ownerKeywords = "访客 伪装 decoy 后台自动锁定超时", footer = R.string.settings_lock_footer,
        rows = {
            SettingsAppLockRows(uiState, actions, onOpenSheet)
            if (!uiState.isDecoySession) SettingsLockTimeout(uiState, actions)
        },
    ),
    DISGUISE(
        SettingsGroup.PRIVACY, R.string.settings_disguise, "桌面图标", ownerKeywords = "私密空间",
        rows = { actions.extras.privacyExtras() },
    ),
    ACCOUNTS(
        SettingsGroup.SITES, R.string.settings_access,
        "管理站点账号 账户 账号 站点 登录态 登录 注销 过期 cookie 站点安全验证会话 年龄验证 本站年龄确认 自动恢复 cloudflare account 人机验证 内置浏览器 webview 镜像 拷贝",
        footer = R.string.settings_access_footer,
        rows = { SiteAccessRows() },
    ),
    NETWORK(
        SettingsGroup.SITES, R.string.settings_diagnostics,
        "网络诊断与镜像状态 拷贝漫画 拷贝轻小说 直连 分流 代理 连通性 路由 镜像 测速 mirror diagnostics dns tls proxy vpn 加密 doh alidns dnspod cloudflare 备用媒体 cdn 备用 302 域名跳转 图源耗时 优选镜像",
        rows = { NetworkDiagnosticsRow() },
    ),
    QUALITY(
        SettingsGroup.PLAYBACK, R.string.settings_quality, "默认清晰度 分辨率 画质 全局默认倍速 速度 默认画质 播放器",
        rows = { PlaybackQualityRows() },
    ),
    BEHAVIOR(
        SettingsGroup.PLAYBACK, R.string.settings_behavior,
        "自动播放详情页视频 手动播放自动匹配方向全屏 手动播放时自动全屏 横屏 后台音频继续播放 切出播放器自动画中画 video audio pip",
        rows = { PlaybackBehaviorRows() },
    ),
    BUFFER(
        SettingsGroup.PLAYBACK, R.string.settings_buffer, "流媒体缓存 流式缓存 seek 会话缓存 拖拽 回看缓存",
        rows = { PlaybackCacheRows() },
    ),
    NAVIGATION(
        SettingsGroup.READING, R.string.settings_navigation,
        "阅读器三段点击翻页 阅读器底部状态栏进度 双页宽图自动分割 reader comic 惯性 刹车 防误触 听书 tts edge 朗读",
        rows = { ReaderNavigationRows() },
    ),
    LOADING(
        SettingsGroup.READING, R.string.settings_loading,
        "阅读预加载页数 阅读内存解码上限 图集并发加载与下载线程 prefetch",
        rows = { ReaderLoadingRows() },
    ),
    UPSCALE(
        SettingsGroup.READING, R.string.settings_upscale, "图片阅读超分放大 超分辨率 ai 超分引擎 超分模型 QuickSRNet 2x 4x upscale",
        rows = { ReaderUpscaleRows() },
    ),
    OFFLINE(
        SettingsGroup.STORAGE, R.string.settings_offline,
        "仅非计费网络下载 wi-fi wifi 流量 读完后自动清理离线文件 每连载仅保留最新 已读章节自动清理",
        rows = {
            OfflineRetentionRows(
                uiState, actions.cache.onToggleDownloadUnmeteredOnly, actions.cache.onSelectOfflineCleanup,
                actions.sync.onSelectSeriesRetentionMaxChapters, actions.sync.onToggleAutoDeleteReadChapters,
            )
        },
    ),
    STORAGE(
        SettingsGroup.STORAGE, R.string.settings_tools,
        "存储位置管理 存储空间体检 存储健康 存储空间 磁盘健康 迁移 路径 目录 重复漫画检查 去重 storage",
        rows = {
            StorageToolRows(uiState, navigator::openStorageMigration, navigator::openStorageHealth, navigator::openDuplicateScanner)
        },
    ),
    CACHE(
        SettingsGroup.STORAGE, R.string.settings_cache,
        "清除缓存 阅读缓存占用 流媒体与 seek 缓存 封面与缩略图缓存 图片缓存 全部临时缓存 释放空间 cache",
        rows = { CacheCleanupRows() },
    ),
    SUBSCRIPTIONS(
        SettingsGroup.NOTIFICATIONS, R.string.settings_subscriptions, "后台检查订阅更新 后台同步 追更自动缓存数量 追更缓存",
        rows = { SubscriptionRows() },
    ),
    INBOX(
        SettingsGroup.NOTIFICATIONS, R.string.settings_inbox, "收件箱更新通知 系统通知权限 提醒 notification",
        footer = R.string.settings_inbox_footer,
        rows = { NotificationRows() },
    ),
    BACKUP(
        SettingsGroup.SYNC, R.string.settings_backup, "数据 加密备份与恢复 导入 导出 backup",
        ownerOnly = true, footer = R.string.settings_backup_footer,
        rows = { BackupRow() },
    ),
    SYNC(
        SettingsGroup.SYNC, R.string.settings_devices, "局域网多设备同步 局域网同步 lan sync",
        ownerKeywords = "webdav 云同步",
        rows = { SyncRows() },
    ),
    VERSION(
        SettingsGroup.ABOUT, R.string.settings_versions, "当前版本 自动检查更新 检查应用版本更新 update",
        footer = R.string.settings_updates_footer,
        rows = { VersionRows() },
    ),
    SUPPORT(
        SettingsGroup.ABOUT, R.string.settings_support, "反馈问题 日志 开源许可与免责说明 license 异常退出 崩溃 退出记录 crash anr",
        rows = { SupportRows() },
    ),
}

private val whitespace = Regex("\\s+")

internal fun filterSettingsSections(
    query: String,
    isDecoy: Boolean,
    text: (Int) -> String,
    extraKeywordsBySection: Map<SettingsSection, String> = emptyMap(),
): List<SettingsSection> {
    val visible = SettingsSection.entries.filterNot { isDecoy && it.ownerOnly }
    if (query.isBlank()) return visible
    val tokens = query.trim().lowercase().split(whitespace)
    return visible.groupBy { it.group }.flatMap { (group, sections) ->
        val category = text(group.title(isDecoy)).lowercase()
        val index = sections.associateWith { section ->
            val extras = if (isDecoy) "" else section.ownerKeywords
            val dynamic = extraKeywordsBySection[section].orEmpty()
            "${text(section.title)} ${section.keywords} $extras $dynamic".lowercase()
        }
        // 分类名可限定搜索范围。小节能直接命中时，避免把同类的其他设置一起带出。
        index.filterValues { words -> tokens.all { it in words } }.keys.ifEmpty {
            index.filterValues { words -> tokens.all { it in category || it in words } }.keys
        }
    }
}
