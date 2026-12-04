package com.raven.app.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSearchAndSecurityTest {

    @Test
    fun `privacy group is promoted into top two settings categories`() {
        val privacyIndex = SettingsGroup.entries.indexOf(SettingsGroup.PRIVACY)
        assertTrue("Expected PRIVACY in top 2, got index $privacyIndex", privacyIndex in 0..1)
        assertEquals(SettingsGroup.GENERAL, SettingsGroup.entries[0])
        assertEquals(SettingsGroup.PRIVACY, SettingsGroup.entries[1])
    }

    @Test
    fun `filterSettingsGroups matches group titles, keywords, multi-token queries, and returns empty for misses`() {
        assertEquals(SettingsGroup.entries.toSet(), filterSettingsGroups(""))
        assertEquals(SettingsGroup.entries.toSet(), filterSettingsGroups("   "))

        val pinMatches = filterSettingsGroups("PIN")
        assertEquals(setOf(SettingsGroup.PRIVACY), pinMatches)

        val flagSecureMatches = filterSettingsGroups("flag_secure")
        assertEquals(setOf(SettingsGroup.PRIVACY), flagSecureMatches)

        val webDavMatches = filterSettingsGroups("WebDAV")
        assertEquals(setOf(SettingsGroup.SYNC), webDavMatches)

        val multiToken = filterSettingsGroups("隐私 无痕")
        assertEquals(setOf(SettingsGroup.PRIVACY), multiToken)

        val threadMatches = filterSettingsGroups("线程")
        assertEquals(setOf(SettingsGroup.READING), threadMatches)

        assertTrue(filterSettingsGroups("nonexistent_xyz_12345").isEmpty())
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
}
