package com.raven.app.feature.settings

import android.app.Application
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.raven.app.core.designsystem.component.RavenUpscalePreferenceRow
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.ImageUpscaleMode
import com.raven.app.core.media.reader.UpscaleEngineEntry
import com.raven.app.core.media.reader.UpscaleEngineState
import com.raven.app.core.media.reader.UpscaleModelEntry
import com.raven.app.core.media.reader.UpscaleModelState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The AI upscale engine and model rows must never start a download on the first tap: the first tap
 * only reveals the confirmation row, and the download starts on the explicit "确认下载" tap.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class UpscaleDownloadConfirmationTest {
    @get:Rule
    val compose = createComposeRule()

    private val model = UpscaleModelEntry(
        id = "raven-sr-2x",
        displayName = "Raven SR 2x",
        description = "轻量超分模型",
        scale = 2,
        sizeBytes = 12L * 1024 * 1024,
        sha256 = "0".repeat(64),
        url = "https://example.invalid/model.bin",
        paramName = "model.param",
        binName = "model.bin",
        inputName = "input",
        outputName = "output",
        prePad = 0,
        internalCrop = false,
        license = "Raven",
    )

    private val engine = UpscaleEngineEntry(
        abi = "arm64-v8a",
        libName = "libncnn.so",
        sizeBytes = 10L * 1024 * 1024,
        sha256 = "1".repeat(64),
        url = "https://example.invalid/engine.so",
    )

    @Test
    fun selectingAScaleShowsItsWarningAndOffHidesIt() {
        val factor = mutableIntStateOf(1)
        compose.setContent {
            RavenTheme {
                RavenUpscalePreferenceRow(
                    selectedMode = ImageUpscaleMode.fromFactor(factor.intValue),
                    onSelectMode = { factor.intValue = it.factor },
                    tagPrefix = "settings_reader_upscale",
                )
            }
        }
        val warning = compose.onNodeWithTag("settings_reader_upscale_warning")
        warning.assertDoesNotExist()
        for (scale in listOf(2, 4)) {
            compose.onNodeWithTag("settings_reader_upscale_$scale").performClick()
            assertEquals(scale, factor.intValue)
            warning.assertIsDisplayed()
        }
        compose.onNodeWithTag("settings_reader_upscale_1").performClick()
        warning.assertDoesNotExist()
    }

    @Test
    fun modelRowDownloadsOnlyAfterTheConfirmationIsTapped() {
        var downloads = 0
        compose.setContent {
            RavenTheme {
                AiUpscaleModelRow(
                    UpscaleModelRowState(
                        state = UpscaleModelState.NotDownloaded,
                        model = model,
                        engine = UpscaleEngineRowState(
                            state = UpscaleEngineState.NotInstalled,
                            entry = null,
                            onDownload = {},
                            onDelete = {},
                        ),
                        onDownload = { downloads++ },
                        onDelete = {},
                    ),
                )
            }
        }

        compose.onNodeWithTag("settings_ai_upscale_action").performClick()
        compose.onNodeWithTag("settings_ai_upscale_confirm").assertIsDisplayed()
        assertEquals(0, downloads)

        compose.onNodeWithTag("settings_ai_upscale_confirm").performClick()
        assertEquals(1, downloads)
    }

    @Test
    fun engineRowDownloadsOnlyAfterTheConfirmationIsTapped() {
        var downloads = 0
        compose.setContent {
            RavenTheme {
                AiUpscaleModelRow(
                    UpscaleModelRowState(
                        state = UpscaleModelState.NotDownloaded,
                        model = model,
                        engine = UpscaleEngineRowState(
                            state = UpscaleEngineState.NotInstalled,
                            entry = engine,
                            onDownload = { downloads++ },
                            onDelete = {},
                        ),
                        onDownload = {},
                        onDelete = {},
                    ),
                )
            }
        }

        compose.onNodeWithTag("settings_ai_upscale_engine_action").performClick()
        compose.onNodeWithTag("settings_ai_upscale_engine_confirm").assertIsDisplayed()
        assertEquals(0, downloads)

        compose.onNodeWithTag("settings_ai_upscale_engine_confirm").performClick()
        assertEquals(1, downloads)
    }
}
