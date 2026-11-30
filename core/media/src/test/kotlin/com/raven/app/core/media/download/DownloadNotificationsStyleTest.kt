package com.raven.app.core.media.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadNotificationsStyleTest {

    @Test
    fun `api 36 determinate non-private download activates ProgressStyle with crimson and track segments`() {
        val spec = DownloadNotifications.resolveProgressNotificationSpec(
            sdkInt = DownloadNotifications.ANDROID_16_API_LEVEL,
            progress = 45,
            max = 100,
            indeterminate = false,
            privacySensitive = false,
            allowPauseAction = true,
        )

        assertTrue(spec.useProgressStyle)
        assertFalse(spec.indeterminate)
        assertEquals(45, spec.progress)
        assertEquals(100, spec.max)
        assertEquals(DownloadNotifications.BRAND_ACCENT_COLOR, spec.accentColor)
        assertTrue(spec.showPauseAction)
        assertEquals(
            listOf(
                ProgressSegmentSpec(length = 45, color = DownloadNotifications.BRAND_ACCENT_COLOR),
                ProgressSegmentSpec(length = 55, color = DownloadNotifications.PROGRESS_REMAINING_SEGMENT_COLOR),
            ),
            spec.segments,
        )
        assertTrue(spec.segments.all { it.length > 0 })
        assertEquals(spec.max, spec.segments.sumOf { it.length })
    }

    @Test
    fun `api below 36 gracefully falls back to standard NotificationCompat progress`() {
        for (sdkInt in listOf(24, 31, 34, 35)) {
            val spec = DownloadNotifications.resolveProgressNotificationSpec(
                sdkInt = sdkInt,
                progress = 12,
                max = 40,
                indeterminate = false,
                privacySensitive = false,
                allowPauseAction = true,
            )

            assertFalse("API $sdkInt must not activate ProgressStyle", spec.useProgressStyle)
            assertFalse(spec.indeterminate)
            assertEquals(12, spec.progress)
            assertEquals(40, spec.max)
            assertEquals(DownloadNotifications.BRAND_ACCENT_COLOR, spec.accentColor)
            assertTrue(spec.segments.isEmpty())
            assertTrue(spec.showPauseAction)
        }
    }

    @Test
    fun `privacy-sensitive mode disables ProgressStyle, forces indeterminate, and removes brand accent color`() {
        val spec = DownloadNotifications.resolveProgressNotificationSpec(
            sdkInt = DownloadNotifications.ANDROID_16_API_LEVEL,
            progress = 70,
            max = 100,
            indeterminate = false,
            privacySensitive = true,
            allowPauseAction = true,
        )

        assertFalse(spec.useProgressStyle)
        assertTrue(spec.indeterminate)
        assertEquals(0, spec.progress)
        assertEquals(0, spec.max)
        assertNull(spec.accentColor)
        assertTrue(spec.segments.isEmpty())
        assertTrue(spec.showPauseAction)
    }

    @Test
    fun `indeterminate or non-positive max falls back cleanly on api 36`() {
        val indeterminateSpec = DownloadNotifications.resolveProgressNotificationSpec(
            sdkInt = DownloadNotifications.ANDROID_16_API_LEVEL,
            progress = 20,
            max = 100,
            indeterminate = true,
            privacySensitive = false,
        )
        assertFalse(indeterminateSpec.useProgressStyle)
        assertTrue(indeterminateSpec.indeterminate)
        assertEquals(0, indeterminateSpec.progress)
        assertEquals(0, indeterminateSpec.max)
        assertTrue(indeterminateSpec.segments.isEmpty())
        assertEquals(DownloadNotifications.BRAND_ACCENT_COLOR, indeterminateSpec.accentColor)

        val zeroMaxSpec = DownloadNotifications.resolveProgressNotificationSpec(
            sdkInt = DownloadNotifications.ANDROID_16_API_LEVEL,
            progress = 5,
            max = 0,
            indeterminate = false,
            privacySensitive = false,
        )
        assertFalse(zeroMaxSpec.useProgressStyle)
        assertTrue(zeroMaxSpec.indeterminate)
        assertEquals(0, zeroMaxSpec.progress)
        assertEquals(0, zeroMaxSpec.max)
        assertTrue(zeroMaxSpec.segments.isEmpty())
    }

    @Test
    fun `segment builder clamps out-of-range progress and never emits zero-length segments`() {
        val atZero = DownloadNotifications.buildProgressSegments(progress = 0, max = 100)
        assertEquals(
            listOf(ProgressSegmentSpec(length = 100, color = DownloadNotifications.PROGRESS_REMAINING_SEGMENT_COLOR)),
            atZero,
        )

        val atFull = DownloadNotifications.buildProgressSegments(progress = 100, max = 100)
        assertEquals(
            listOf(ProgressSegmentSpec(length = 100, color = DownloadNotifications.BRAND_ACCENT_COLOR)),
            atFull,
        )

        val underflow = DownloadNotifications.buildProgressSegments(progress = -25, max = 50)
        assertEquals(
            listOf(ProgressSegmentSpec(length = 50, color = DownloadNotifications.PROGRESS_REMAINING_SEGMENT_COLOR)),
            underflow,
        )

        val overflow = DownloadNotifications.buildProgressSegments(progress = 999, max = 50)
        assertEquals(
            listOf(ProgressSegmentSpec(length = 50, color = DownloadNotifications.BRAND_ACCENT_COLOR)),
            overflow,
        )

        assertTrue(DownloadNotifications.buildProgressSegments(progress = 10, max = 0).isEmpty())
        assertTrue(DownloadNotifications.buildProgressSegments(progress = 10, max = -5).isEmpty())

        val clampedSpec = DownloadNotifications.resolveProgressNotificationSpec(
            sdkInt = DownloadNotifications.ANDROID_16_API_LEVEL,
            progress = 150,
            max = 100,
            indeterminate = false,
            privacySensitive = false,
        )
        assertTrue(clampedSpec.useProgressStyle)
        assertEquals(100, clampedSpec.progress)
        assertEquals(100, clampedSpec.max)
        assertTrue(clampedSpec.segments.all { it.length > 0 })
    }

    @Test
    fun `accent color policy returns crimson or error normally and null when privacy-sensitive`() {
        assertEquals(
            0xFFFF4D58.toInt(),
            DownloadNotifications.resolveNotificationAccentColor(privacySensitive = false, isError = false),
        )
        assertEquals(
            DownloadNotifications.ERROR_ACCENT_COLOR,
            DownloadNotifications.resolveNotificationAccentColor(privacySensitive = false, isError = true),
        )
        assertNull(DownloadNotifications.resolveNotificationAccentColor(privacySensitive = true, isError = false))
        assertNull(DownloadNotifications.resolveNotificationAccentColor(privacySensitive = true, isError = true))
    }

    @Test
    fun `event notification content redacts titles, details, and accent color when privacy-sensitive`() {
        val secretTitle = "Confidential Title 42"
        val secretDetail = "1080p · 512.0 MB"

        val publicDone = DownloadNotifications.formatEventNotificationContent(
            isCompleted = true,
            isVideo = true,
            title = secretTitle,
            detail = secretDetail,
            privacySensitive = false,
        )
        assertEquals("视频离线下载完成", publicDone.title)
        assertEquals("$secretTitle · $secretDetail", publicDone.body)
        assertEquals(DownloadNotifications.BRAND_ACCENT_COLOR, publicDone.accentColor)
        assertFalse(publicDone.visibilitySecret)

        val privateDone = DownloadNotifications.formatEventNotificationContent(
            isCompleted = true,
            isVideo = true,
            title = secretTitle,
            detail = secretDetail,
            privacySensitive = true,
        )
        assertFalse(privateDone.title.contains(secretTitle))
        assertFalse(privateDone.body.contains(secretTitle))
        assertFalse(privateDone.body.contains(secretDetail))
        assertNull(privateDone.accentColor)
        assertTrue(privateDone.visibilitySecret)

        val publicFail = DownloadNotifications.formatEventNotificationContent(
            isCompleted = false,
            isVideo = false,
            title = "",
            detail = "HTTP 403",
            privacySensitive = false,
        )
        assertEquals("图集离线下载失败", publicFail.title)
        assertEquals("离线图集 · HTTP 403", publicFail.body)
        assertEquals(DownloadNotifications.ERROR_ACCENT_COLOR, publicFail.accentColor)
        assertFalse(publicFail.visibilitySecret)

        val privateFail = DownloadNotifications.formatEventNotificationContent(
            isCompleted = false,
            isVideo = false,
            title = secretTitle,
            detail = "HTTP 403",
            privacySensitive = true,
        )
        assertFalse(privateFail.title.contains(secretTitle))
        assertFalse(privateFail.body.contains(secretTitle))
        assertFalse(privateFail.body.contains("403"))
        assertNull(privateFail.accentColor)
        assertTrue(privateFail.visibilitySecret)
    }

    @Test
    fun `pause action boundary respects active count, blocking error, and distinct service actions`() {
        assertTrue(DownloadNotifications.shouldAttachPauseAction(activeCount = 1, hasBlockingError = false))
        assertTrue(DownloadNotifications.shouldAttachPauseAction(activeCount = 3, hasBlockingError = false))
        assertFalse(DownloadNotifications.shouldAttachPauseAction(activeCount = 0, hasBlockingError = false))
        assertFalse(DownloadNotifications.shouldAttachPauseAction(activeCount = -1, hasBlockingError = false))
        assertFalse(DownloadNotifications.shouldAttachPauseAction(activeCount = 2, hasBlockingError = true))

        val disabledActionSpec = DownloadNotifications.resolveProgressNotificationSpec(
            sdkInt = DownloadNotifications.ANDROID_16_API_LEVEL,
            progress = 50,
            max = 100,
            indeterminate = false,
            privacySensitive = false,
            allowPauseAction = false,
        )
        assertFalse(disabledActionSpec.showPauseAction)

        assertTrue(VideoDownloadService.ACTION_PAUSE_ALL.isNotBlank())
        assertTrue(GalleryDownloadService.ACTION_PAUSE_ALL.isNotBlank())
        assertNotEquals(VideoDownloadService.ACTION_PAUSE_ALL, GalleryDownloadService.ACTION_PAUSE_ALL)
    }

    @Test
    fun `launcher disguise alone escalates notification privacy, disables ProgressStyle, and neutralizes brand color`() {
        assertFalse(
            DownloadNotifications.isEffectiveNotificationPrivacySensitive(
                privacySensitive = false,
                launcherDisguised = false,
            ),
        )
        assertTrue(
            DownloadNotifications.isEffectiveNotificationPrivacySensitive(
                privacySensitive = true,
                launcherDisguised = false,
            ),
        )
        assertTrue(
            DownloadNotifications.isEffectiveNotificationPrivacySensitive(
                privacySensitive = false,
                launcherDisguised = true,
            ),
        )
        assertTrue(
            DownloadNotifications.isEffectiveNotificationPrivacySensitive(
                privacySensitive = true,
                launcherDisguised = true,
            ),
        )

        val disguisedOnlyPrivacy = DownloadNotifications.isEffectiveNotificationPrivacySensitive(
            privacySensitive = false,
            launcherDisguised = true,
        )
        val progressSpec = DownloadNotifications.resolveProgressNotificationSpec(
            sdkInt = DownloadNotifications.ANDROID_16_API_LEVEL,
            progress = 60,
            max = 100,
            indeterminate = false,
            privacySensitive = disguisedOnlyPrivacy,
        )
        assertFalse(progressSpec.useProgressStyle)
        assertTrue(progressSpec.indeterminate)
        assertNull(progressSpec.accentColor)
        assertTrue(progressSpec.segments.isEmpty())

        val eventContent = DownloadNotifications.formatEventNotificationContent(
            isCompleted = true,
            isVideo = true,
            title = "Sensitive Episode",
            detail = "4K · 1.20 GB",
            privacySensitive = disguisedOnlyPrivacy,
        )
        assertFalse(eventContent.title.contains("Sensitive"))
        assertFalse(eventContent.body.contains("Sensitive"))
        assertFalse(eventContent.body.contains("4K"))
        assertNull(eventContent.accentColor)
        assertTrue(eventContent.visibilitySecret)

        assertNull(DownloadNotifications.resolveNotificationAccentColor(privacySensitive = disguisedOnlyPrivacy))
        assertFalse(DownloadNotifications.isLauncherDisguised(null))
    }
}
