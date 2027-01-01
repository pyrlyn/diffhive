package dev.pyrlyn.diffhive

import kotlin.test.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class GitHubReviewsTest : StoreFixture() {
    private val github = FakeGitHub()
    private val seven = key(atlas, 7)
    private val line = LineAnchor(seven, "r7", "a.kt", DiffSide.OLD, 2)

    private var store = store().also { it.save(read(loaded(atlas, review(atlas, 7)))) }

    @AfterTest fun stop() = github.close()

    /** A provider as after a start of the app: nothing but the file is left from before. */
    private fun restarted(): GitHubReviews {
        store = restart()
        return reviews()
    }

    private fun reviews() = GitHubReviews(github.api { clock }, store) { clock }

    private fun drafts() = listOf(
        store.saveDraft(Draft(seven, "r7", "Two\nlines"))!!,
        store.saveDraft(Draft(seven, "r7", "Typo", line))!!,
    )

    private fun confirmed(drafts: List<Draft>, verdict: Verdict = Verdict.COMMENT) =
        assertIs<Prepared.Ready>(prepareReview(seven, "r7", verdict, drafts)).preview.confirm()

    private fun send(confirmed: ConfirmedSubmission, by: GitHubReviews = reviews()) = runBlocking { by.send(confirmed) }
    private fun check(by: GitHubReviews = reviews()) = runBlocking { by.check(seven) }

    @Test fun aConfirmedReviewArrivesOnceWithItsLines() {
        val sent = assertIs<SendResult.Sent>(send(confirmed(drafts(), Verdict.REQUEST_CHANGES)))
        val review = github.reviews.single()
        assertEquals(listOf("${sent.remoteId}", "CHANGES_REQUESTED", "r7"), listOf("id", "state", "commit_id").map { review.text(it) })
        val comment = github.comments.single()
        assertEquals(listOf("a.kt", "LEFT", "2", "Typo"), listOf("path", "side", "line", "body").map { comment.text(it) })
        assertEquals(emptyList(), store.drafts(seven))
        assertNull(check())
        assertEquals(listOf("POST /repos/example/atlas/pulls/7/reviews"), github.writes)
    }

    @Test fun newCommitsStopTheReview() {
        val confirmed = confirmed(drafts())
        github.head = "r8"
        assertEquals(SendResult.Stale("r8"), send(confirmed))
        assertEquals(emptyList(), github.writes)
        assertEquals(2, store.drafts(seven).size)
        assertNull(store.openSubmission(seven))
    }

    @Test fun anotherAccountOrAnOwnPullRequestStopsIt() {
        val approval = confirmed(emptyList(), Verdict.APPROVE)
        github.login = "someone-else"
        assertEquals(SendResult.NotSent(InboxFailure.WrongAccount("octo", "someone-else")), send(approval))
        github.login = "octo"
        github.author = "Octo"
        assertEquals(SendResult.OwnReview, send(approval))
        assertEquals(emptyList(), github.writes)
        assertIs<SendResult.Sent>(send(confirmed(drafts())), "a comment on one's own pull request is fine")
    }

    @Test fun aRefusedReviewKeepsTheDraftsAndMayBeSentAgain() {
        val confirmed = confirmed(drafts())
        github.fault = Fault.REFUSED
        assertEquals(SendResult.NotSent(InboxFailure.InvalidResponse("HTTP 422")), send(confirmed))
        assertEquals(2, store.drafts(seven).size)
        github.fault = Fault.NONE
        assertIs<SendResult.Sent>(send(confirmed))
        assertEquals(1, github.reviews.size)
    }

    @Test fun aLostAnswerIsLookedUpAndNotSentAgain() {
        for (fault in listOf(Fault.LOST_AFTER, Fault.ERROR_AFTER, Fault.GARBAGE_AFTER)) {
            val before = github.reviews.size
            github.fault = fault
            val sent = assertIs<SendResult.Sent>(send(confirmed(drafts())), "$fault")
            assertEquals(before + 1, github.reviews.size)
            assertEquals("${sent.remoteId}", github.reviews.last().text("id"), "not an equal review from before")
            assertEquals(emptyList(), store.drafts(seven))
        }
        assertEquals(3, github.writes.size)
    }

    @Test fun aRequestThatNeverArrivedIsOnlyGivenUpAfterAWhile() {
        val confirmed = confirmed(drafts())
        github.fault = Fault.LOST_BEFORE
        assertEquals(SendResult.Uncertain, send(confirmed))
        assertEquals(SendResult.Busy, send(confirmed), "a second press")
        clock += 119
        assertEquals(SendResult.Uncertain, check())
        clock += 1
        assertEquals(SendResult.NotSent(InboxFailure.NotFound), check())
        assertEquals(1, github.writes.size, "looking never sends")
        assertEquals(2, store.drafts(seven).size)
        github.fault = Fault.NONE
        assertIs<SendResult.Sent>(send(confirmed))
        assertEquals(1, github.reviews.size)
    }

    @Test fun aStopWhileSendingIsSettledAfterTheNextStart() {
        val drafts = drafts()
        github.onWrite = { throw IllegalStateException("the app is gone before the answer") }
        // The host takes the request in although the app never hears of it.
        assertEquals(SendResult.Uncertain, send(confirmed(drafts)))
        val body = mapOf("commit_id" to "r7", "event" to "COMMENT", "body" to "Two\nlines").mapValues { JsonPrimitive(it.value) }
        github.addReview(JsonObject(body))
        val after = restarted()
        assertEquals(Submission.Comment(line, "Typo", drafts[1].id), (store.openSubmission(seven)!!.submission as Submission.Review).comments.single())
        assertEquals(SendResult.Uncertain, check(after), "the same text without the line comment is another review")
        val whole = JsonObject(body + ("comments" to Json.parseToJsonElement("""[{"path":"a.kt","side":"LEFT","line":2,"body":"Typo"}]""")))
        github.addReview(whole, by = "sam")
        assertEquals(SendResult.Uncertain, check(after), "of another account")
        github.addReview(whole)
        assertEquals(SendResult.Sent(github.reviews.last().text("id")!!.toLong()), check(after))
        assertEquals(emptyList(), store.drafts(seven))
        assertNull(check(after))
    }

    @Test fun offlineNothingIsSentAndNothingIsDecided() {
        val confirmed = confirmed(drafts())
        github.fault = Fault.LOST_BEFORE
        assertEquals(SendResult.Uncertain, send(confirmed))
        github.close()
        clock += 1_000
        assertEquals(SendResult.Uncertain, check())
        assertNotNull(store.openSubmission(seven))
    }

    @Test fun offlineFromTheStartKeepsTheDrafts() {
        val confirmed = confirmed(drafts())
        github.close()
        assertEquals(SendResult.NotSent(InboxFailure.Unreachable), send(confirmed))
        assertNull(store.openSubmission(seven))
        assertEquals(2, store.drafts(seven).size)
    }

    @Test fun twoPressesAtOnceSendOnce() {
        val confirmed = confirmed(drafts())
        val windows = listOf(reviews(), GitHubReviews(github.api { clock }, store()) { clock })
        val results = runBlocking(Dispatchers.IO) { windows.map { async { it.send(confirmed) } }.awaitAll() }
        assertEquals(1, github.reviews.size, "$results")
        assertEquals(1, results.count { it is SendResult.Sent }, "$results")
    }

    @Test fun aPressDuringTheLookAtTheHostSendsOnce() {
        val confirmed = confirmed(drafts())
        val other = GitHubReviews(github.api { clock }, store()) { clock }
        github.onLook = {
            github.onLook = {}
            assertIs<SendResult.Sent>(send(confirmed, other))
        }
        assertEquals(SendResult.Busy, send(confirmed), "what this window knows of the host is out of date")
        assertEquals(1, github.reviews.size)
    }

    @Test fun anOldConfirmationCannotSendAfterAnotherWindowFinished() {
        val confirmed = confirmed(drafts())
        val other = GitHubReviews(github.api { clock }, store()) { clock }
        assertIs<SendResult.Sent>(send(confirmed))
        assertEquals(SendResult.Busy, send(confirmed, other))
        assertEquals(1, github.reviews.size)
        assertEquals(listOf("POST /repos/example/atlas/pulls/7/reviews"), github.writes)
        assertEquals(emptyList(), store.drafts(seven))
        assertNull(store.openSubmission(seven))
    }

    @Test fun aChangedDraftNeedsAConfirmationOfItsNewText() {
        val drafts = drafts()
        val old = confirmed(drafts)
        store.saveDraft(drafts[1].copy(body = "Typo, twice"))
        assertEquals(SendResult.Busy, send(old))
        assertEquals(emptyList(), github.writes)
        assertEquals(listOf("Two\nlines", "Typo, twice"), store.drafts(seven).map { it.body })
        assertNull(store.openSubmission(seven))
        assertIs<SendResult.Sent>(send(confirmed(store.drafts(seven))))
        assertEquals(1, github.reviews.size)
        assertEquals("Typo, twice", github.comments.single().text("body"))
    }

    @Test fun aDraftChangedWhileSendingStays() {
        val drafts = drafts()
        github.onWrite = { store.saveDraft(drafts[1].copy(body = "Typo, twice")) }
        assertIs<SendResult.Sent>(send(confirmed(drafts)))
        assertEquals(listOf("Typo, twice"), store.drafts(seven).map { it.body })
    }

    @Test fun aReplyGoesToItsThreadAndIsFoundAgain() {
        assertIs<SendResult.Sent>(send(confirmed(drafts())))
        val thread = github.comments.single().text("id")!!.toLong()
        fun reply() = assertIs<Prepared.Ready>(prepareReply(store.saveDraft(Draft(seven, "r7", "Agreed", replyTo = thread))!!)).preview.confirm()
        assertIs<SendResult.Sent>(send(reply()))
        github.fault = Fault.LOST_AFTER
        val second = assertIs<SendResult.Sent>(send(reply()))
        assertEquals("${second.remoteId}", github.comments.last().text("id"))
        assertEquals("POST /repos/example/atlas/pulls/7/comments/$thread/replies", github.writes.last())
        assertEquals(3, github.comments.size)
        assertEquals(emptyList(), store.drafts(seven))

        val read = assertIs<GitHubApi.Read.Found<List<RemoteComment>>>(runBlocking { reviews().comments(seven) }).value
        store.saveComments(seven, read)
        val seen = threadsOf(store.comments(seven)).single()
        assertEquals(line, seen.first.anchor)
        assertEquals(listOf("Agreed", "Agreed"), seen.replies.map { it.body })
        assertNull(seen.replies.first().anchor)
    }

    @Test fun anOpenSubmissionKeepsItsReviewAndOneAccountApart() {
        val store = store(limits = StoreLimits(seenSeconds = 10))
        val id = assertNotNull(store.openSubmission(confirmed(emptyList(), Verdict.APPROVE).submission, setOf(5), last = 0))
        store.save(read())
        clock += 100
        assertEquals(0, store.cleanUp())
        assertEquals(setOf(5L), store.openSubmission(seven)?.known)
        assertNull(store.openSubmission(seven.copy(account = "other")))
        assertTrue(store.closeAsNotSent(id))
        assertFalse(store.closeAsSent(id, 9), "decided once")
        assertEquals(1, store.cleanUp())
    }

    @Test fun aFileOfTheFirstVersionGetsTheOutboxAndKeepsItsDrafts() {
        closeAll()
        folder.toFile().listFiles()!!.forEach { assertTrue(it.delete()) }
        val old = JdbcDatabase(java.sql.DriverManager.getConnection("jdbc:sqlite:${folder.resolve("workspace.db")}"))
        assertEquals(DatabaseState.Ready, old.migrate(SCHEMA.take(1)))
        WorkspaceStore(old, { clock }).run {
            save(read(loaded(atlas, review(atlas, 7))))
            saveDraft(Draft(seven, "r7", "from before"))
        }
        old.close()
        store = restart()
        assertEquals(listOf("from before"), store.drafts(seven).map { it.body })
        assertIs<SendResult.Sent>(send(confirmed(store.drafts(seven))))
    }
}
