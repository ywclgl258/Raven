package com.raven.app.feature.settings

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w360dp-h640dp-mdpi")
class SiteAccountCookieImportTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun fileChoiceAndMaskedPasteRequireExplicitSubmission() {
        val plugin = requireNotNull(createTestSiteRegistry().get(SiteId.EXHENTAI))
        var state by mutableStateOf(SiteAccountUiState(plugin.id, plugin.descriptor, authMode = plugin.authProvider.mode))
        var confirmed = ""
        compose.setContent {
            RavenTheme(reduceMotion = true) {
                AccountCookieImport(
                    uiState = state,
                    onCookieInputChange = { state = state.copy(cookieInput = it) },
                    onImportCookies = { confirmed = state.cookieInput },
                    site = plugin.descriptor,
                    onDismiss = {},
                )
            }
        }
        compose.onNodeWithTag("site_account_cookie_file_button").assertIsDisplayed()
        val submit = compose.onNodeWithTag("site_account_cookie_submit_button").assertIsNotEnabled()
        val raw = "ipb_member_id=12\nipb_pass_hash=abcdefghijklmnop"
        compose.onNodeWithTag("site_account_cookie_text_field").performTextInput(raw)
        compose.waitForIdle()
        assertEquals("", confirmed)
        submit.performScrollTo().performClick()
        assertEquals(raw, confirmed)
    }
}
