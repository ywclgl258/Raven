package com.raven.app.feature.reader

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StripChapterPullTest {
    @Test
    fun `only a released upward drag beyond the chapter boundary advances`() {
        var atBottom = false
        var advances = 0
        val connection = StripChapterPullConnection(72f, { atBottom }) { advances++ }
        val drag = DragInteraction.Start()
        connection.onDragInteraction(drag)
        connection.onPostScroll(Offset.Zero, Offset(0f, -80f), NestedScrollSource.UserInput)
        assertNull(connection.hint.value)
        atBottom = true
        connection.onPostScroll(Offset.Zero, Offset(0f, -80f), NestedScrollSource.SideEffect)
        assertNull(connection.hint.value)
        connection.onPostScroll(Offset.Zero, Offset(0f, -35f), NestedScrollSource.UserInput)
        assertEquals(StripChapterPullHint.CONTINUE, connection.hint.value)
        connection.onPostScroll(Offset.Zero, Offset(0f, -38f), NestedScrollSource.UserInput)
        assertEquals(StripChapterPullHint.RELEASE, connection.hint.value)
        assertEquals(0, advances)
        connection.onDragInteraction(DragInteraction.Stop(drag))
        connection.onDragInteraction(DragInteraction.Stop(drag))
        assertEquals(1, advances)
        assertNull(connection.hint.value)
    }

    @Test
    fun `a reversed or cancelled drag never advances`() {
        var advances = 0
        val connection = StripChapterPullConnection(72f, { true }) { advances++ }
        val firstDrag = DragInteraction.Start()
        connection.onDragInteraction(firstDrag)
        connection.onPostScroll(Offset.Zero, Offset(0f, -80f), NestedScrollSource.UserInput)
        connection.onPreScroll(Offset(0f, 5f), NestedScrollSource.UserInput)
        connection.onDragInteraction(DragInteraction.Stop(firstDrag))
        val secondDrag = DragInteraction.Start()
        connection.onDragInteraction(secondDrag)
        connection.onPostScroll(Offset.Zero, Offset(0f, -80f), NestedScrollSource.UserInput)
        connection.onDragInteraction(DragInteraction.Cancel(secondDrag))
        assertEquals(0, advances)
        assertNull(connection.hint.value)
    }
}
