package com.raven.app.feature.settings

import androidx.compose.ui.graphics.vector.ImageVector
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.media.storage.DuplicateSource
import com.raven.app.core.model.StorageLocation
import com.raven.app.core.security.BackupFormat

/**
 * DESIGN_SYSTEM §8.2 语义容器预算：除品牌 Crimson 与媒体封面外，单屏非中性语义状态容器
 * 并发 ≤ 2 种。这里按「严重度优先 ERROR > WARNING > SUCCESS」收敛为同屏只保留最严重的一类
 * 语义色，其余状态改为中性表达（Surface2 容器 + InkSecondary 文字），并保留原状态图标作为
 * 形状通道（§2.3 双通道），因此不丢失任何状态信息。
 */
internal fun semanticToneBudget(screenTones: Set<RavenStatusTone>): Set<RavenStatusTone> = when {
    RavenStatusTone.ERROR in screenTones -> setOf(RavenStatusTone.ERROR)
    RavenStatusTone.WARNING in screenTones -> setOf(RavenStatusTone.WARNING)
    RavenStatusTone.SUCCESS in screenTones -> setOf(RavenStatusTone.SUCCESS)
    else -> emptySet()
}

/**
 * 依据屏幕级语义预算解析单个容器的最终色调。ERROR 永远保留语义色，绝不中性化；
 * NEUTRAL 与品牌色 ACCENT 不计入预算，原样透传。
 */
internal fun resolveStatusTone(
    tone: RavenStatusTone,
    screenTones: Set<RavenStatusTone>,
): RavenStatusTone = when {
    tone == RavenStatusTone.ERROR -> RavenStatusTone.ERROR
    tone == RavenStatusTone.NEUTRAL || tone == RavenStatusTone.ACCENT -> tone
    tone in semanticToneBudget(screenTones) -> tone
    else -> RavenStatusTone.NEUTRAL
}

/** 状态图标：容器被中性化后仍保留形状通道，满足 §2.3 色觉障碍双通道。 */
internal fun statusIconFor(tone: RavenStatusTone): ImageVector? = when (tone) {
    RavenStatusTone.SUCCESS -> RavenIcons.Outlined.CheckCircle
    RavenStatusTone.WARNING -> RavenIcons.Outlined.WarningAmber
    RavenStatusTone.ERROR -> RavenIcons.Outlined.ErrorOutline
    else -> null
}

/** WebDAV 传输页同屏会出现的语义色调集合（由 UI 状态唯一派生）。 */
internal fun webDavScreenTones(uiState: BackupRestoreUiState): Set<RavenStatusTone> = buildSet {
    if (!uiState.webDavError.isNullOrBlank()) add(RavenStatusTone.ERROR)
    if (uiState.webDavWarnings.isNotEmpty()) add(RavenStatusTone.WARNING)
    if (uiState.webDavHasUnsavedChanges) add(RavenStatusTone.WARNING)
    if (uiState.webDavAutoSyncConflict) add(RavenStatusTone.WARNING)
    if (uiState.webDavAutoSyncEnabled && uiState.webDavAutoSyncRetryAfter > 0L) add(RavenStatusTone.WARNING)
    uiState.webDavPullPreview?.let { preview ->
        add(
            if (preview.format == BackupFormat.LEGACY_R34V_V1) {
                RavenStatusTone.WARNING
            } else {
                RavenStatusTone.SUCCESS
            },
        )
    }
    if (uiState.webDavRestoreCompleted != null) add(RavenStatusTone.SUCCESS)
    if (!uiState.webDavStatusMessage.isNullOrBlank()) add(RavenStatusTone.SUCCESS)
}

/** 存储位置页同屏会出现的语义色调集合（由 UI 状态唯一派生）。 */
internal fun storageScreenTones(uiState: StorageMigrationUiState): Set<RavenStatusTone> = buildSet {
    val status = uiState.status
    val activeLocation = status?.activeLocation ?: StorageLocation.PRIVATE
    if (!uiState.errorMessage.isNullOrBlank()) add(RavenStatusTone.ERROR)
    if (!uiState.infoMessage.isNullOrBlank()) add(RavenStatusTone.SUCCESS)
    if (uiState.effectivePendingLocation != null) add(RavenStatusTone.WARNING)
    if (!status?.note.isNullOrBlank()) add(RavenStatusTone.WARNING)
    if (uiState.sharedSupported) {
        val permissionGranted = status?.sharedPermissionGranted == true
        val sharedWritable = status?.sharedWritable == true
        when {
            !permissionGranted -> add(RavenStatusTone.WARNING)
            sharedWritable -> add(RavenStatusTone.SUCCESS)
            else -> add(RavenStatusTone.ERROR)
        }
    }
    when {
        activeLocation == StorageLocation.SHARED -> add(RavenStatusTone.SUCCESS)
        status?.sharedPermissionGranted == true -> add(RavenStatusTone.SUCCESS)
        else -> add(RavenStatusTone.WARNING)
    }
}

/**
 * 重复扫描屏同屏会出现的语义色调集合（由 UI 状态唯一派生）。
 * 摘要胶囊（重复组数：无组 = SUCCESS，有组 = WARNING）、分组头胶囊（完全一致份数 = WARNING）、
 * 副本来源胶囊（站点下载 = SUCCESS）、失败横幅（ERROR）与删除确认弹层（最后一份副本 = ERROR，
 * 其余 = WARNING）都会落在同一屏，因此统一按屏级预算收敛，避免绿 / 琥珀 / 红三类语义容器并存。
 */
internal fun duplicateScreenTones(uiState: DuplicateScannerUiState): Set<RavenStatusTone> = buildSet {
    if (!uiState.errorMessage.isNullOrBlank()) add(RavenStatusTone.ERROR)
    if (uiState.pendingDeleteCopy != null) {
        add(if (uiState.pendingDeleteIsLastCopy) RavenStatusTone.ERROR else RavenStatusTone.WARNING)
    }
    if (uiState.groups.isEmpty()) {
        add(RavenStatusTone.SUCCESS)
    } else {
        add(RavenStatusTone.WARNING)
        if (uiState.groups.any { group -> group.copies.any { it.source != DuplicateSource.LOCAL } }) {
            add(RavenStatusTone.SUCCESS)
        }
    }
}
