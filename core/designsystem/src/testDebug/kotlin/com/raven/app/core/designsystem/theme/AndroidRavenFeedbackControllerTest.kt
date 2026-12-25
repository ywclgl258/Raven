package com.raven.app.core.designsystem.theme

import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidRavenFeedbackControllerTest {
    @Test
    fun soundDisabledNeverCreatesSfxCacheDirectory() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val sfxDir = File(context.cacheDir, "raven_sfx_v1")
        sfxDir.deleteRecursively()
        val noOpHaptic = object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) = Unit
        }
        val controller = AndroidRavenFeedbackController(
            context = context,
            hapticProvider = { noOpHaptic },
            soundEnabledProvider = { false },
            hapticEnabledProvider = { false },
        )
        try {
            controller.perform(RavenFeedbackEffect.TAP)
            controller.release()
            assertFalse("raven_sfx_v1 must not be created when UI sound effects are disabled", sfxDir.exists())
        } finally {
            controller.release()
        }
    }
}
