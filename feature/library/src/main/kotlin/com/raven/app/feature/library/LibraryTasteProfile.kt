package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.model.TagRef
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LibraryTasteProfile(
    tags: List<WeightedTagDisplay>,
    onAdjust: (TagRef, LibraryTagPreference) -> Unit,
) {
    if (tags.isEmpty()) return
    var expanded by rememberSaveable { mutableStateOf(false) }
    var selectedTag by rememberSaveable { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        RavenSecondaryButton(
            text = if (expanded) "收起端侧口味画像" else "端侧口味画像",
            onClick = { expanded = !expanded },
            modifier = Modifier.fillMaxWidth(),
        )
        if (expanded) {
            tags.forEach { entry ->
                RavenTextButton(
                    text = "${entry.displayLabel} · ${entry.preference.label(entry.normalizedWeight)}",
                    onClick = { selectedTag = entry.key() },
                )
            }
        }
    }
    tags.firstOrNull { it.key() == selectedTag }?.let { entry ->
        RavenBottomSheet(
            title = entry.displayLabel,
            subtitle = "当前：${entry.preference.label(entry.normalizedWeight)}",
            onDismissRequest = { selectedTag = null },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                LibraryTagPreference.entries.forEach { choice ->
                    RavenTextButton(
                        text = when (choice) {
                            LibraryTagPreference.DEFAULT -> "恢复默认权重"
                            LibraryTagPreference.REDUCED -> "降低权重"
                            LibraryTagPreference.BLOCKED -> "屏蔽此标签"
                        },
                        onClick = {
                            onAdjust(entry.tag, choice)
                            selectedTag = null
                        },
                    )
                }
                Text("标签偏好保存在此设备。", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private fun WeightedTagDisplay.key(): String = "${tag.namespace}:${tag.slug.ifBlank { tag.label }}"

private fun LibraryTagPreference.label(weight: Float): String = when (this) {
    LibraryTagPreference.DEFAULT -> "${(weight * 100).roundToInt()}%"
    LibraryTagPreference.REDUCED -> "已降权 ${(weight * 100).roundToInt()}%"
    LibraryTagPreference.BLOCKED -> "已屏蔽"
}
