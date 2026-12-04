package com.raven.app.feature.settings

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenLinearProgress
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularMediumTextStyle

@Composable
internal fun MigrationFileProgress(colors: RavenExtendedColors, progress: MigrationProgressState) {
    if (progress.totalBytes > 0L) {
        val motionReduced = LocalMotionReduced.current
        val animatedFraction by animateFloatAsState(
            targetValue = progress.fraction.coerceIn(0f, 1f),
            animationSpec = if (motionReduced) {
                snap()
            } else {
                tween(durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing)
            },
            label = "storageMigrationProgress",
        )
        RavenLinearProgress(
            progress = { animatedFraction },
            color = colors.crimson,
            trackColor = colors.surface3,
            modifier = Modifier.fillMaxWidth(),
        )
    } else {
        RavenLinearProgress(
            color = colors.crimson,
            trackColor = colors.surface3,
            modifier = Modifier.fillMaxWidth(),
        )
    }

    if (progress.currentFileName.isNotBlank()) {
        Text(
            text = "当前文件：${progress.currentFileName}",
            style = MaterialTheme.typography.bodySmall,
            color = colors.inkTertiary,
        )
    }
}

internal fun LazyListScope.storageTransferProgress(
    colors: RavenExtendedColors,
    uiState: StorageMigrationUiState,
    onCancelMigration: () -> Unit,
) {
    val progress = uiState.progress
    if (uiState.isMigrating && progress != null) {
        item(key = "storage_migration_progress") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RavenShapes.CardShape)
                    .background(colors.surface1)
                    .border(0.5.dp, colors.crimson.copy(alpha = 0.45f), RavenShapes.CardShape)
                    .padding(16.dp)
                    .testTag("storage_migration_progress_card"),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "正在执行 SHA-256 校验迁移…",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = if (progress.totalBytes > 0L) {
                            "${RavenFormatters.formatByteSize(progress.doneBytes)} / ${RavenFormatters.formatByteSize(progress.totalBytes)}"
                        } else {
                            "准备文件清单…"
                        },
                        style = RavenTabularMediumTextStyle,
                        color = colors.inkSecondary,
                        maxLines = 1,
                    )
                }

                MigrationFileProgress(colors, progress)

                SettingsSecondaryButton(
                    text = "取消迁移",
                    destructive = true,
                    onClick = onCancelMigration,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
