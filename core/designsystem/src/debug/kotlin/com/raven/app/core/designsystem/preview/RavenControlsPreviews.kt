package com.raven.app.core.designsystem.preview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenFilterChipRow
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenSearchField
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenSegmentedTabs
import com.raven.app.core.designsystem.component.RavenTag
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.RavenTheme

/**
 * Interactive control previews. Lives in the debug variant on purpose: previews are a development
 * aid, not shipped code, and `scripts/check-redlines.ps1` only scans `src/main`.
 */

@Preview(name = "Primary button", widthDp = 320, heightDp = 150)
@Composable
private fun RavenPrimaryButtonPreview() {
    RavenTheme(uiSoundEffectsEnabled = false) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RavenPrimaryButton(text = "立即播放", onClick = {})
            RavenPrimaryButton(text = "加载中", onClick = {}, loading = true)
            RavenPrimaryButton(text = "已完成", onClick = {}, success = true)
            RavenPrimaryButton(text = "不可用", onClick = {}, enabled = false)
        }
    }
}

@Preview(name = "Secondary button", widthDp = 320, heightDp = 120)
@Composable
private fun RavenSecondaryButtonPreview() {
    RavenTheme(uiSoundEffectsEnabled = false) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RavenSecondaryButton(text = "加入片单", onClick = {})
            RavenSecondaryButton(text = "加载中", onClick = {}, loading = true)
            RavenSecondaryButton(text = "不可用", onClick = {}, enabled = false)
        }
    }
}

@Preview(name = "Icon button", widthDp = 320, heightDp = 80)
@Composable
private fun RavenIconButtonPreview() {
    RavenTheme(uiSoundEffectsEnabled = false) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RavenIconButton(
                icon = RavenIcons.Outlined.Search,
                contentDescription = "搜索",
                onClick = {},
            )
            RavenIconButton(
                icon = RavenIcons.Outlined.Star,
                contentDescription = "收藏",
                onClick = {},
            )
            RavenIconButton(
                icon = RavenIcons.Outlined.Download,
                contentDescription = "下载",
                onClick = {},
                enabled = false,
            )
        }
    }
}

@Preview(name = "Filter chip", widthDp = 320, heightDp = 110)
@Composable
private fun RavenFilterChipPreview() {
    RavenTheme(uiSoundEffectsEnabled = false) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RavenFilterChip(label = "最近更新", selected = true, onClick = {})
                RavenFilterChip(label = "周榜", selected = false, onClick = {})
                RavenFilterChip(label = "作者目录", selected = false, onClick = {})
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RavenFilterChip(label = "可删除", selected = true, onClick = {}, onDismiss = {})
                RavenFilterChip(label = "不可用", selected = false, onClick = {}, enabled = false)
            }
        }
    }
}

@Preview(name = "Filter chip row", widthDp = 360, heightDp = 80)
@Composable
private fun RavenFilterChipRowPreview() {
    RavenTheme(uiSoundEffectsEnabled = false) {
        var selected by remember { mutableStateOf("最近更新") }
        RavenFilterChipRow(
            items = listOf("最近更新", "周榜", "作者目录", "标签榜"),
            selectedItem = selected,
            labelProvider = { it },
            onItemSelected = { selected = it },
            modifier = Modifier.padding(vertical = 16.dp),
        )
    }
}

@Preview(name = "Segmented tabs", widthDp = 360, heightDp = 80)
@Composable
private fun RavenSegmentedTabsPreview() {
    RavenTheme(uiSoundEffectsEnabled = false) {
        var selected by remember { mutableStateOf("收藏") }
        RavenSegmentedTabs(
            items = listOf("收藏", "片单", "离线下载", "本地导入"),
            selectedItem = selected,
            labelProvider = { it },
            onItemSelected = { selected = it },
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Preview(name = "Search field", widthDp = 360, heightDp = 90)
@Composable
private fun RavenSearchFieldPreview() {
    RavenTheme(uiSoundEffectsEnabled = false) {
        var query by remember { mutableStateOf("") }
        RavenSearchField(
            query = query,
            onQueryChange = { query = it },
            placeholder = "搜索作品、标签、作者…",
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Preview(name = "Tag", widthDp = 320, heightDp = 80)
@Composable
private fun RavenTagPreview() {
    RavenTheme(uiSoundEffectsEnabled = false) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RavenTag(label = "科幻")
            RavenTag(label = "无描边", showHairline = false)
            RavenTag(label = "长标签名称不会撑破容器")
        }
    }
}
