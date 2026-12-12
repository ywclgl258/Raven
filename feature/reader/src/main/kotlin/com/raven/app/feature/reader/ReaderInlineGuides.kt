package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButton
import com.raven.app.core.designsystem.component.RavenButtonEmphasis
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenButtonTone
import com.raven.app.core.designsystem.component.RavenInlineBanner
import com.raven.app.core.designsystem.component.RavenTutorialStep
import com.raven.app.core.designsystem.icon.RavenIcons

/**
 * 首入引导的非阻断内联提示（DESIGN_SYSTEM §8.4）。
 *
 * 与内容同屏共存、随时关闭，不再弹出阻断式模态；「知道了」与「跳过全部引导」两个出口保留，
 * 完整功能指南仍在设置页按需查阅。
 */
@Composable
internal fun ReaderInlineGuide(
    title: String,
    steps: List<RavenTutorialStep>,
    onComplete: () -> Unit,
    onSkipAll: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String? = null,
) {
    if (steps.isEmpty()) return
    RavenInlineBanner(
        title = title,
        message = steps.joinToString("\n") { "· ${it.title}：${it.description}" },
        icon = steps.first().icon,
        messageMaxLines = 10,
        modifier = modifier.then(testTag?.let { Modifier.testTag(it) } ?: Modifier),
        action = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RavenButton(
                    text = "知道了",
                    onClick = onComplete,
                    modifier = Modifier.weight(1f),
                    emphasis = RavenButtonEmphasis.Low,
                    tone = RavenButtonTone.Neutral,
                    size = RavenButtonSize.Small,
                )
                RavenButton(
                    text = "跳过全部引导",
                    onClick = onSkipAll,
                    modifier = Modifier.weight(1f),
                    emphasis = RavenButtonEmphasis.Low,
                    tone = RavenButtonTone.Neutral,
                    size = RavenButtonSize.Small,
                )
            }
        },
    )
}
