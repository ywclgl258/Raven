package com.raven.app.feature.settings

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SettingsSearchAndSecurityTest {

    private fun search(query: String, isDecoy: Boolean = false): List<SettingsSection> =
        filterSettingsSections(query, isDecoy, ApplicationProvider.getApplicationContext<Application>()::getString)

    @Test
    fun directoryAndSearchExposeEachGroupOnceWithPrivacyNearTheTop() {
        val directory = settingsDirectory.flatten()
        assertEquals(SettingsGroup.entries, directory)
        assertEquals(listOf(SettingsGroup.GENERAL, SettingsGroup.PRIVACY), directory.take(2))
        assertEquals(directory, search("").map { it.group }.distinct())
        assertEquals(SettingsSection.entries, search("   "))
        assertEquals(directory, search("", isDecoy = true).map { it.group }.distinct())
    }

    @Test
    fun searchFindsTheRelevantControlsWithoutUnrelatedSections() {
        val examples = mapOf(
            "PIN" to SettingsSection.LOCK,
            "模糊封面" to SettingsSection.BROWSING,
            "翻译标签" to SettingsSection.TAGS,
            "回看缓存" to SettingsSection.BUFFER,
            "flag_secure" to SettingsSection.BROWSING,
            " 隐私   无痕 " to SettingsSection.BROWSING,
            "WebDAV" to SettingsSection.SYNC,
            "备份" to SettingsSection.BACKUP,
            "局域网同步" to SettingsSection.SYNC,
            "线程" to SettingsSection.LOADING,
            "超分" to SettingsSection.UPSCALE,
            "视频 倍速" to SettingsSection.QUALITY,
            "清理缓存" to SettingsSection.CACHE,
            "订阅更新" to SettingsSection.SUBSCRIPTIONS,
            "反馈问题" to SettingsSection.SUPPORT,
            "DoH" to SettingsSection.NETWORK,
            "备用 CDN" to SettingsSection.NETWORK,
            "图源耗时" to SettingsSection.NETWORK,
            "异常退出" to SettingsSection.SUPPORT,
            "听书" to SettingsSection.NAVIGATION,
        )
        examples.forEach { (query, section) -> assertEquals(query, listOf(section), search(query)) }
        assertTrue(search("nonexistent_xyz_12345").isEmpty())
        assertEquals(SettingsSection.entries.filter { it.group == SettingsGroup.GENERAL }, search("通用与外观"))
        assertEquals(listOf(SettingsSection.BACKUP, SettingsSection.SYNC), search("备份 同步"))
    }

    @Test
    fun decoySearchDoesNotAdvertiseHiddenSettings() {
        assertFalse(SettingsSection.BACKUP in search("", isDecoy = true))
        listOf("备份", "WebDAV", "云同步", "私密空间", "访客", "decoy").forEach {
            assertTrue(it, search(it, isDecoy = true).isEmpty())
        }
        assertEquals(listOf(SettingsSection.SYNC), search("局域网", isDecoy = true))
    }

    @Test
    fun `applySecureFlagSafely adds and clears flag when absent and preserves existing global flag`() {
        val secureBit = 0x00002000

        var windowFlags = 0
        val restoreWhenAbsent = applySecureFlagSafely(
            currentFlags = windowFlags,
            addFlag = { windowFlags = windowFlags or it },
            clearFlag = { windowFlags = windowFlags and it.inv() },
            secureFlagBit = secureBit,
        )
        assertTrue((windowFlags and secureBit) != 0)
        restoreWhenAbsent()
        assertFalse((windowFlags and secureBit) != 0)

        var globalSecureFlags = secureBit
        var cleared = false
        val restoreWhenPresent = applySecureFlagSafely(
            currentFlags = globalSecureFlags,
            addFlag = { globalSecureFlags = globalSecureFlags or it },
            clearFlag = {
                cleared = true
                globalSecureFlags = globalSecureFlags and it.inv()
            },
            secureFlagBit = secureBit,
        )
        assertTrue((globalSecureFlags and secureBit) != 0)
        restoreWhenPresent()
        assertFalse(cleared)
        assertTrue((globalSecureFlags and secureBit) != 0)
    }

    @Test
    fun `synonym search dynamic site index and category status summary respect decoy safety`() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        assertTrue(SettingsSection.THEME in filterSettingsSections("夜间", isDecoy = false, ctx::getString))
        assertTrue(SettingsSection.LOCK in filterSettingsSections("指纹", isDecoy = false, ctx::getString))

        val siteMatched = filterSettingsSections(
            query = "everia",
            isDecoy = false,
            text = ctx::getString,
            extraKeywordsBySection = mapOf(SettingsSection.ACCOUNTS to "everia nhentai"),
        )
        assertEquals(listOf(SettingsSection.ACCOUNTS), siteMatched)

        val hiddenState = SettingsUiState(hasAppPin = true, isDecoySession = true)
        assertEquals(null, SettingsGroup.PRIVACY.statusValue(hiddenState))
        val ownerState = SettingsUiState(hasAppPin = true, isDecoySession = false)
        assertEquals("已加锁", SettingsGroup.PRIVACY.statusValue(ownerState))
    }
}
