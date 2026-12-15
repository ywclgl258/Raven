package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.theme.LocalRavenColors

@Composable
internal fun SiteAgeConfirmationContent(
    isConfirmed: Boolean,
    isLoading: Boolean,
    hasError: Boolean,
    automaticConfirmation: Boolean,
    onAutomaticConfirmationChange: (Boolean) -> Unit,
    onConfirm: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        if (isConfirmed) {
            SettingsNoticeBanner(
                title = stringResource(R.string.site_age_confirmation_confirmed),
                message = stringResource(R.string.site_age_confirmation_complete_message),
                tone = RavenStatusTone.SUCCESS,
                announceChanges = true,
            )
        } else {
            Text(
                text = stringResource(R.string.site_age_confirmation_disclosure),
                style = MaterialTheme.typography.bodyLarge,
                color = LocalRavenColors.current.inkPrimary,
            )
        }
        if (hasError) {
            SettingsNoticeBanner(
                message = stringResource(R.string.site_age_confirmation_retry_message),
                tone = RavenStatusTone.ERROR,
                announceChanges = true,
            )
        }
        if (isConfirmed || automaticConfirmation) {
            RavenGroupedSection {
                RavenGroupedSwitchRow(
                    title = stringResource(R.string.site_age_confirmation_automatic),
                    subtitle = stringResource(
                        if (automaticConfirmation) R.string.site_age_confirmation_revoke
                        else R.string.site_age_confirmation_automatic_description,
                    ),
                    checked = automaticConfirmation,
                    onCheckedChange = onAutomaticConfirmationChange,
                    enabled = !isLoading,
                    modifier = Modifier.testTag("site_account_automatic_age_confirmation"),
                )
            }
        }

        val cancel: @Composable (Modifier) -> Unit = { buttonModifier ->
            RavenSecondaryButton(
                text = stringResource(R.string.site_age_confirmation_cancel),
                onClick = onBack,
                modifier = buttonModifier,
            )
        }
        RavenButtonRow(
            secondary = if (isConfirmed) null else cancel,
            primary = { buttonModifier ->
                val action = if (isConfirmed) R.string.site_account_back else R.string.site_age_confirmation_accept
                RavenPrimaryButton(
                    text = stringResource(action),
                    onClick = if (isConfirmed) onBack else onConfirm,
                    modifier = if (isConfirmed) buttonModifier else buttonModifier.testTag("site_account_confirm_age_button"),
                    loading = !isConfirmed && isLoading,
                    variant = RavenPrimaryButtonVariant.Cta,
                    maxLines = 2,
                )
            },
        )
    }
}
