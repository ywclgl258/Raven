package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenBottomSheetStyle
import com.raven.app.core.designsystem.component.RavenSheetDetent
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenTextButtonTone
import com.raven.app.core.designsystem.state.RAVEN_SITE_SWITCH_STATE_TAG
import com.raven.app.core.designsystem.state.shouldShowSiteSwitcherSearch
import com.raven.app.core.designsystem.theme.RavenLayout
import com.raven.app.core.designsystem.theme.rememberRavenWindowSize

private enum class SiteSwitcherMode { Browse, Manage, Startup }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SiteSwitcherSheet(
    state: SiteSwitcherState,
    actions: SiteSwitcherActions,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    scopeDescription: String? = null,
    scopeSelector: (@Composable () -> Unit)? = null,
) {
    var mode by rememberSaveable { mutableStateOf(SiteSwitcherMode.Browse) }
    LaunchedEffect(state.activeSiteId) {
        actions.onWarmCandidateSites(state.sites)
    }
    val searchable = shouldShowSiteSwitcherSearch(state.sites.size)
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val windowWidthDp = rememberRavenWindowSize().widthDp
    val switcherMaxWidth = if (windowWidthDp < RavenLayout.BREAKPOINT_MD_DP) {
        windowWidthDp.coerceAtLeast(320).dp
    } else {
        (windowWidthDp - 16).coerceIn(RavenLayout.BREAKPOINT_MD_DP - 16, 980).dp
    }
    val dismiss = {
        focusManager.clearFocus()
        keyboardController?.hide()
        onDismissRequest()
    }
    RavenBottomSheet(
        detent = if (searchable) RavenSheetDetent.Large else RavenSheetDetent.Auto,
        style = RavenBottomSheetStyle(maxWidth = switcherMaxWidth),
        onDismissRequest = dismiss,
        modifier = modifier.testTag("site_switcher_sheet"),
        title = stringResource(R.string.site_switcher_title),
        subtitle = when (mode) {
            SiteSwitcherMode.Browse -> scopeDescription
            SiteSwitcherMode.Manage -> stringResource(R.string.site_switcher_edit_hint)
            SiteSwitcherMode.Startup -> stringResource(R.string.site_switcher_startup_hint)
        },
        trailingAction = {
            SiteSwitcherEditButton(mode != SiteSwitcherMode.Browse) {
                mode = when (mode) {
                    SiteSwitcherMode.Browse, SiteSwitcherMode.Startup -> SiteSwitcherMode.Manage
                    SiteSwitcherMode.Manage -> SiteSwitcherMode.Browse
                }
            }
        },
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth().testTag(RAVEN_SITE_SWITCH_STATE_TAG)) {
            if (mode == SiteSwitcherMode.Browse) scopeSelector?.invoke()
            SiteSwitcherDrawerContent(
                state = state,
                actions = actions.copy(
                    onSelectSite = { siteId ->
                        actions.onSelectSite(siteId)
                        dismiss()
                    },
                    onSelectStartupDefaultSite = { siteId ->
                        actions.onSelectStartupDefaultSite(siteId)
                        mode = SiteSwitcherMode.Manage
                    },
                ),
                editPinsMode = mode == SiteSwitcherMode.Manage,
                startupSiteMode = mode == SiteSwitcherMode.Startup,
                onToggleStartupSiteMode = {
                    mode = if (mode == SiteSwitcherMode.Startup) SiteSwitcherMode.Manage else SiteSwitcherMode.Startup
                },
                modifier = if (searchable) Modifier.fillMaxWidth().weight(1f)
                else Modifier.fillMaxWidth().heightIn(max = 560.dp),
            )
        }
    }
}

@Composable
private fun SiteSwitcherEditButton(editing: Boolean, onClick: () -> Unit) {
    RavenTextButton(
        text = stringResource(if (editing) R.string.site_switcher_done else R.string.site_switcher_manage),
        onClick = onClick,
        modifier = Modifier.testTag("site_switcher_edit_pins_button"),
        tone = if (editing) RavenTextButtonTone.Accent else RavenTextButtonTone.Neutral,
        maxLines = 2,
    )
}
