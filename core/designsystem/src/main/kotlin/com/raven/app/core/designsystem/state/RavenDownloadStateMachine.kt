package com.raven.app.core.designsystem.state

import androidx.compose.runtime.Immutable
import com.raven.app.core.designsystem.component.RavenDownloadRowState
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.resolveDownloadRowTone

/** Maximum number of concurrently running downloads before new tasks enter the queue. */
const val RAVEN_MAX_CONCURRENT_DOWNLOADS: Int = 3

/**
 * Recovery action specification for a single [RavenDownloadRowState].
 *
 * [requiresMeteredConfirm] signals that resuming the download must prompt the user before using
 * a metered cellular network.
 */
@Immutable
data class RavenDownloadRecoverySpec(
    val tone: RavenStatusTone,
    val primaryActionLabel: String?,
    val secondaryActionLabel: String?,
    val requiresMeteredConfirm: Boolean = false,
)

private val DownloadRecoverySpecs: Map<RavenDownloadRowState, RavenDownloadRecoverySpec> = mapOf(
    RavenDownloadRowState.QUEUED to RavenDownloadRecoverySpec(
        tone = resolveDownloadRowTone(RavenDownloadRowState.QUEUED),
        primaryActionLabel = "取消",
        secondaryActionLabel = null,
    ),
    RavenDownloadRowState.DOWNLOADING to RavenDownloadRecoverySpec(
        tone = resolveDownloadRowTone(RavenDownloadRowState.DOWNLOADING),
        primaryActionLabel = "暂停",
        secondaryActionLabel = "取消",
    ),
    RavenDownloadRowState.PAUSED_USER to RavenDownloadRecoverySpec(
        tone = resolveDownloadRowTone(RavenDownloadRowState.PAUSED_USER),
        primaryActionLabel = "继续",
        secondaryActionLabel = "取消",
    ),
    RavenDownloadRowState.PAUSED_METERED to RavenDownloadRecoverySpec(
        tone = resolveDownloadRowTone(RavenDownloadRowState.PAUSED_METERED),
        primaryActionLabel = "移动网络继续",
        secondaryActionLabel = "等待 Wi-Fi",
        requiresMeteredConfirm = true,
    ),
    RavenDownloadRowState.FAILED to RavenDownloadRecoverySpec(
        tone = resolveDownloadRowTone(RavenDownloadRowState.FAILED),
        primaryActionLabel = "重试",
        secondaryActionLabel = "查看详情",
    ),
    RavenDownloadRowState.VERIFYING to RavenDownloadRecoverySpec(
        tone = resolveDownloadRowTone(RavenDownloadRowState.VERIFYING),
        primaryActionLabel = null,
        secondaryActionLabel = null,
    ),
    RavenDownloadRowState.EXTRACTING to RavenDownloadRecoverySpec(
        tone = resolveDownloadRowTone(RavenDownloadRowState.EXTRACTING),
        primaryActionLabel = null,
        secondaryActionLabel = null,
    ),
    RavenDownloadRowState.COMPLETED to RavenDownloadRecoverySpec(
        tone = resolveDownloadRowTone(RavenDownloadRowState.COMPLETED),
        primaryActionLabel = "打开",
        secondaryActionLabel = "删除",
    ),
    RavenDownloadRowState.CANCELLED to RavenDownloadRecoverySpec(
        tone = resolveDownloadRowTone(RavenDownloadRowState.CANCELLED),
        primaryActionLabel = "重新下载",
        secondaryActionLabel = "移除",
    ),
    RavenDownloadRowState.NO_SPACE to RavenDownloadRecoverySpec(
        tone = resolveDownloadRowTone(RavenDownloadRowState.NO_SPACE),
        primaryActionLabel = "清理空间",
        secondaryActionLabel = "重试",
    ),
    RavenDownloadRowState.PERMISSION_DENIED to RavenDownloadRecoverySpec(
        tone = resolveDownloadRowTone(RavenDownloadRowState.PERMISSION_DENIED),
        primaryActionLabel = "授予权限",
        secondaryActionLabel = "查看详情",
    ),
    RavenDownloadRowState.RATE_LIMITED to RavenDownloadRecoverySpec(
        tone = resolveDownloadRowTone(RavenDownloadRowState.RATE_LIMITED),
        primaryActionLabel = "稍后重试",
        secondaryActionLabel = "取消",
    ),
    RavenDownloadRowState.FILE_MISSING to RavenDownloadRecoverySpec(
        tone = resolveDownloadRowTone(RavenDownloadRowState.FILE_MISSING),
        primaryActionLabel = "重新下载",
        secondaryActionLabel = "移除",
    ),
)

/** Resolves the semantic tone, recovery actions, and metered-network flag for all 13 download states. */
fun resolveDownloadRecoverySpec(state: RavenDownloadRowState): RavenDownloadRecoverySpec =
    DownloadRecoverySpecs.getValue(state)

/** Returns `true` when [activeDownloadCount] has reached [RAVEN_MAX_CONCURRENT_DOWNLOADS] (`>= 3`). */
fun shouldQueueNewDownload(activeDownloadCount: Int): Boolean =
    activeDownloadCount >= RAVEN_MAX_CONCURRENT_DOWNLOADS
