package com.raven.app.core.designsystem

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import com.raven.app.core.designsystem.component.SyncedTextFieldBridge
import org.junit.Assert.assertEquals
import org.junit.Test

class SyncedTextFieldBridgeTest {

    @Test
    fun `initial state text does not emit redundant onValueChange`() {
        val bridge = SyncedTextFieldBridge("secret-123")
        val dispatched = mutableListOf<String>()

        bridge.onStateTextChanged("secret-123") { dispatched += it }

        assertEquals(emptyList<String>(), dispatched)
    }

    @Test
    fun `programmatic reset does not echo back into onValueChange`() {
        val bridge = SyncedTextFieldBridge("")
        val dispatched = mutableListOf<String>()

        bridge.state.setTextAndPlaceCursorAtEnd("test-backup-123")
        bridge.onStateTextChanged(bridge.state.text.toString()) { dispatched += it }
        bridge.syncExternalValue("test-backup-123")
        // Simulate BackupExportController clearing passwords after export completion.
        bridge.syncExternalValue("")
        bridge.onStateTextChanged(bridge.state.text.toString()) { dispatched += it }

        assertEquals("", bridge.state.text.toString())
        assertEquals(listOf("test-backup-123"), dispatched)
    }

    @Test
    fun `lagged external echo does not overwrite newer user text`() {
        val bridge = SyncedTextFieldBridge("")
        val dispatched = mutableListOf<String>()

        bridge.state.setTextAndPlaceCursorAtEnd("a")
        bridge.onStateTextChanged(bridge.state.text.toString()) { dispatched += it }
        bridge.state.setTextAndPlaceCursorAtEnd("ab")
        bridge.onStateTextChanged(bridge.state.text.toString()) { dispatched += it }
        // Lagged echo for "a" arrives while user already typed "ab".
        bridge.syncExternalValue("a")

        assertEquals("ab", bridge.state.text.toString())
        bridge.syncExternalValue("ab")
        assertEquals(listOf("a", "ab"), dispatched)
    }
}
