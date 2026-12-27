package com.raven.app.feature.reader

import android.app.Application
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import com.raven.app.core.designsystem.component.LocalRavenImageRequestDecorator
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.SiteId
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "zh-w360dp-h800dp-mdpi")
class ReaderThumbnailCellTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun onlyFailedRemoteThumbnailUsesCoilAndBufferedPageSkipsBothLoaders() {
        val requests = AtomicInteger()
        val loaded = mutableListOf<Int>()
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val pages = listOf(
            GalleryPage(1, "page", thumbUrl = "file:///missing-thumb.jpg"),
            GalleryPage(2, "page", imageUrl = "scrambled.jpg", unscrambleSeed = "seed"),
            GalleryPage(3, "page", imageUrl = "strips.jpg", stripCount = 8),
            GalleryPage(4, "page", thumbUrl = "offline.jpg"),
            GalleryPage(5, "page", thumbUrl = "buffered.jpg"),
        )
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    CompositionLocalProvider(LocalRavenImageRequestDecorator provides { builder, _ ->
                        requests.incrementAndGet()
                        builder.data(null)
                    }) {
                        RavenTheme {
                            Column(Modifier.width(80.dp)) {
                                pages.forEach { page ->
                                    ReaderThumbnailCell(
                                        SiteId.EHENTAI, page.index, page,
                                        loadedBitmap = bitmap.takeIf { page.index == 5 },
                                        offlineOnly = page.index == 4,
                                        isCurrent = false,
                                        isBookmarked = false,
                                        onLoadThumbnailBitmap = { number, _ -> loaded += number; bitmap },
                                        onClick = {},
                                    )
                                }
                            }
                        }
                    }
                }
            }
            compose.waitUntil(5_000) { 1 in loaded }
            pages.forEach { page ->
                compose.onNodeWithContentDescription("第 ${page.index} 页", useUnmergedTree = true).assertIsDisplayed()
            }
            assertEquals(1, requests.get())
            assertEquals(listOf(1, 2, 3, 4), loaded.sorted())
        }
    }
}
