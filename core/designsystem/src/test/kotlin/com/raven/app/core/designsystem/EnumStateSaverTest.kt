package com.raven.app.core.designsystem

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.SaverScope
import com.raven.app.core.designsystem.state.enumListStateSaver
import com.raven.app.core.designsystem.state.enumStateSaver
import com.raven.app.core.designsystem.state.nullableEnumStateSaver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class EnumStateSaverTest {
    private enum class Mode(val key: String) { LIST("list"), GRID("grid") }

    private val scope = SaverScope { it is String || it is ArrayList<*> }

    @Test
    fun `saves the stable key and restores legacy enum state when available`() {
        val saver = enumStateSaver(Mode.entries, Mode::key)
        val saved = with(saver) { scope.save(mutableStateOf(Mode.GRID)) }

        assertEquals("grid", saved)
        assertEquals(Mode.GRID, saver.restore(checkNotNull(saved))?.value)
        assertEquals(Mode.GRID, saver.restore(mutableStateOf(Mode.GRID))?.value)
        assertNull(saver.restore("removed"))
    }

    @Test
    fun `explicit null is restored as a cleared selection`() {
        val saver = nullableEnumStateSaver(Mode.entries)
        val saved = with(saver) { scope.save(mutableStateOf(null)) }
        val restored = saver.restore(checkNotNull(saved))

        assertEquals("", saved)
        assertNotNull(restored)
        assertNull(restored?.value)
    }

    @Test
    fun `enum list stores strings in order and skips removed keys`() {
        val saver = enumListStateSaver(Mode.entries)
        val selection = listOf(Mode.GRID, Mode.LIST)
        val saved = with(saver) { scope.save(mutableStateOf(selection)) }

        assertEquals(listOf("GRID", "LIST"), saved)
        assertEquals(selection, saver.restore(listOf("GRID", "removed", "LIST"))?.value)
    }
}
