package dev.pyrlyn.diffhive

import kotlin.test.*

class SpokenLabelsTest {
    private val symbols = "✓◷×–−◉○⌕·"

    @Test fun aDiffRowSaysItsKindInWords() {
        val lines = demoWorkspace().activeFile!!.lines
        assertEquals("Row 1, unchanged: fun refresh(items: List<Item>) {", spokenDiffLine(1, lines[0]))
        assertEquals("Row 2, removed: selected = items.firstOrNull()", spokenDiffLine(2, lines[1]))
        assertEquals("Row 4, added: ?: items.firstOrNull()", spokenDiffLine(4, lines[3]))
        assertEquals("Row 9, added: blank", spokenDiffLine(9, DiffLine(DiffKind.ADDED, "   ")))
    }

    @Test fun aCardSaysItsChecksWithoutItsLane() {
        assertEquals(
            listOf(
                "#42 Keep workspace selection stable after refresh, atlas, CI passed",
                "#18 Simplify build status loading, fern, CI failed",
                "#45 Clarify setup documentation, atlas, CI pending",
            ),
            demoWorkspace().items.map(::spokenReview),
        )
    }

    @Test fun aFileSaysWhetherItWasViewed() {
        val state = demoWorkspace().toggleViewed()
        assertEquals(
            listOf("src/Workspace.kt, viewed", "test/WorkspaceTest.kt, not viewed"),
            state.active!!.files.map { spokenFile(it.path, state.isViewed(it)) },
        )
        // The same path in another review stays unmarked.
        assertTrue(state.step(Direction.NEXT).let { next -> next.active!!.files.none(next::isViewed) })
    }

    @Test fun theViewedButtonNamesItsFileAndKeepsItsVisibleWords() {
        assertEquals("Mark viewed, src/A.kt", spokenViewedAction("src/A.kt", viewed = false))
        assertEquals("Viewed, src/A.kt", spokenViewedAction("src/A.kt", viewed = true))
    }

    @Test fun everyCheckStateHasItsOwnWords() {
        assertEquals(CheckState.entries.size, CheckState.entries.map(::checkLabel).toSet().size)
    }

    @Test fun noNameOfTheFixtureHasADrawnSymbol() {
        val items = demoWorkspace().items
        val names = items.map(::spokenReview) + CheckState.entries.map(::checkLabel) +
            items.flatMap { it.files }.flatMap { file ->
                listOf(true, false).flatMap { listOf(spokenFile(file.path, it), spokenViewedAction(file.path, it)) } +
                    file.lines.mapIndexed { index, line -> spokenDiffLine(index + 1, line) }
            }
        assertEquals(emptyList(), names.filter { name -> name.any { it in symbols } })
    }
}
