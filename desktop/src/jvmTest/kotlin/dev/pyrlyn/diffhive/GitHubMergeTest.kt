package dev.pyrlyn.diffhive

import kotlin.test.*
import kotlinx.coroutines.runBlocking

class GitHubMergeTest {
    private val github = FakeGitHub()
    private val key = ReviewKey("github.com", "octo", "example", "atlas", 7)
    private val merge = GitHubMerge(github.api { 1_000 })

    init {
        github.checkRuns += run("build", "completed", "success")
    }

    @AfterTest fun stop() = github.close()

    private fun run(name: String, status: String, conclusion: String? = null) =
        """{"name":"$name","status":"$status","conclusion":${conclusion?.let { "\"$it\"" }}}"""

    private fun evidence() = assertIs<GitHubApi.Read.Found<MergeEvidence>>(runBlocking { merge.evidence(key) }).value
    private fun confirmed(method: MergeMethod = MergeMethod.SQUASH) =
        assertNotNull(evidence().prepare("r7", method)).confirm()
    private fun merge(confirmed: ConfirmedMerge) = runBlocking { merge.merge(confirmed) }

    @Test fun theEvidenceIsReadFromTheHost() {
        assertEquals(
            MergeEvidence(
                key, "r7", "Change 7", "main", open = true, merged = false, draft = false, conflicts = false,
                policy = MergePolicy.ALLOWED, methods = setOf(MergeMethod.MERGE, MergeMethod.SQUASH),
                checks = CheckEvidence("r7", listOf(CheckResult("build", CheckState.PASSING, "success"))),
            ),
            evidence(),
        )
        assertEquals(emptyList(), github.writes)
    }

    @Test fun checksComeFromAllPagesAndBothKinds() {
        github.checkRuns.clear()
        github.checkRuns += listOf(
            run("a", "completed", "success"), run("b", "completed", "skipped"), run("c", "in_progress"),
            run("d", "completed", "cancelled"), run("e", "completed", "brand_new"),
        )
        github.statuses += """{"context":"old","state":"error"}"""
        val checks = evidence().checks
        assertEquals(
            listOf(
                "a" to CheckState.PASSING, "b" to CheckState.UNKNOWN, "c" to CheckState.PENDING, "d" to CheckState.FAILING,
                "e" to CheckState.UNKNOWN, "old" to CheckState.FAILING,
            ),
            checks.results.map { it.name to it.state },
        )
        assertTrue(checks.complete)
    }

    @Test fun everyStateOfTheHostHasOneMeaning() {
        val meanings = mapOf(
            "clean" to null, "unstable" to null, "has_hooks" to null, "blocked" to MergeBlocker.POLICY,
            "behind" to MergeBlocker.BEHIND, "unknown" to MergeBlocker.UNKNOWN, "brand_new" to MergeBlocker.UNKNOWN,
        )
        for ((state, blocker) in meanings) {
            github.mergeState = state
            assertEquals(setOfNotNull(blocker), evidence().blockers("r7"), state)
        }
        github.mergeState = "dirty"
        github.mergeable = false
        assertContains(evidence().blockers("r7"), MergeBlocker.CONFLICTS)
        github.mergeable = null
        github.mergeState = "unknown"
        assertEquals(setOf(MergeBlocker.UNKNOWN), evidence().blockers("r7"))
    }

    @Test fun aConfirmedMergeNamesTheExactRevisionAndIsReadBack() {
        assertEquals(MergeResult.Merged("m1"), merge(confirmed()))
        assertEquals(listOf("PUT /repos/example/atlas/pulls/7/merge"), github.writes)
        assertEquals(listOf("r7", "squash"), listOf("sha", "merge_method").map { github.written!!.text(it) })
        assertEquals(setOf(MergeBlocker.MERGED), evidence().blockers("r7"))
    }

    @Test fun whatChangedAfterTheConfirmationStopsIt() {
        val confirmed = confirmed()
        fun blocked(change: () -> Unit, undo: () -> Unit) = change().let { merge(confirmed) }.also { undo() }
        assertEquals(
            MergeResult.Blocked(setOf(MergeBlocker.NEW_COMMITS)), blocked({ github.head = "r8" }, { github.head = "r7" }),
        )
        assertEquals(
            MergeResult.Blocked(setOf(MergeBlocker.POLICY)), blocked({ github.mergeState = "blocked" }, { github.mergeState = "clean" }),
        )
        assertEquals(
            MergeResult.Blocked(setOf(MergeBlocker.CHECKS_FAILING)),
            blocked({ github.statuses += """{"context":"late","state":"failure"}""" }, { github.statuses.clear() }),
        )
        github.login = "someone-else"
        assertEquals(MergeResult.NotMerged(InboxFailure.WrongAccount("octo", "someone-else")), merge(confirmed))
        assertEquals(emptyList(), github.writes)
        assertFalse(github.merged)
    }

    @Test fun aCommitInTheLastMomentIsNotMerged() {
        val confirmed = confirmed()
        github.onWrite = { github.head = "r8" }
        assertEquals(MergeResult.NotMerged(InboxFailure.InvalidResponse("HTTP 409")), merge(confirmed))
        assertFalse(github.merged)
    }

    @Test fun onlyThePullRequestSaysThatItIsMerged() {
        for (fault in listOf(Fault.LOST_AFTER, Fault.ERROR_AFTER, Fault.GARBAGE_AFTER)) {
            github.merged = false
            val confirmed = confirmed()
            github.fault = fault
            assertEquals(MergeResult.Merged("m1"), merge(confirmed), "$fault")
        }
        github.merged = false
        github.fault = Fault.NONE
        val confirmed = confirmed()
        for (fault in listOf(Fault.LOST_BEFORE, Fault.CLAIMED)) {
            github.fault = fault
            assertEquals(MergeResult.Uncertain, merge(confirmed), "$fault")
        }
        github.fault = Fault.NONE
        assertEquals(MergeResult.Merged("m1"), merge(confirmed), "asking again is safe")
        github.merged = false
        github.fault = Fault.REFUSED
        assertEquals(MergeResult.NotMerged(InboxFailure.InvalidResponse("HTTP 422")), merge(confirmed))
    }

    @Test fun aMergeBySomebodyElseIsNotTakenForOurs() {
        val confirmed = confirmed()
        github.onWrite = {
            github.head = "r8"
            github.merged = true
        }
        assertEquals(MergeResult.MergedOther("r8"), merge(confirmed))
    }
}
