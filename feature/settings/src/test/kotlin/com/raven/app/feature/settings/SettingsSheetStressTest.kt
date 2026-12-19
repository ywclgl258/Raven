package com.raven.app.feature.settings

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenSheetCancelAction
import com.raven.app.core.designsystem.component.RavenSheetDoneAction
import com.raven.app.core.designsystem.component.RavenSheetSurface
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * break-ui style stress gates for settings sheets: 320dp narrow width, 200% font scale and
 * extreme-length titles/names must keep the Cancel/Done top bar visible and operable.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w320dp-h640dp-mdpi")
class SettingsSheetStressTest {
    @get:Rule val compose = createComposeRule()

    private val extremeTitle = "管理应用解锁 PIN · " + "超长标题".repeat(24)
    private val extremeSubtitle = "4 至 8 位数字，经加盐 PBKDF2 与 AndroidKeyStore 加密保存；" +
        "https://example.com/very/long/path/" + "segment/".repeat(30) + "final.zip"

    @Test
    fun sheetSurfaceTopBarSurvives320dpWidthAnd200PercentFont() {
        var cancels = 0
        var dones = 0
        compose.setContent {
            RavenTheme(reduceMotion = true) {
                CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 2f)) {
                    Box(modifier = Modifier.width(320.dp)) {
                        RavenSheetSurface(
                            title = extremeTitle,
                            subtitle = extremeSubtitle,
                            leadingAction = {
                                RavenSheetCancelAction(
                                    onClick = { cancels += 1 },
                                    modifier = Modifier.testTag("stress_cancel"),
                                )
                            },
                            trailingAction = {
                                RavenSheetDoneAction(
                                    onClick = { dones += 1 },
                                    text = "保存并启用",
                                    modifier = Modifier.testTag("stress_done"),
                                )
                            },
                        ) { Text("body") }
                    }
                }
            }
        }
        compose.onNodeWithTag("stress_cancel").assertIsDisplayed().performClick()
        compose.onNodeWithTag("stress_done").assertIsDisplayed().performClick()
        assertEquals(1, cancels)
        assertEquals(1, dones)
    }

    @Test
    fun cookieImportSheetKeepsTopBarUsableAt320dpLargeFontAndLongSiteName() {
        val plugin = requireNotNull(createTestSiteRegistry().get(SiteId.EXHENTAI))
        val longSite = plugin.descriptor.copy(displayName = "超长站点名称".repeat(30))
        var state by mutableStateOf(SiteAccountUiState(plugin.id, longSite, authMode = plugin.authProvider.mode))
        var confirmed = ""
        compose.setContent {
            RavenTheme(reduceMotion = true) {
                CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 2f)) {
                    Box(modifier = Modifier.width(320.dp)) {
                        AccountCookieImport(
                            uiState = state,
                            onCookieInputChange = { state = state.copy(cookieInput = it) },
                            onImportCookies = { confirmed = state.cookieInput },
                            site = longSite,
                            onDismiss = {},
                        )
                    }
                }
            }
        }
        compose.onNodeWithText("取消").assertIsDisplayed()
        val submit = compose.onNodeWithTag("site_account_cookie_submit_button").assertIsDisplayed().assertIsNotEnabled()
        val raw = "ipb_member_id=12\nipb_pass_hash=abcdefghijklmnop"
        compose.onNodeWithTag("site_account_cookie_text_field").performTextInput(raw)
        compose.waitForIdle()
        assertEquals("", confirmed)
        submit.performClick()
        assertEquals(raw, confirmed)
    }
}