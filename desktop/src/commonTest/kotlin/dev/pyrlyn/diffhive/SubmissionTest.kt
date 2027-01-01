package dev.pyrlyn.diffhive

import kotlin.test.*

class SubmissionTest {
    private val key = ReviewKey("github.com", "octo", "example", "atlas", 7)
    private val line = LineAnchor(key, "r7", "a.kt", DiffSide.NEW, 2)
    private val text = Draft(key, "r7", "Overall fine", id = 1)
    private val comment = Draft(key, "r7", "Typo", line, id = 2)

    private fun problem(verdict: Verdict, vararg drafts: Draft) =
        (prepareReview(key, "r7", verdict, drafts.toList()) as? Prepared.Invalid)?.problem

    @Test fun aReviewShowsExactlyWhatItSends() {
        val ready = assertIs<Prepared.Ready>(prepareReview(key, "r7", Verdict.COMMENT, listOf(comment, text)))
        assertEquals(
            Submission.Review(key, "r7", Verdict.COMMENT, "Overall fine", listOf(Submission.Comment(line, "Typo", 2)), 1),
            ready.preview.submission,
        )
        assertSame(ready.preview.submission, ready.preview.confirm().submission)
    }

    @Test fun draftsOfAnotherRevisionOrReviewAreRefused() {
        val moved = line.copy(revision = "r8")
        assertEquals(SubmissionProblem.OTHER_REVISION, problem(Verdict.COMMENT, text, Draft(key, "r8", "Typo", moved)))
        val other = key.copy(account = "other")
        assertEquals(SubmissionProblem.OTHER_REVISION, problem(Verdict.COMMENT, text.copy(key = other)))
    }

    @Test fun onlyAnApprovalNeedsNoText() {
        assertNull(problem(Verdict.APPROVE))
        assertNull(problem(Verdict.APPROVE, comment))
        for (verdict in listOf(Verdict.COMMENT, Verdict.REQUEST_CHANGES)) {
            assertEquals(SubmissionProblem.TEXT_MISSING, problem(verdict, comment))
            assertEquals(SubmissionProblem.TEXT_MISSING, problem(verdict, text.copy(body = " \n")))
        }
        assertEquals(SubmissionProblem.EMPTY_COMMENT, problem(Verdict.APPROVE, comment.copy(body = " ")))
        assertEquals(SubmissionProblem.MIXED, problem(Verdict.COMMENT, text, text))
        assertEquals(SubmissionProblem.MIXED, problem(Verdict.COMMENT, text, Draft(key, "r7", "Yes", replyTo = 5)))
    }

    @Test fun aReplyGoesToItsThread() {
        val reply = Draft(key, "r7", "Yes", replyTo = 5, id = 3)
        val ready = assertIs<Prepared.Ready>(prepareReply(reply))
        assertEquals(Submission.Reply(key, "r7", 5, "Yes", 3), ready.preview.submission)
        assertEquals(SubmissionProblem.MIXED, assertIs<Prepared.Invalid>(prepareReply(text)).problem)
        assertEquals(SubmissionProblem.EMPTY_COMMENT, assertIs<Prepared.Invalid>(prepareReply(reply.copy(body = ""))).problem)
    }

    @Test fun threadsKeepTheirOrderAndLoseNoAnswer() {
        fun remote(id: Long, at: String, replyTo: Long? = null) = RemoteComment(id, "sam", "$id", at, replyTo = replyTo)
        val comments = listOf(remote(1, "01"), remote(4, "04", 1), remote(2, "02"), remote(3, "03", 1), remote(9, "09", 8))
        assertEquals(
            listOf(1L to listOf(3L, 4L), 2L to emptyList(), 9L to emptyList()),
            threadsOf(comments).map { thread -> thread.first.id to thread.replies.map { it.id } },
        )
    }
}
