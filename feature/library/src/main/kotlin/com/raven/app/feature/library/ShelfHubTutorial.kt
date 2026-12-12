package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButton
import com.raven.app.core.designsystem.component.RavenButtonEmphasis
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenButtonTone
import com.raven.app.core.designsystem.component.RavenInlineBanner
import com.raven.app.core.designsystem.component.RavenTutorialStep
import com.raven.app.core.designsystem.icon.RavenIcons

/**
 * 「鸦巢」首入导览的非阻断内联提示：与内容同屏共存、随时关闭（DESIGN_SYSTEM §8.4）。
 * 完整功能指南保留在设置页按需查阅。
 */
@Composable
internal fun ShelfHubTutorial(
    uiState: LibraryHubUiState,
    onCompleteTutorial: () -> Unit,
    onSkipAllTutorials: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!uiState.showLibraryTutorial) return
    RavenInlineBanner(
        title = "鸦巢功能导览",
        message = SHELF_HUB_GUIDE_MESSAGE,
        icon = RavenIcons.Outlined.AutoAwesome,
        messageMaxLines = 12,
        modifier = modifier,
        action = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RavenButton(
                    text = "知道了",
                    onClick = onCompleteTutorial,
                    modifier = Modifier.weight(1f),
                    emphasis = RavenButtonEmphasis.Low,
                    tone = RavenButtonTone.Neutral,
                    size = RavenButtonSize.Small,
                )
                RavenButton(
                    text = "跳过全部引导",
                    onClick = onSkipAllTutorials,
                    modifier = Modifier.weight(1f),
                    emphasis = RavenButtonEmphasis.Low,
                    tone = RavenButtonTone.Neutral,
                    size = RavenButtonSize.Small,
                )
            }
        },
    )
}

private val SHELF_HUB_GUIDE_STEPS = listOf(
    RavenTutorialStep(
        title = "跨站收藏统一管理",
        description = "「收藏」分栏提供按站点筛选的完整收藏列表，可按文件夹、标签、作者整理并批量移入片单。",
    ),
    RavenTutorialStep(
        title = "自定义与智能片单",
        description = "「片单」分栏收纳待看作品，自定义片单与智能片单支持新建和编辑。",
    ),
    RavenTutorialStep(
        title = "离线内容统一管理",
        description = "进行中、已完成与磁盘同步的下载全部集中在这里，顶部可切换瀑布流 / 列表视图并同步磁盘记录。",
    ),
    RavenTutorialStep(
        title = "本地内容与高光画面",
        description = "本地导入 CBZ/ZIP、图片目录与本地视频离线观看；阅读器收藏的单页高光集中在「单图收藏」。",
    ),
)

private val SHELF_HUB_GUIDE_MESSAGE =
    SHELF_HUB_GUIDE_STEPS.joinToString("\n") { "· ${it.title}：${it.description}" }
