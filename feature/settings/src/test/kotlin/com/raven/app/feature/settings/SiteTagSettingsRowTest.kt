package com.raven.app.feature.settings

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.raven.app.core.designsystem.theme.RavenTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w360dp-h800dp-night-xhdpi")
class SiteTagSettingsRowTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun explainsWhereTagsAreHandledAndOpensOnlyOnTap() {
        val url = "https://e-hentai.org/mytags"
        val opened = mutableListOf<String>()
        val handler = object : UriHandler {
            override fun openUri(uri: String) { opened += uri }
        }
        compose.setContent {
            CompositionLocalProvider(LocalUriHandler provides handler) {
                RavenTheme(uiSoundEffectsEnabled = false) { SiteTagSettingsRow(url) { error(it) } }
            }
        }
        compose.onNodeWithText("原站标签设置").assertIsDisplayed()
        compose.onNodeWithText("由原站处理", substring = true).assertIsDisplayed()
        val row = compose.onNodeWithTag("site_native_tag_settings_row")
        val image = row.captureToImage().asAndroidBitmap()
        val output = File("build/outputs/eh-search/tag-settings.png")
        requireNotNull(output.parentFile).mkdirs()
        output.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        assertTrue(opened.isEmpty())
        row.performClick()
        assertEquals(listOf(url), opened)
    }
}
