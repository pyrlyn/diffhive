package dev.pyrlyn.diffhive

import kotlin.test.*

class MergeReadinessTest {
    private val key = ReviewKey("github.com", "octo", "example", "atlas", 7)

    private fun checks(vararg states: CheckState, revision: String = "r7", complete: Boolean = true) =
        CheckEvidence(revision, states.mapIndexed { index, state -> CheckResult("$index", state, "") }, complete)

    private val ready = MergeEvidence(
        key, "r7", "Change 7", "main", open = true, merged = false, draft = false, conflicts = false,
        policy = MergePolicy.ALLOWED, methods = setOf(MergeMethod.SQUASH), checks = checks(CheckState.PASSING),
    )

    @Test fun oneCheckThatIsNotGreenDecides() {
        assertEquals(CheckState.UNKNOWN, checks().state)
        assertEquals(CheckState.PASSING, checks(CheckState.PASSING, CheckState.UNKNOWN).state, "a skipped one does not count")
        assertEquals(CheckState.UNKNOWN, checks(CheckState.UNKNOWN).state)
        assertEquals(CheckState.PENDING, checks(CheckState.PASSING, CheckState.PENDING).state)
        assertEquals(CheckState.FAILING, checks(CheckState.PENDING, CheckState.PASSING, CheckState.FAILING).state)
        assertEquals(CheckState.UNKNOWN, checks(CheckState.PASSING, complete = false).state)
    }

    @Test fun eachBlockerStopsTheMerge() {
        assertEquals(emptySet(), ready.blockers("r7"))
        val cases = mapOf(
            ready.copy(merged = true, open = false) to MergeBlocker.MERGED,
            ready.copy(open = false) to MergeBlocker.CLOSED,
            ready.copy(draft = true) to MergeBlocker.DRAFT,
            ready.copy(checks = checks(CheckState.PASSING, revision = "r6")) to MergeBlocker.NEW_COMMITS,
            ready.copy(conflicts = true) to MergeBlocker.CONFLICTS,
            ready.copy(conflicts = null) to MergeBlocker.UNKNOWN,
            ready.copy(policy = MergePolicy.BLOCKED) to MergeBlocker.POLICY,
            ready.copy(policy = MergePolicy.BEHIND) to MergeBlocker.BEHIND,
            ready.copy(policy = MergePolicy.UNKNOWN) to MergeBlocker.UNKNOWN,
            ready.copy(checks = checks(CheckState.FAILING)) to MergeBlocker.CHECKS_FAILING,
            ready.copy(checks = checks(CheckState.PENDING)) to MergeBlocker.CHECKS_PENDING,
            ready.copy(checks = checks(CheckState.PASSING, complete = false)) to MergeBlocker.UNKNOWN,
            ready.copy(methods = emptySet()) to MergeBlocker.METHOD,
        )
        for ((evidence, blocker) in cases) {
            assertEquals(setOf(blocker), evidence.blockers("r7"))
            assertNull(evidence.prepare("r7", MergeMethod.SQUASH), "$blocker")
        }
        assertEquals(setOf(MergeBlocker.NEW_COMMITS), ready.blockers("r6"))
    }

    @Test fun aPreviewIsForOneRevisionAndOneAllowedMethod() {
        assertNull(ready.prepare("r7", MergeMethod.MERGE))
        assertNull(ready.prepare("r6", MergeMethod.SQUASH))
        val preview = assertNotNull(ready.prepare("r7", MergeMethod.SQUASH))
        assertFalse(preview.unproven)
        val confirmed = preview.confirm()
        assertEquals(Triple(key, "r7", MergeMethod.SQUASH), Triple(confirmed.key, confirmed.revision, confirmed.method))
        assertTrue(ready.copy(checks = checks()).prepare("r7", MergeMethod.SQUASH)!!.unproven, "no checks: say so")
    }

    @Test fun checksReachTheBoardOnlyForTheirRevision() {
        val state = demoWorkspace()
        val item = state.items.last()
        fun seen(revision: String) =
            state.checked(item.key, checks(CheckState.PASSING, revision = revision)).items.last().checks
        assertEquals(CheckState.PASSING, seen(item.revision))
        assertEquals(CheckState.PENDING, seen("other"))
        val filtered = state.changeFilter(InboxFilter.PASSING)
        val failed = filtered.checked(filtered.selected!!, checks(CheckState.FAILING, revision = filtered.active!!.revision))
        assertNull(failed.selected, "a review that left the filter is not selected any more")
    }
}
