package com.raven.app

import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Verifies that only the private shortcut entry class can launch a launcher shortcut route. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class LauncherShortcutTest {

    private fun intent(action: String = Intent.ACTION_VIEW, className: String = "com.raven.app.LauncherShortcutEntry", data: String) =
        Intent(action).apply {
            component = android.content.ComponentName("com.raven.app", className)
            this.data = Uri.parse(data)
        }

    @Test
    fun eachShortcutUriMapsToItsEnumEntry() {
        LauncherShortcut.entries.forEach { shortcut ->
            assertEquals(
                shortcut,
                LauncherShortcut.fromIntent(intent(data = shortcut.uri.toString())),
            )
            assertEquals("raven://shortcut/${shortcut.name.lowercase()}".replace("continue_latest", "latest"), shortcut.uri.toString())
        }
    }

    @Test
    fun foreignActionsComponentsAndUrisAreIgnored() {
        assertNull(LauncherShortcut.fromIntent(intent(action = Intent.ACTION_SEND, data = LauncherShortcut.SEARCH.uri.toString())))
        assertNull(LauncherShortcut.fromIntent(intent(className = "com.raven.app.MainActivity", data = LauncherShortcut.SEARCH.uri.toString())))
        assertNull(LauncherShortcut.fromIntent(intent(data = "raven://shortcut/unknown")))
        assertNull(LauncherShortcut.fromIntent(Intent(Intent.ACTION_VIEW)))
    }
}
