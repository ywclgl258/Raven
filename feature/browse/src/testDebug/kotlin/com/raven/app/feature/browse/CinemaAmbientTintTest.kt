package com.raven.app.feature.browse

import android.app.Application
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CinemaAmbientTintTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun changingCoverHoldsTheLastSampleWhileChangingSitesDropsIt() {
        val site = mutableStateOf(SiteId("first"))
        val sample = mutableStateOf<Color?>(Color.Blue)
        var drawn = Color.Unspecified
        compose.setContent {
            val tint = rememberCinemaAmbientTint(site.value, sample.value, Color.Black)
            SideEffect { drawn = tint }
        }
        compose.runOnIdle { assertEquals(Color.Blue, drawn) }
        compose.runOnIdle { sample.value = null }
        compose.runOnIdle { assertEquals(Color.Blue, drawn) }
        compose.runOnIdle { sample.value = Color.Green }
        compose.runOnIdle { assertEquals(Color.Green, drawn) }
        compose.runOnIdle {
            sample.value = null
            site.value = SiteId("second")
        }
        compose.runOnIdle { assertEquals(Color.Black, drawn) }
    }
}
