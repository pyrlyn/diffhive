package dev.pyrlyn.diffhive

import kotlin.test.*

class WorkspaceTest {
    @Test fun initialSelectionAndBoundaries() {
        val state = demoWorkspace()
        assertEquals(42, state.active?.key?.number)
        assertEquals(state, state.step(Direction.PREVIOUS))
        val end = state.step(Direction.NEXT).step(Direction.NEXT)
        assertEquals(45, end.active?.key?.number)
        assertEquals(end, end.step(Direction.NEXT))
    }
    @Test fun filterAndSelectionAreCoherent() {
        val passing = demoWorkspace().changeFilter(InboxFilter.PASSING)
        assertEquals(listOf(42), passing.visible.map { it.key.number })
        val attention = passing.changeFilter(InboxFilter.ATTENTION)
        assertEquals(18, attention.active?.key?.number)
        assertEquals(listOf(18, 45), attention.visible.map { it.key.number })
    }
    @Test fun fileSelectionResetsOnNewReview() {
        val state = demoWorkspace().selectFile(1)
        assertEquals("test/WorkspaceTest.kt", state.activeFile?.path)
        assertEquals(state, state.selectFile(-1))
        assertEquals(0, state.step(Direction.NEXT).fileIndex)
    }
    @Test fun viewedIsRevisionAndAccountScoped() {
        val state = demoWorkspace().toggleViewed()
        assertTrue(state.isViewed)
        assertFalse(state.selectFile(1).isViewed)
        val item = state.active!!
        assertFalse(state.copy(items = listOf(item.copy(revision = "new-revision"))).isViewed)
        val otherAccount = item.copy(key = item.key.copy(account = "other"))
        assertFalse(state.copy(items = listOf(otherAccount), selected = otherAccount.key).isViewed)
        assertFalse(state.toggleViewed().isViewed)
    }
    @Test fun emptyListAndEmptyFilter() {
        val empty = Workspace(emptyList())
        assertNull(empty.active)
        assertEquals(empty, empty.step(Direction.NEXT))
        assertEquals(empty, empty.toggleViewed())
        val state = Workspace(listOf(demoWorkspace().items.first())).changeFilter(InboxFilter.ATTENTION)
        assertNull(state.active)
        assertNull(state.activeFile)
    }
    @Test fun unknownKeyCannotBecomeSelection() {
        val state = demoWorkspace()
        assertEquals(state, state.select(state.items.first().key.copy(number = 999)))
    }
}
