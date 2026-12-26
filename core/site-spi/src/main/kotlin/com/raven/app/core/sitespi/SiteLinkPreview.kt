package com.raven.app.core.sitespi

import com.raven.app.core.model.SiteId

/**
 * Shared link-recognition preview for "从链接打开" sheets and callers resolving links from text.
 */
data class SiteLinkPreview(
    val siteId: SiteId,
    val siteLabel: String,
    val kindLabel: String,
    val link: ResolvedLink,
)

/**
 * User-facing Chinese label for a [ResolvedLink].
 *
 * When [detailed] is `true`, gallery page indices and novel chapter state are included.
 * When [detailed] is `false`, compact category labels are returned.
 */
fun ResolvedLink.displayKindLabel(detailed: Boolean = true): String = when (this) {
    is ResolvedLink.Video -> "视频"
    is ResolvedLink.Audio -> "音声"
    is ResolvedLink.Gallery -> when {
        !detailed -> "图集"
        pageIndex != null -> "图集 · 第 $pageIndex 页"
        else -> "漫画 / 图集"
    }
    is ResolvedLink.Feed -> if (detailed) "站点列表 / 标签" else "站点列表"
    is ResolvedLink.Directory -> "站点目录"
    is ResolvedLink.Novel -> if (detailed && chapterId != null) "轻小说 · 章节" else "轻小说"
}

/**
 * Resolves share text or a URL against active sites into a [SiteLinkPreview].
 */
fun SiteRegistry.resolveLinkPreview(rawText: String): SiteLinkPreview? {
    val (plugin, link) = resolveLinkFromText(rawText) ?: return null
    return SiteLinkPreview(
        siteId = plugin.id,
        siteLabel = plugin.descriptor.displayName,
        kindLabel = link.displayKindLabel(detailed = true),
        link = link,
    )
}
