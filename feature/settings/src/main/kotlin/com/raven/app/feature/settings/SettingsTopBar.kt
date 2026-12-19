package com.raven.app.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.raven.app.core.designsystem.component.RavenBackAction
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.component.RavenTopBarStyle

@Composable
internal fun SettingsTopBar(title: String, onBack: () -> Unit) {
    RavenTopBar(
        title = title,
        navigationIcon = {
            RavenBackAction(
                onClick = onBack,
                modifier = Modifier.testTag("settings_back_button"),
                contentDescription = stringResource(R.string.settings_back),
            )
        },
        style = RavenTopBarStyle(frosted = true),
    )
}
