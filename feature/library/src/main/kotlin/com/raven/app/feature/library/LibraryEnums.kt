package com.raven.app.feature.library

import com.raven.app.core.model.DownloadErrorCategory
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SmartShelfRule

fun MediaKind.displayLabel(): String = when (this) {
    MediaKind.VIDEO -> "视频"
    MediaKind.AUDIO -> "音声"
    MediaKind.COMIC -> "漫画"
    MediaKind.SERIAL_COMIC -> "连载漫画"
    MediaKind.PHOTO -> "写真"
    MediaKind.NOVEL -> "轻小说"
}

fun FavoriteKind.displayLabel(): String = when (this) {
    FavoriteKind.VIDEO -> "视频"
    FavoriteKind.AUDIO -> "音声"
    FavoriteKind.COMIC -> "漫画"
    FavoriteKind.PHOTO -> "写真"
    FavoriteKind.NOVEL -> "轻小说"
    FavoriteKind.TAG -> "标签"
    FavoriteKind.AUTHOR -> "作者"
    FavoriteKind.CHARACTER -> "角色"
}

fun FavoriteKind.toMediaKindOrNull(): MediaKind? = when (this) {
    FavoriteKind.VIDEO -> MediaKind.VIDEO
    FavoriteKind.AUDIO -> MediaKind.AUDIO
    FavoriteKind.COMIC -> MediaKind.COMIC
    FavoriteKind.PHOTO -> MediaKind.PHOTO
    FavoriteKind.NOVEL -> MediaKind.NOVEL
    FavoriteKind.TAG, FavoriteKind.AUTHOR, FavoriteKind.CHARACTER -> null
}

fun DownloadKind.toMediaKind(): MediaKind = when (this) {
    DownloadKind.VIDEO -> MediaKind.VIDEO
    DownloadKind.COMIC -> MediaKind.COMIC
    DownloadKind.PHOTO -> MediaKind.PHOTO
    DownloadKind.AUDIO -> MediaKind.AUDIO
    DownloadKind.NOVEL -> MediaKind.NOVEL
}

fun DownloadKind.displayLabel(): String = toMediaKind().displayLabel()

fun DownloadStatus.displayLabel(): String = when (this) {
    DownloadStatus.QUEUED -> "等待中"
    DownloadStatus.DOWNLOADING -> "下载中"
    DownloadStatus.PAUSED -> "已暂停"
    DownloadStatus.RETRY_WAIT -> "等待重试"
    DownloadStatus.COMPLETED -> "已完成"
    DownloadStatus.FAILED -> "失败"
    DownloadStatus.CANCELLED -> "已取消"
}

fun DownloadStatus.isInProgressBucket(): Boolean = when (this) {
    DownloadStatus.QUEUED,
    DownloadStatus.DOWNLOADING,
    DownloadStatus.PAUSED,
    DownloadStatus.RETRY_WAIT -> true
    DownloadStatus.COMPLETED,
    DownloadStatus.FAILED,
    DownloadStatus.CANCELLED -> false
}

fun DownloadStatus.isActiveTransfer(): Boolean =
    this == DownloadStatus.QUEUED || this == DownloadStatus.DOWNLOADING || this == DownloadStatus.RETRY_WAIT

fun DownloadStatus.needsAttention(): Boolean =
    this == DownloadStatus.FAILED || this == DownloadStatus.CANCELLED

fun DownloadErrorCategory.displayLabel(): String = when (this) {
    DownloadErrorCategory.NETWORK -> "网络中断"
    DownloadErrorCategory.RATE_LIMITED -> "请求限流"
    DownloadErrorCategory.AUTH_REQUIRED -> "需要登录"
    DownloadErrorCategory.NOT_FOUND -> "资源已失效"
    DownloadErrorCategory.QUOTA_EXCEEDED -> "站点配额不足"
    DownloadErrorCategory.STORAGE -> "存储空间或写入异常"
    DownloadErrorCategory.TLS -> "安全证书异常"
    DownloadErrorCategory.SOURCE_CHANGED -> "来源结构变更"
    DownloadErrorCategory.UNKNOWN -> "未知错误"
}

fun SmartShelfRule.displayLabel(): String = when (this) {
    SmartShelfRule.UNFINISHED -> "未看完 / 未读完"
    SmartShelfRule.OFFLINE_UNSEEN -> "已离线未看"
    SmartShelfRule.RECENT -> "近 30 天新增"
}

fun SmartShelfRule.description(): String = when (this) {
    SmartShelfRule.UNFINISHED -> "自动汇聚已开始但尚未看完或读完的作品"
    SmartShelfRule.OFFLINE_UNSEEN -> "自动汇聚已离线缓存或本地导入、尚未开始的作品"
    SmartShelfRule.RECENT -> "自动汇聚近 30 天加入片单、收藏或下载的作品"
}

fun InboxSourceKind.displayLabel(): String = when (this) {
    InboxSourceKind.TAG_SUBSCRIPTION -> "标签订阅"
    InboxSourceKind.SAVED_SEARCH -> "保存的搜索"
    InboxSourceKind.SERIES_FOLLOW -> "作品追更"
}

fun SearchScope.displayLabel(): String = when (this) {
    SearchScope.ALL -> "全部"
    SearchScope.TAG -> "标签"
    SearchScope.AUTHOR -> "作者"
    SearchScope.CHARACTER -> "角色"
}
