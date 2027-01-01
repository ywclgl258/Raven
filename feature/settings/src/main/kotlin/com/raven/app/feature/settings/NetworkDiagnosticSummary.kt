package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import java.text.NumberFormat
import com.raven.app.core.network.NetworkDiagnosticReport

@Composable
internal fun NetworkStatusPills(state: NetworkDiagnosticsUiState) {
    val report = state.report ?: return
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val statusTone = when {
            state.isProbing -> RavenStatusTone.NEUTRAL
            report.errorMessage != null -> RavenStatusTone.ERROR
            report.httpStatus == null -> if (report.isConnected) RavenStatusTone.NEUTRAL else RavenStatusTone.WARNING
            report.reachable -> RavenStatusTone.SUCCESS
            else -> RavenStatusTone.ERROR
        }
        val statusLabel = when {
            state.isProbing -> "正在探针实测…"
            report.errorMessage != null -> "连接异常"
            report.httpStatus == null -> if (report.isConnected) "待实测" else "网络离线"
            report.reachable -> "连通正常 · HTTP ${report.httpStatus} · ${report.latencyMs} ms"
            else -> "连接异常${report.httpStatus?.let { " · HTTP $it" }.orEmpty()}"
        }
        RavenStatusPill(text = statusLabel, tone = statusTone)
        RavenStatusPill(
            text = if (report.isMetered) "计费网络" else "非计费网络",
            tone = if (report.isMetered) RavenStatusTone.WARNING else RavenStatusTone.NEUTRAL,
        )
    }
}

@Composable
internal fun NetworkDiagnosticSummary(state: NetworkDiagnosticsUiState, report: NetworkDiagnosticReport?) {
    if (report != null) {
        NetworkStatusPills(state)

        RavenGroupedSection(title = "连接与路由快照") {
            RavenGroupedRow(
                title = "目标站点",
                subtitle = report.targetHost,
                value = report.siteName,
            )
            RavenGroupedDivider()
            RavenGroupedRow(
                title = "站点网络路径",
                subtitle = report.proxyDescription,
            )
            RavenGroupedDivider()
            RavenGroupedRow(
                title = "DNS 解析模式",
                value = report.dohPresetTitle,
            )
            RavenGroupedDivider()
            RavenGroupedRow(
                title = "路由纪元 (routeEpoch)",
                value = "#${report.routeEpoch}",
            )
            RavenGroupedDivider()
            RavenGroupedRow(
                title = "最近握手节点",
                subtitle = report.lastPeer.ifBlank { "尚未建立外部连接" },
            )
        }

        val errMsg = report.errorMessage
        if (!errMsg.isNullOrBlank()) {
            SettingsNoticeBanner(
                title = "实测错误信息",
                message = errMsg,
                tone = RavenStatusTone.ERROR,
            )
        }

        RavenGroupedSection(title = "本次运行网络统计") {
            RavenGroupedRow(title = "限速等待次数", value = report.pacingWaitCount.toString())
            RavenGroupedDivider()
            val lookups = report.mediaRedirectLookups
            RavenGroupedRow(
                title = "媒体重定向缓存命中率",
                subtitle = "${lookups.hits} 次命中 · ${lookups.misses} 次未命中",
                value = lookups.hitRate?.let { NumberFormat.getPercentInstance().format(it) } ?: "暂无请求",
            )
            RavenGroupedDivider()
            val imageStats = report.imageLoadStats
            RavenGroupedRow(
                title = "近 10 分钟图源均耗",
                subtitle = "${imageStats.sampleCount} 次实网请求 · ${imageStats.failureCount} 次失败",
                value = imageStats.averageMs?.let { "$it ms" } ?: "暂无请求",
                modifier = Modifier.testTag("settings_image_load_stats"),
            )
        }
    }
}

@Composable
internal fun HostDiagnosticSummary(state: NetworkDiagnosticsUiState) {
    val rotation = state.report?.observedRotation
    if (rotation != null) {
        SettingsNoticeBanner(
            title = if (rotation.isKnownMirror) "已自动跟随已知镜像跳转" else "检测到新的 302 域名跳转",
            message = "${rotation.fromHost} → ${rotation.toHost}" +
                if (rotation.isKnownMirror) "（已更新租约）" else "（尚未列入内置镜像清单）",
            tone = if (rotation.isKnownMirror) RavenStatusTone.SUCCESS else RavenStatusTone.WARNING,
        )
    }
    val hostDiag = state.hostDiagnostics
    if (hostDiag != null) {
        RavenGroupedSection(title = "站点镜像路由与租约状态") {
            RavenGroupedRow(
                title = "当前租约域名",
                subtitle = "候选：${hostDiag.candidateHosts.joinToString(" · ")}",
                value = hostDiag.activeHost ?: "默认直连",
            )
            if (hostDiag.leaseRemainingMs > 0L) {
                RavenGroupedDivider()
                RavenGroupedRow(
                    title = "租约剩余时间",
                    value = "${(hostDiag.leaseRemainingMs / 1000L)} 秒",
                )
            }
            if (hostDiag.coolingDownHosts.isNotEmpty()) {
                RavenGroupedDivider()
                RavenGroupedRow(
                    title = "故障冷却域名",
                    subtitle = hostDiag.coolingDownHosts.entries.joinToString(" · ") { (host, remMs) ->
                        "$host (${remMs / 1000L}s)"
                    },
                    value = "${hostDiag.coolingDownHosts.size} 个",
                )
            }
        }
        val benchmark = state.mirrorBenchmark?.takeIf { it.siteId == state.selectedSiteId }
        if (benchmark != null && benchmark.results.isNotEmpty()) {
            RavenGroupedSection(title = "镜像延迟测速结果") {
                benchmark.results.forEachIndexed { index, item ->
                    if (index > 0) RavenGroupedDivider()
                    val value = item.latencyMs?.let { "$it ms" } ?: "超时"
                    val isWinner = item.host == benchmark.selectedHost
                    RavenGroupedRow(
                        title = item.host,
                        subtitle = if (isWinner) "已选为当前优选镜像" else "权重 ${"%.2f".format(item.weight)}",
                        value = value,
                    )
                }
            }
        }
        if (hostDiag.candidateHosts.size > 1 || hostDiag.recentMirrorSwitches.isNotEmpty()) {
            RavenGroupedSection(title = "本次运行镜像切换历史") {
                if (hostDiag.recentMirrorSwitches.isEmpty()) {
                    RavenGroupedRow(title = "暂无镜像切换")
                }
                hostDiag.recentMirrorSwitches.forEachIndexed { index, switch ->
                    if (index > 0) RavenGroupedDivider()
                    RavenGroupedRow(
                        title = switch.fromHost,
                        subtitle = "切换到 ${switch.toHost}",
                        value = "${switch.count} 次",
                    )
                }
            }
        }
    }
}
