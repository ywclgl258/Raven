package com.raven.app.feature.settings

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import com.raven.app.core.designsystem.component.RavenCollapsingLargeTitleTopBar
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.component.RavenTopBarStyle
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.RavenExtendedColors

@Composable
internal fun BoxScope.SettingsTopBar(
    navigator: SettingsNavigator,
    colors: RavenExtendedColors,
    compactCollapseFraction: Float,
    isWide: Boolean,
    onMeasureTopBar: (Dp) -> Unit,
    density: Density,
) {
    val topBarBackButton: @Composable () -> Unit = {
        RavenIconButton(
            onClick = navigator::navigateBack,
            modifier = Modifier.testTag("settings_back_button"),
            contentDescription = "返回",
        ) {
            Icon(
                imageVector = RavenIcons.AutoMirrored.ArrowBack,
                contentDescription = null,
                tint = colors.inkPrimary,
            )
        }
    }
    val topBarMeasureModifier = Modifier
        .align(Alignment.TopCenter)
        .onSizeChanged { size ->
            if (size.height > 0) {
                onMeasureTopBar(with(density) { size.height.toDp() })
            }
        }
    if (isWide) {
        RavenTopBar(
            title = "设置",
            subtitle = "渡鸦 Raven 偏好与安全中心",
            navigationIcon = topBarBackButton,
            modifier = topBarMeasureModifier,
            style = RavenTopBarStyle(frosted = true),
        )
    } else {
        RavenCollapsingLargeTitleTopBar(
            title = "设置",
            subtitle = "渡鸦 Raven 偏好与安全中心",
            collapseFraction = compactCollapseFraction,
            navigationIcon = topBarBackButton,
            modifier = topBarMeasureModifier,
        )
    }
}
