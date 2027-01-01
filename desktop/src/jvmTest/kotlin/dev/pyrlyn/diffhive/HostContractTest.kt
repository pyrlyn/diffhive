package dev.pyrlyn.diffhive

import kotlin.test.*
import kotlinx.coroutines.runBlocking

/**
 * What every host adapter has to do, whatever its host is like. A new adapter gets a subclass, and passes before the
 * window may use it. The tests follow [HostConnection.capabilities]: what is claimed must work, the rest must be refused.
 */
abstract class HostContractTest : StoreFixture() {
    /** One open review, `atlas` 7 at revision `r7`, written by somebody else. Nobody has reviewed it. */
    protected abstract val connection: HostConnection
    protected abstract val atlasHere: RepositoryRef

    /** How many requests changed something, or tried to. */
    protected abstract val writes: Int

    protected abstract fun push(revision: String)
    protected abstract fun signInAs(login: String)

    protected val can get() = connection.capabilities
    private val reviewKey get() = ReviewKey(connection.host, connection.account, atlasHere.owner, atlasHere.name, 7)

    /** A draft needs the review in the store. */
    private fun read() = runBlocking { connection.load(listOf(atlasHere)) }.also {
        WorkspaceStore(open(), { clock }).save(assertIs<InboxResult.Loaded>(it))
    }

    private fun review(verdict: Verdict, vararg lines: Int): SubmissionPreview {
        val drafts = lines.map { Draft(reviewKey, "r7", "Line $it", LineAnchor(reviewKey, "r7", "a.kt", DiffSide.NEW, it)) }
        return assertIs<Prepared.Ready>(prepareReview(reviewKey, "r7", verdict, drafts + Draft(reviewKey, "r7", "Text"))).preview
    }

    private fun send(preview: SubmissionPreview) = runBlocking { connection.send(preview.confirm()) }

    @Test fun theInboxAnswersOnceForEveryRepositoryInOrder() {
        val unknown = RepositoryRef("example", "nowhere")
        val asked = listOf(unknown, atlasHere, unknown)
        val result = assertIs<InboxResult.Loaded>(runBlocking { connection.load(asked) })
        assertEquals(connection.host to connection.account, result.host to result.account)
        assertEquals(listOf(unknown, atlasHere), result.repositories.map { it.repository })
        assertEquals(InboxFailure.NotFound, assertIs<RepositoryInbox.Failed>(result.repositories[0]).failure)
        val item = assertIs<RepositoryInbox.Loaded>(result.repositories[1]).items.single()
        assertEquals(reviewKey, item.key)
        assertEquals("r7", item.revision)
        assertEquals(0, writes)
    }

    @Test fun nestedGroupsAreReadOrRefused() {
        val nested = RepositoryRef("example/team", "app")
        val answer = assertIs<InboxResult.Loaded>(runBlocking { connection.load(listOf(nested)) }).repositories.single()
        val expected = if (can.nestedOwners) InboxFailure.NotFound else InboxFailure.Unsupported
        assertEquals(nested, answer.repository)
        assertEquals(expected, assertIs<RepositoryInbox.Failed>(answer).failure)
    }

    @Test fun everyClaimedVerdictArrivesOnceAndNoOtherIsSent() {
        read()
        var sent = 0
        for (verdict in Verdict.entries) {
            val preview = review(verdict)
            assertEquals(verdict in can.verdicts, connection.takes(preview), "$verdict")
            when (val result = send(preview)) {
                is SendResult.Sent -> sent++
                else -> assertEquals(SendResult.NotSent(InboxFailure.Unsupported), result, "$verdict")
            }
            assertEquals(sent, writes, "$verdict")
        }
        assertEquals(can.verdicts.size, sent)
    }

    @Test fun lineCommentsAndRepliesAreSentOnlyWhenTheyAreClaimed() {
        read()
        val lines = review(Verdict.COMMENT, 1, 2)
        assertEquals(can.lineComments, connection.takes(lines))
        assertEquals(can.lineComments, send(lines) is SendResult.Sent)
        val before = writes
        val reply = assertIs<Prepared.Ready>(prepareReply(Draft(reviewKey, "r7", "Answer", replyTo = 1))).preview
        assertEquals(can.replies, connection.takes(reply))
        assertEquals(can.replies, send(reply) is SendResult.Sent)
        assertEquals(before + if (can.replies) 1 else 0, writes)
    }

    @Test fun newCommitsStopAReview() {
        val verdict = can.verdicts.firstOrNull() ?: return
        read()
        val seen = review(verdict)
        push("r8")
        assertEquals(SendResult.Stale("r8"), send(seen))
        assertEquals(0, writes)
    }

    @Test fun anotherAccountGetsNothingAndSendsNothing() {
        read()
        signInAs("intruder")
        val changed = InboxFailure.WrongAccount(connection.account, "intruder")
        assertEquals(InboxResult.Failed(changed), runBlocking { connection.load(listOf(atlasHere)) })
        for (verdict in can.verdicts) assertEquals(SendResult.NotSent(changed), send(review(verdict)))
        if (can.comments) assertEquals(HostRead.Failed(changed), runBlocking { connection.comments(reviewKey) })
        if (can.mergeEvidence) assertEquals(HostRead.Failed(changed), runBlocking { connection.evidence(reviewKey) })
        assertEquals(0, writes)
    }

    @Test fun reviewsOfAnotherConnectionAreAnError() {
        val others = listOf(reviewKey.copy(host = "elsewhere.example"), reviewKey.copy(account = "intruder"))
        for (other in others) {
            assertFalse(connection.owns(other))
            assertNull(HostConnections(listOf(connection)).of(other))
            assertFailsWith<IllegalArgumentException> { runBlocking { connection.comments(other) } }
            assertFailsWith<IllegalArgumentException> { runBlocking { connection.check(other) } }
            assertFailsWith<IllegalArgumentException> { runBlocking { connection.evidence(other) } }
        }
        assertSame(connection, HostConnections(listOf(connection)).of(reviewKey))
    }

    @Test fun commentsAreReadOrRefused() {
        val answer = runBlocking { connection.comments(reviewKey) }
        assertEquals(if (can.comments) HostRead.Found(emptyList()) else HostRead.Failed(InboxFailure.Unsupported), answer)
    }

    @Test fun aMergeNeedsTheShownRevisionAndTheCapability() {
        val answer = runBlocking { connection.evidence(reviewKey) }
        if (!can.mergeEvidence) return assertEquals(HostRead.Failed(InboxFailure.Unsupported), answer)
        val evidence = assertIs<HostRead.Found<MergeEvidence>>(answer).value
        assertEquals(reviewKey to "r7", evidence.key to evidence.revision)
        val confirmed = assertNotNull(evidence.prepare("r7", evidence.methods.first())).confirm()
        push("r8")
        val result = runBlocking { connection.merge(confirmed) }
        if (can.merge) assertTrue(MergeBlocker.NEW_COMMITS in assertIs<MergeResult.Blocked>(result).blockers)
        else assertEquals(MergeResult.NotMerged(InboxFailure.Unsupported), result)
        assertEquals(0, writes)
    }
}
