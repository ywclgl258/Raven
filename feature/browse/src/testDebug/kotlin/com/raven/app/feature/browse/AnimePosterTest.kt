package com.raven.app.feature.browse

import android.graphics.Bitmap
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.LocalRavenImageRequestDecorator
import com.raven.app.core.designsystem.component.RavenCoverFrame
import com.raven.app.core.designsystem.component.RavenVideoCard
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AnimePosterTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun decodedPosterOverridesPlaceholderAndFollowsCoverChangesWithoutAffectingVideos() {
        var site by mutableStateOf(SiteId.HUAZIDM)
        var bitmap by mutableStateOf(Bitmap.createBitmap(150, 200, Bitmap.Config.ARGB_8888))
        compose.setContent {
            val image = bitmap
            val item = MediaItem(
                site, "1", "", MediaKind.VIDEO, "示例",
                coverUrl = "cover-${image.width}", coverAspectRatio = 0.65f,
            )
            RavenTheme(reduceMotion = true, uiSoundEffectsEnabled = false) {
                CompositionLocalProvider(LocalRavenImageRequestDecorator provides { builder, _ -> builder.data(image) }) {
                    RavenVideoCard(item, {}, Modifier.width(144.dp))
                }
            }
        }
        awaitRatio(0.75f)
        compose.runOnIdle { bitmap = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888) }
        awaitRatio(1f)
        compose.runOnIdle {
            site = SiteId.MXFUNS
            bitmap = Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888)
        }
        awaitRatio(1.5f)
        compose.runOnIdle { site = SiteId.HANIME1 }
        awaitRatio(16f / 9f)
    }

    @Test
    fun missingArtworkUsesPortraitPlaceholderOrKnownDimensions() {
        var ratio by mutableStateOf<Float?>(null)
        compose.setContent {
            RavenTheme {
                RavenCoverFrame(SiteId.MXFUNS, "", Modifier.width(144.dp).testTag("frame"), coverAspectRatio = ratio)
            }
        }
        fun aspect() = compose.onNodeWithTag("frame").fetchSemanticsNode().size.let { it.width.toFloat() / it.height }
        assertEquals(2f / 3f, aspect(), 0.01f)
        compose.runOnIdle { ratio = 0.8f }
        assertEquals(0.8f, aspect(), 0.01f)
    }

    private fun awaitRatio(expected: Float) {
        compose.waitUntil(timeoutMillis = 5_000) {
            val size = compose.onAllNodesWithTag("raven_image_ready", useUnmergedTree = true)
                .fetchSemanticsNodes().singleOrNull()?.size ?: return@waitUntil false
            abs(size.width.toFloat() / size.height - expected) < 0.01f
        }
    }
}
