package com.raven.app.feature.settings

import java.util.Locale

private val settingsGroupSearchKeywords: Map<SettingsGroup, List<String>> = mapOf(
    SettingsGroup.GENERAL to listOf(
        "通用", "外观", "启动", "默认站点", "降低透明度", "磨砂", "减弱动效", "动效", "动画",
        "音效", "触感", "触感反馈", "震动", "motion", "haptic",
        "标签翻译", "词典", "教程", "引导", "主题", "深色", "浅色", "动态取色", "theme", "dynamic",
    ),
    SettingsGroup.PRIVACY to listOf(
        "隐私", "安全", "无痕", "站点无痕", "封面模糊", "安全视图", "boss key",
        "防截屏", "录屏", "flag_secure", "应用锁", "pin", "密码", "生物识别", "指纹",
        "访客", "伪装", "decoy", "锁定超时", "桌面图标", "应用伪装", "私密空间", "lock",
    ),
    SettingsGroup.PLAYBACK to listOf(
        "视频", "播放", "画质", "清晰度", "倍速", "自动播放", "全屏", "横屏",
        "后台音频", "流媒体缓存", "seek", "拖拽", "播放器", "video", "audio",
    ),
    SettingsGroup.READING to listOf(
        "漫画", "写真", "阅读", "阅读器", "三段点击", "翻页", "状态栏", "宽图", "分割",
        "预加载", "内存", "解码", "并发", "线程", "reader", "comic", "prefetch",
    ),
    SettingsGroup.STORAGE to listOf(
        "下载", "存储", "缓存", "wi-fi", "wifi", "流量", "自动清理", "连载", "章节",
        "迁移", "存储健康", "重复", "去重", "图片缓存", "清理", "storage", "cache",
    ),
    SettingsGroup.SYNC to listOf(
        "通知", "后台", "同步", "订阅", "追更", "自动缓存", "收件箱", "提醒",
        "webdav", "云同步", "sync", "notification",
    ),
    SettingsGroup.SITES to listOf(
        "站点", "网络", "账号", "登录", "cookie", "屏蔽词", "过滤", "诊断", "镜像",
        "代理", "连通性", "account", "mirror", "diagnostics",
    ),
    SettingsGroup.ABOUT to listOf(
        "数据", "关于", "备份", "恢复", "加密备份", "局域网", "多设备", "lan",
        "反馈", "日志", "版本", "更新", "开源许可", "license", "backup", "update",
    ),
)

internal fun filterSettingsGroups(query: String): Set<SettingsGroup> {
    val tokens = query.trim().lowercase(Locale.ROOT).split(Regex("\\s+")).filter(String::isNotEmpty)
    if (tokens.isEmpty()) return SettingsGroup.entries.toSet()
    return SettingsGroup.entries.filterTo(LinkedHashSet()) { group ->
        val haystack = buildString {
            append(group.label.lowercase(Locale.ROOT))
            settingsGroupSearchKeywords[group].orEmpty().forEach {
                append(' ')
                append(it.lowercase(Locale.ROOT))
            }
        }
        tokens.all { token -> haystack.contains(token) }
    }
}
