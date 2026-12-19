package com.raven.app.feature.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenSheetDoneAction
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LauncherAppearanceSettings(appearance: LauncherAppearance = koinInject()) {
    val active by appearance.activeAlias.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    RavenGroupedRow(
        title = "桌面图标",
        subtitle = "更换桌面入口的名称和图标",
        value = appearance.label(active),
        icon = RavenIcons.Outlined.Apps,
        showChevron = true,
        onClick = { open = true },
    )
    if (open) {
        RavenBottomSheet(
            title = "桌面图标",
            subtitle = "部分系统桌面在切换图标后会短暂刷新或重启应用进程",
            onDismissRequest = {
                if (!busy) {
                    open = false
                    failed = false
                }
            },
            trailingAction = {
                RavenSheetDoneAction(
                    text = "完成",
                    onClick = {
                        if (!busy) {
                            open = false
                            failed = false
                        }
                    },
                    enabled = !busy,
                )
            },
        ) {
            RavenGroupedSection {
                LauncherAppearance.Alias.entries.forEachIndexed { index, alias ->
                    if (index > 0) RavenGroupedDivider()
                    RavenGroupedRow(
                        title = appearance.label(alias),
                        value = if (alias == active) "当前" else null,
                        enabled = !busy,
                        onClick = {
                            if (busy) return@RavenGroupedRow
                            busy = true
                            failed = false
                            scope.launch {
                                val ok = runCatching {
                                    withContext(Dispatchers.IO) { appearance.select(alias) }
                                }.isSuccess
                                busy = false
                                failed = !ok
                                if (ok) open = false
                            }
                        },
                    )
                }
            }
            if (failed) {
                Text(
                    "未能更换桌面图标，请重试。",
                    modifier = Modifier.padding(horizontal = 16.dp),
                    color = LocalRavenColors.current.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
