package dev.pyrlyn.diffhive

import kotlin.test.*

class ReviewNavigationTest {
    @Test fun boardLanesUseOnlyActualEvidenceAndFilteredQueue() {
        val seed = demoWorkspace()
        val unknown = seed.items.first().copy(key = seed.items.first().key.copy(number = 99), checks = CheckState.UNKNOWN)
        val state = seed.copy(items = seed.items + unknown)
        assertEquals(listOf(CheckLane.FAILING, CheckLane.PENDING, CheckLane.UNKNOWN, CheckLane.PASSING),
            state.boardLanes.map { it.lane })
        assertEquals(listOf(18, 45, 99, 42), state.boardLanes.flatMap { lane -> lane.items.map { it.key.number } })
        assertEquals(state.visible.map { it.key }.toSet(), state.boardLanes.flatMap { lane -> lane.items.map { it.key } }.toSet())
        val passing = state.changeFilter(InboxFilter.PASSING)
        assertEquals(listOf(42), passing.boardLanes.flatMap { lane -> lane.items.map { it.key.number } })
        assertTrue(passing.boardLanes.single { it.lane == CheckLane.UNKNOWN }.items.isEmpty())
    }

    @Test fun collapsingBoardPreservesAllReviewState() {
        val state = demoWorkspace().selectFile(1).toggleViewed().changeFilter(InboxFilter.PASSING)
        val collapsed = state.toggleBoard()
        assertFalse(collapsed.boardVisible)
        assertEquals(state.active?.key, collapsed.active?.key)
        assertEquals(state.activeFile, collapsed.activeFile)
        assertEquals(state.filter, collapsed.filter)
        assertEquals(state.viewed, collapsed.viewed)
        assertEquals(state.boardLanes, collapsed.boardLanes)
        assertEquals(state, collapsed.toggleBoard())
    }

    @Test fun layoutPreferenceRoundTripAndSafeFallback() {
        for (mode in ReviewViewMode.entries) {
            val stored = ReviewViewPreferencesCodec.encode(ReviewViewPreferences(mode))
            assertEquals(ReviewViewPreferences(mode), ReviewViewPreferencesCodec.decode(stored))
        }
        for (bad in listOf(null, "", "v2:reader-only", "v1:typo", "reader-only", "v1:reader-only:extra")) {
            assertEquals(ReviewViewPreferences(), ReviewViewPreferencesCodec.decode(bad))
        }
        val old = demoWorkspace().toggleBoard()
        val recreated = demoWorkspace().restoreViewPreferences(
            ReviewViewPreferencesCodec.decode(ReviewViewPreferencesCodec.encode(old.viewPreferences)),
        )
        assertFalse(recreated.boardVisible)
        assertEquals(old.active?.key, recreated.active?.key)
    }

    @Test fun readerNavigationDoesNotWrapOrImplicitlyMarkViewed() {
        val start = demoWorkspace()
        assertEquals(start, start.moveReader(ReaderMove.PREVIOUS_FILE))
        val last = start.moveReader(ReaderMove.NEXT_FILE)
        assertEquals("test/WorkspaceTest.kt", last.activeFile?.path)
        assertEquals(last, last.moveReader(ReaderMove.NEXT_FILE))
        assertFalse(last.isViewed)
        val marked = last.toggleViewed().toggleBoard()
        val review2 = marked.moveReader(ReaderMove.NEXT_REVIEW)
        assertEquals(18, review2.active?.key?.number)
        assertEquals(0, review2.fileIndex)
        assertFalse(review2.boardVisible)
        assertFalse(review2.isViewed)
        val restored = review2.moveReader(ReaderMove.PREVIOUS_REVIEW).moveReader(ReaderMove.NEXT_FILE)
        assertTrue(restored.isViewed)
        assertEquals(marked.viewed, restored.viewed)
    }

    @Test fun emptyReaderAndFilteredNavigationAreStable() {
        val empty = Workspace(emptyList())
        for (move in ReaderMove.entries) assertEquals(empty, empty.moveReader(move))
        val filtered = demoWorkspace().changeFilter(InboxFilter.ATTENTION).toggleBoard()
        val last = filtered.moveReader(ReaderMove.NEXT_REVIEW)
        assertEquals(45, last.active?.key?.number)
        assertEquals(last, last.moveReader(ReaderMove.NEXT_REVIEW))
        assertEquals(InboxFilter.ATTENTION, last.filter)
        assertFalse(last.boardVisible)
    }

    @Test fun searchAndBoardUseTheSameQueue() {
        val state = demoWorkspace().selectFile(1).toggleBoard()
        val found = state.changeQuery(" FERN ")
        assertEquals(listOf(18), found.visible.map { it.key.number })
        assertEquals(18, found.active?.key?.number)
        assertEquals(0, found.fileIndex)
        assertFalse(found.boardVisible)
        assertEquals(listOf(18), found.boardLanes.flatMap { it.items }.map { it.key.number })
        assertNull(found.changeQuery("missing fixture").active)
    }

    @Test fun readerTabSelectionPreservesQueueAndFile() {
        val state = demoWorkspace().selectFile(1).toggleBoard().toggleViewed()
        for (tab in ReaderTab.entries) {
            val changed = state.changeReaderTab(tab)
            assertEquals(tab, changed.readerTab)
            assertEquals(state.activeFile, changed.activeFile)
            assertEquals(state.active, changed.active)
            assertEquals(state.viewed, changed.viewed)
            assertFalse(changed.boardVisible)
        }
    }

    @Test fun emptyFileListNavigationIsStable() {
        val first = demoWorkspace().items.first().copy(files = emptyList())
        val state = Workspace(listOf(first))
        assertNull(state.activeFile)
        assertEquals(state, state.moveReader(ReaderMove.NEXT_FILE))
        assertEquals(state, state.moveReader(ReaderMove.PREVIOUS_FILE))
        assertEquals(state, state.toggleViewed())
    }
}
