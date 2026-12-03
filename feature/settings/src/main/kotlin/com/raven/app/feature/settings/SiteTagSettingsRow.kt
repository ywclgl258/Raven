package com.raven.app.feature.settings

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection

@Composable
internal fun SiteTagSettingsRow(url: String) {
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    RavenGroupedSection {
        RavenGroupedRow(
            title = stringResource(R.string.site_tag_settings_title),
            subtitle = stringResource(R.string.site_tag_settings_subtitle),
            modifier = Modifier.testTag("site_native_tag_settings_row"),
            showChevron = true,
            onClick = {
                try {
                    uriHandler.openUri(url)
                } catch (error: IllegalArgumentException) {
                    RavenLog.w("SiteTagSettings", "Unable to open original tag settings", error)
                    Toast.makeText(context, R.string.site_tag_settings_open_failed, Toast.LENGTH_SHORT).show()
                }
            },
        )
    }
}
