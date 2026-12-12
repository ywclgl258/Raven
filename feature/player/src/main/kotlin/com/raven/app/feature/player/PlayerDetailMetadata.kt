package com.raven.app.feature.player

import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenMetadataPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.VideoDetail
import java.util.Locale

/**
 * 详情页元数据的纯函数层（DESIGN_SYSTEM v3.2 §8.2 信息密度预算）。
 *
 * 胶囊与紧凑文本的组装从 Composable 下沉到此处，原因有二：
 * 1. §8.2 的预算规则只应有一处实现，详情页不再各写各的「胶囊墙」；
 * 2. Composable 在 JVM 单测中不渲染、无法计入覆盖率，纯函数层可被单测直接覆盖。
 */
internal data class DetailMetadata(
    val pills: List<RavenMetadataPill>,
    val details: List<String>,
)

/** 视频详情页元数据：站点 / 试看 / 点赞胶囊 + 时长 · 观看 · 日期紧凑文本。 */
internal fun buildVideoDetailMetadata(uiState: PlayerUiState): DetailMetadata {
    val item = uiState.local.detail?.item
    val durationSec = item?.durationSeconds
        ?: uiState.effectiveDurationMs.takeIf { it > 0L }?.let { (it / 1_000L).toInt() }
    val durationText = RavenFormatters.formatDuration(durationSec).takeIf { it.isNotEmpty() }
    val viewsText = RavenFormatters.formatCount(item?.views).takeIf { it.isNotEmpty() }?.let { "$it 次观看" }
    val likesText = RavenFormatters.formatCount(item?.likes).takeIf { it.isNotEmpty() }?.let { "$it 赞" }
    val dateText = item?.dateLabel?.takeIf { it.isNotBlank() }

    val pills = buildList {
        if (uiState.local.siteDisplayName.isNotBlank()) {
            add(
                RavenMetadataPill(
                    text = uiState.local.siteDisplayName,
                    tone = if (uiState.isLocal || uiState.isOffline) RavenStatusTone.SUCCESS else RavenStatusTone.NEUTRAL,
                ),
            )
        }
        if (uiState.local.detail?.isPreviewOnly == true) {
            add(RavenMetadataPill(text = "试看预览", tone = RavenStatusTone.WARNING))
        }
        likesText?.let { add(RavenMetadataPill(text = it, tone = RavenStatusTone.NEUTRAL, tabular = true)) }
    }
    return DetailMetadata(pills = pills, details = listOfNotNull(durationText, viewsText, dateText))
}

/** 音声详情页元数据：作品号 / 评分 / 音轨数胶囊 + 时长 · 收听 · 日期紧凑文本。 */
internal fun buildAudioWorkMetadata(ui: AudioWorkUiState): DetailMetadata {
    val item = ui.detail?.item
    val workCode = item?.id?.takeIf { it.isNotBlank() }
    val ratingText = item?.rating?.takeIf { it > 0f }?.let { "★ " + String.format(Locale.US, "%.2f", it) }
    val tracksText = ui.tracks.takeIf { it.isNotEmpty() }?.let { it.size.toString() + " 轨" }
    val durationText = RavenFormatters.formatDuration(item?.durationSeconds).takeIf { it.isNotEmpty() }
    val listenText = RavenFormatters.formatCount(item?.views).takeIf { it.isNotEmpty() }?.let { "$it 收听" }
    val dateText = item?.dateLabel?.takeIf { it.isNotBlank() }

    val pills = buildList {
        workCode?.let { add(RavenMetadataPill(text = it, tone = RavenStatusTone.NEUTRAL)) }
        ratingText?.let {
            add(RavenMetadataPill(text = it, tone = RavenStatusTone.WARNING, icon = RavenIcons.Filled.Star))
        }
        tracksText?.let { add(RavenMetadataPill(text = it, tone = RavenStatusTone.NEUTRAL)) }
    }
    return DetailMetadata(pills = pills, details = listOfNotNull(durationText, listenText, dateText))
}

/** 创作者（社团）与声优名：声优去重且排除社团自身。 */
internal data class CreatorNames(
    val circle: String?,
    val voiceActors: List<String>,
)

internal fun resolveCreatorNames(detail: VideoDetail?): CreatorNames {
    val circle = detail?.item?.author?.name?.takeIf { it.isNotBlank() }
    val voiceActors = detail?.authors.orEmpty()
        .map { it.name.trim() }
        .filter { it.isNotBlank() && it != circle }
        .distinct()
    return CreatorNames(circle = circle, voiceActors = voiceActors)
}
