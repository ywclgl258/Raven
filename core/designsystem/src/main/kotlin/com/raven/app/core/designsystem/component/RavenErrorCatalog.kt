package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.BloubMood
import com.raven.app.core.designsystem.theme.LocalRavenColors

/** Twelve canonical empty and error state categories in Raven Design System v3.1. */
enum class RavenErrorCategory {
    FIRST_EMPTY,
    FILTER_EMPTY,
    SEARCH_EMPTY,
    NETWORK,
    AUTH_EXPIRED,
    PERMISSION_REQUIRED,
    SERVER_ERROR,
    ITEM_LOAD_FAILED,
    PARTIAL_SHELF_FAILED,
    OFFLINE,
    NO_SPACE,
    RATE_LIMITED,
}

/** Immutable display metadata for a [RavenErrorCategory]. */
@Immutable
data class RavenErrorCategorySpec(
    val icon: ImageVector,
    val title: String,
    val primaryActionLabel: String,
    val secondaryActionLabel: String?,
)

private val ErrorCategorySpecFactories: Map<RavenErrorCategory, () -> RavenErrorCategorySpec> = mapOf(
    RavenErrorCategory.FIRST_EMPTY to {
        RavenErrorCategorySpec(RavenIcons.Outlined.Inbox, "这里还是空的", "去发现", null)
    },
    RavenErrorCategory.FILTER_EMPTY to {
        RavenErrorCategorySpec(RavenIcons.Outlined.FilterList, "没有符合筛选的结果", "重置筛选", null)
    },
    RavenErrorCategory.SEARCH_EMPTY to {
        RavenErrorCategorySpec(RavenIcons.Outlined.Search, "未找到匹配内容", "清空搜索", "切换站点")
    },
    RavenErrorCategory.NETWORK to {
        RavenErrorCategorySpec(RavenIcons.Outlined.NetworkCheck, "网络连接失败", "重试", "切换镜像")
    },
    RavenErrorCategory.AUTH_EXPIRED to {
        RavenErrorCategorySpec(RavenIcons.Outlined.Lock, "登录状态已失效", "重新登录", "稍后再说")
    },
    RavenErrorCategory.PERMISSION_REQUIRED to {
        RavenErrorCategorySpec(RavenIcons.Outlined.AdminPanelSettings, "需要访问权限", "前往授权", null)
    },
    RavenErrorCategory.SERVER_ERROR to {
        RavenErrorCategorySpec(RavenIcons.Outlined.ErrorOutline, "服务暂时不可用", "重试", "切换站点")
    },
    RavenErrorCategory.ITEM_LOAD_FAILED to {
        RavenErrorCategorySpec(RavenIcons.Outlined.BrokenImage, "内容加载失败", "重新加载", "在浏览器打开")
    },
    RavenErrorCategory.PARTIAL_SHELF_FAILED to {
        RavenErrorCategorySpec(RavenIcons.Outlined.SyncProblem, "部分内容加载失败", "重试失败项", null)
    },
    RavenErrorCategory.OFFLINE to {
        RavenErrorCategorySpec(RavenIcons.Outlined.CloudOff, "当前处于离线状态", "重试连接", "查看离线内容")
    },
    RavenErrorCategory.NO_SPACE to {
        RavenErrorCategorySpec(RavenIcons.Outlined.CleaningServices, "存储空间不足", "清理缓存", "更换目录")
    },
    RavenErrorCategory.RATE_LIMITED to {
        RavenErrorCategorySpec(RavenIcons.Outlined.WarningAmber, "请求过于频繁", "稍后重试", "切换镜像")
    },
)

/** Resolves the canonical icon, heading, and recovery action labels for [category]. */
fun resolveErrorCategorySpec(category: RavenErrorCategory): RavenErrorCategorySpec =
    ErrorCategorySpecFactories.getValue(category)()

@Composable
internal fun ErrorStatePresence(badgeIcon: ImageVector?) {
    val colors = LocalRavenColors.current
    Box(contentAlignment = Alignment.Center) {
        RavenBloubPresence(mood = BloubMood.ERROR, size = 64.dp, accentColor = colors.error, interactive = false)
        if (badgeIcon != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(colors.surface2)
                    .border(0.75.dp, colors.lightRimTop, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(badgeIcon, contentDescription = null, tint = colors.error, modifier = Modifier.size(14.dp))
            }
        }
    }
}
