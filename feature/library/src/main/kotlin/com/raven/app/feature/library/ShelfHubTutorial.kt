package com.raven.app.feature.library

import androidx.compose.runtime.Composable
import com.raven.app.core.designsystem.component.RavenFeatureTutorialDialog
import com.raven.app.core.designsystem.component.RavenTutorialStep
import com.raven.app.core.designsystem.icon.RavenIcons

@Composable
internal fun ShelfHubTutorial(
    uiState: LibraryHubUiState,
    onCompleteTutorial: () -> Unit,
    onSkipAllTutorials: () -> Unit,
) {
    if (uiState.showLibraryTutorial) {
        RavenFeatureTutorialDialog(
            featureTitle = "鸦巢功能导览",
            steps = listOf(
                RavenTutorialStep(
                    badge = "收藏",
                    title = "跨站收藏统一管理",
                    description = "「收藏」分栏提供按站点筛选的完整收藏列表，可按文件夹、标签、作者整理并批量移入片单。",
                    icon = RavenIcons.Outlined.FavoriteBorder,
                ),
                RavenTutorialStep(
                    badge = "片单",
                    title = "自定义与智能片单",
                    description = "「片单」分栏收纳待看作品，自定义片单与智能片单支持新建和编辑。",
                    icon = RavenIcons.Outlined.WatchLater,
                ),
                RavenTutorialStep(
                    badge = "离线下载",
                    title = "离线内容统一管理",
                    description = "进行中、已完成与磁盘同步的下载全部集中在这里，顶部可切换瀑布流 / 列表视图并同步磁盘记录。",
                    icon = RavenIcons.Outlined.Collections,
                ),
                RavenTutorialStep(
                    badge = "本地导入与单图收藏",
                    title = "本地内容与高光画面",
                    description = "本地导入 CBZ/ZIP、图片目录与本地视频离线观看；阅读器收藏的单页高光集中在「单图收藏」。",
                    icon = RavenIcons.Outlined.FolderZip,
                ),
            ),
            onComplete = onCompleteTutorial,
            onSkipAll = onSkipAllTutorials,
        )
    }
}
