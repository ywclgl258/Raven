package com.raven.app.feature.settings

import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors

@Composable
internal fun SettingsTopBar(title: String, onBack: () -> Unit) {
    RavenTopBar(
        title = title,
        navigationIcon = {
            RavenIconButton(
                onClick = onBack,
                modifier = Modifier.testTag("settings_back_button"),
                contentDescription = stringResource(R.string.settings_back),
            ) {
                Icon(
                    imageVector = RavenIcons.AutoMirrored.ArrowBack,
                    contentDescription = null,
                    tint = LocalRavenColors.current.inkPrimary,
                )
            }
        },
    )
}
