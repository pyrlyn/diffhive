package dev.pyrlyn.diffhive

enum class Verdict { COMMENT, APPROVE, REQUEST_CHANGES }

/**
 * What one confirmation sends, and nothing else. [draft] is the draft its text comes from. Everything is for the exact
 * [revision] the user looked at.
 */
sealed interface Submission {
    val key: ReviewKey
    val revision: String
    val body: String
    val draft: Long?

    data class Comment(val anchor: LineAnchor, val body: String, val draft: Long? = null)

    /** A review with all its line comments. The host takes it whole or not at all. */
    data class Review(
        override val key: ReviewKey,
        override val revision: String,
        val verdict: Verdict,
        override val body: String,
        val comments: List<Comment>,
        override val draft: Long? = null,
    ) : Submission

    /** An answer in a thread; [thread] is the id of its first comment. */
    data class Reply(
        override val key: ReviewKey,
        override val revision: String,
        val thread: Long,
        override val body: String,
        override val draft: Long? = null,
    ) : Submission
}

/** Why drafts do not make a submission. */
enum class SubmissionProblem {
    /** A draft was written at another revision: its line may now say something else. */
    OTHER_REVISION,

    /** Two drafts for the whole review, or a reply: each reply is sent by itself. */
    MIXED,
    EMPTY_COMMENT,

    /** Only an approval may come without a text. */
    TEXT_MISSING,
}

/**
 * What the user is asked to confirm. Show all of [submission], with its host, account and revision; [confirm] belongs
 * to the button of that view and to nothing else.
 */
class SubmissionPreview internal constructor(val submission: Submission) {
    fun confirm(): ConfirmedSubmission = ConfirmedSubmission(submission)
}

/** Proof that the user confirmed exactly this. Nothing can be sent without one. */
class ConfirmedSubmission internal constructor(internal val submission: Submission)

sealed interface Prepared {
    class Ready(val preview: SubmissionPreview) : Prepared
    data class Invalid(val problem: SubmissionProblem) : Prepared
}

/** Puts [drafts] of the shown [revision] together as one review. The draft without a line is the text of the review. */
fun prepareReview(key: ReviewKey, revision: String, verdict: Verdict, drafts: List<Draft>): Prepared {
    val (comments, texts) = drafts.partition { it.anchor != null }
    val text = texts.firstOrNull()
    val body = text?.body.orEmpty()
    val problem = when {
        drafts.any { it.key != key || it.revision != revision } -> SubmissionProblem.OTHER_REVISION
        texts.size > 1 || drafts.any { it.replyTo != null } -> SubmissionProblem.MIXED
        comments.any { it.body.isBlank() } -> SubmissionProblem.EMPTY_COMMENT
        verdict != Verdict.APPROVE && body.isBlank() -> SubmissionProblem.TEXT_MISSING
        else -> null
    }
    if (problem != null) return Prepared.Invalid(problem)
    val lines = comments.map { Submission.Comment(it.anchor!!, it.body, it.id) }
    return Prepared.Ready(SubmissionPreview(Submission.Review(key, revision, verdict, body, lines, text?.id)))
}

fun prepareReply(draft: Draft): Prepared {
    val thread = draft.replyTo ?: return Prepared.Invalid(SubmissionProblem.MIXED)
    if (draft.body.isBlank()) return Prepared.Invalid(SubmissionProblem.EMPTY_COMMENT)
    return Prepared.Ready(SubmissionPreview(Submission.Reply(draft.key, draft.revision, thread, draft.body, draft.id)))
}

/**
 * A submission that may have reached the host. [known] are the ids of equal ones that were there before, so they are
 * not mistaken for it.
 */
data class OpenSubmission(val id: Long, val submission: Submission, val known: Set<Long>, val startedAt: Long)

sealed interface SendResult {
    /** The host has it. */
    data class Sent(val remoteId: Long) : SendResult

    /** There are new commits. Nothing was sent: the user has to look at [head] first. */
    data class Stale(val head: String) : SendResult

    /** The host does not take a verdict on one's own pull request. Nothing was sent. */
    data object OwnReview : SendResult

    /** The host does not have it, and the drafts are still there. */
    data class NotSent(val failure: InboxFailure) : SendResult

    /** Not known yet. Ask with [ReviewSender.check]; sending again could send it twice. */
    data object Uncertain : SendResult

    /** An earlier submission of this review has no result yet, or the review is not stored. */
    data object Busy : SendResult
}

/** Sends confirmed submissions and finds out what became of them. It never sends one a second time by itself. */
interface ReviewSender {
    suspend fun send(confirmed: ConfirmedSubmission): SendResult

    /** Looks for the open submission of [key] on the host; null when there is none. Only reads. */
    suspend fun check(key: ReviewKey): SendResult?
}

/** A thread on the lines of a file: its first comment and the answers, oldest first. */
data class CommentThread(val first: RemoteComment, val replies: List<RemoteComment>)

/** An answer whose first comment was deleted starts a thread of its own instead of being lost. */
fun threadsOf(comments: List<RemoteComment>): List<CommentThread> {
    val ids = comments.map { it.id }.toSet()
    val answers = comments.filter { it.replyTo in ids }.groupBy { it.replyTo }
    return comments.filter { it.replyTo !in ids }.map { first ->
        CommentThread(first, answers[first.id].orEmpty().sortedWith(compareBy({ it.createdAt }, { it.id })))
    }
}
