package com.raven.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenAdaptiveScaffold
import com.raven.app.core.designsystem.component.RavenTopDestination
import com.raven.app.testing.screenshot.RavenScreenshotTest
import com.raven.app.testing.screenshot.ScreenshotViewport

/**
 * Visual baseline for the adaptive shell itself: bottom bar (compact), start rail (medium), and
 * permanent drawer (expanded). The per-screen baselines never render the navigation container, so
 * this is the only guard for the navigation morphology switch.
 */
class RavenShellScreenshotTest : RavenScreenshotTest() {
    override fun render(viewport: ScreenshotViewport) {
        capture("shell", viewport, "raven_adaptive_scaffold", {
            compose.onNodeWithTag(RavenTopDestination.HOME.testTag).assertExists()
        }) {
            RavenAdaptiveScaffold(
                currentDestination = RavenTopDestination.HOME,
                onDestinationSelected = {},
                badges = mapOf(RavenTopDestination.PROFILE to 3),
            ) {
                ShellPreviewContent()
            }
        }
    }
}

@Composable
private fun ShellPreviewContent() {
    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(text = "外壳占位内容", style = androidx.compose.material3.MaterialTheme.typography.titleLarge)
        Text(text = "导航形态由窗口宽度决定：底栏 / 侧栏 / 抽屉。", style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
    }
}
