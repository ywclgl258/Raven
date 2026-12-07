package com.raven.app.core.database

import com.raven.app.core.database.mapper.toNovelEntity
import com.raven.app.core.database.mapper.toNovelTypography
import com.raven.app.core.database.model.NovelReadingDirection
import com.raven.app.core.database.model.NovelTypographySettings
import org.junit.Assert.assertEquals
import org.junit.Test

class NovelPreferenceMappersTest {
    @Test fun roundTripsAllNovelTypographyFields() {
        val settings = NovelTypographySettings(
            fontSizeSp = 22,
            lineHeight = 1.9f,
            paragraphSpacingDp = 20,
            paragraphIndentChars = 3,
            horizontalMarginDp = 32,
            readingDirection = NovelReadingDirection.PAGED_RTL,
            themeId = "SEPIA",
            keepScreenOn = true,
            brightnessPercent = 64,
            autoScrollSpeedDp = 90,
        )
        val restored = settings.toNovelEntity("site", "book").toNovelTypography()
        assertEquals(settings.copy(), restored)
    }

    @Test fun clampsOutOfRangeValuesOnSanitize() {
        val restored = NovelTypographySettings(brightnessPercent = 500, autoScrollSpeedDp = -20)
            .toNovelEntity()
            .toNovelTypography()
        assertEquals(NovelTypographySettings.MAX_BRIGHTNESS_PERCENT, restored.brightnessPercent)
        assertEquals(0, restored.autoScrollSpeedDp)
    }
}
