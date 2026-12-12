package com.raven.app.feature.reader

import com.raven.app.core.designsystem.component.RavenTutorialStep
import com.raven.app.core.designsystem.icon.RavenIcons

/**
 * 作品详情页首入引导的两条要点（DESIGN_SYSTEM §8.4：非阻断内联提示，完整指南见设置页）。
 */
internal fun galleryDetailGuideSteps(): List<RavenTutorialStep> = listOf(
    RavenTutorialStep(
        badge = "核心操作",
        title = "收藏 · 追更 · 本地点赞",
        description = "「收藏」保存作品本身；「追更」在有连载来源的站点直接订阅后续章节；「点赞」在本地记录该作品的标签权重，专门用于驱动鸦巢的智能推荐。",
        icon = RavenIcons.Filled.ThumbUp,
    ),
    RavenTutorialStep(
        badge = "标签菜单",
        title = "标签快捷操作",
        description = "轻点标签即可搜索相关作品。长按可订阅标签更新、复制标签名或编辑中文译名。",
        icon = RavenIcons.Outlined.Search,
    ),
)
