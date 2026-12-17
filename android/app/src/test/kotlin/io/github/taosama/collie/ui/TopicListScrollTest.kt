package io.github.taosama.collie.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class TopicListScrollTest {
    @Test fun partialSheetCanStillExpandAndCollapse() = runBlocking {
        val scroll = TopicListScroll { false }
        for (dy in listOf(350f, -350f)) {
            val drag = Offset(3f, dy)
            assertEquals(Offset.Zero, scroll.onPreScroll(drag, NestedScrollSource.UserInput))
            assertEquals(Offset.Zero, scroll.onPostScroll(Offset.Zero, drag, NestedScrollSource.UserInput))
            assertEquals(Velocity.Zero, scroll.onPostFling(Velocity.Zero, Velocity(3f, dy)))
        }
    }

    @Test fun expandedListGetsFirstChanceAndOnlyDownwardRemainderIsConsumed() = runBlocking {
        var expanded = true
        val scroll = TopicListScroll { expanded }
        val down = Offset(5f, 120f)
        val remaining = Offset(5f, 18f)
        val source = NestedScrollSource.UserInput
        assertEquals(Offset.Zero, scroll.onPreScroll(down, source))
        assertEquals(Offset.Zero, scroll.onPostScroll(down, Offset.Zero, source))
        assertEquals(Offset(0f, 18f), scroll.onPostScroll(down, remaining, source))
        assertEquals(Offset.Zero, scroll.onPostScroll(Offset.Zero, -down, source))
        assertEquals(Velocity.Zero, scroll.onPreFling(Velocity(2f, 800f)))
        assertEquals(Velocity(0f, 450f), scroll.onPostFling(Velocity(0f, 350f), Velocity(2f, 450f)))
        assertEquals(Velocity.Zero, scroll.onPostFling(Velocity.Zero, Velocity(2f, -800f)))
        expanded = false
        assertEquals(Offset.Zero, scroll.onPostScroll(down, remaining, source))
    }
}
