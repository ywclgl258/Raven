package com.raven.app.feature.library

/**
 * 下载条目菜单里「文件级」的操作回调：分组、元数据、保留标记、删除与关闭菜单。
 *
 * 队列类回调（暂停 / 继续 / 优先级 / 完整性校验 / 超分）沿用既有的 [DownloadQueueCallbacks]，
 * 这里只补齐文件级部分，避免再造一个同义的队列承载类型。
 */
internal data class DownloadItemSheetActions(
    val onEditGroup: () -> Unit,
    val onEditMetadata: () -> Unit,
    val onDelete: () -> Unit,
    val onDismiss: () -> Unit,
    val onTogglePinnedKeep: () -> Unit,
    val onCancelQueued: (() -> Unit)? = null,
)
