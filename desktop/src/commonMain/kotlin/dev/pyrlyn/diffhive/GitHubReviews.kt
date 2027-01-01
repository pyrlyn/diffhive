package dev.pyrlyn.diffhive

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** How long an unanswered request may still be at work on the host. Before that, "not there" proves nothing. */
private const val SETTLE_SECONDS = 120L

/**
 * Comments and reviews of GitHub pull requests.
 *
 * GitHub has no key that makes a repeated request harmless. So the submission is written to the [store] first, sent
 * once, and looked up on the host when the answer is lost. Nothing is ever put into the user's text to find it again.
 */
class GitHubReviews(
    private val api: GitHubApi,
    private val store: WorkspaceStore,
    private val now: () -> Long,
) : ReviewSender {
    override suspend fun send(confirmed: ConfirmedSubmission): SendResult {
        val submission = confirmed.submission
        // Read first: another window may send the same while this one still asks the host.
        val last = store.lastSubmission(submission.key)
        if (store.openSubmission(submission.key) != null) return SendResult.Busy
        // The token may have been replaced since the review was read.
        (account(submission.key) as? GitHubApi.Read.Failed)?.let { return SendResult.NotSent(it.failure) }
        val pull = when (val answer = api.get(submission.key.pull)) {
            is GitHubApi.Read.Failed -> return SendResult.NotSent(answer.failure)
            is GitHubApi.Read.Found -> answer.value as? JsonObject
        }
        val head = pull?.child("head")?.text("sha")
            ?: return SendResult.NotSent(InboxFailure.InvalidResponse("the pull request has no head"))
        if (head != submission.revision) return SendResult.Stale(head)
        val verdict = (submission as? Submission.Review)?.verdict
        val own = submission.key.account.equals(pull.child("user")?.text("login"), ignoreCase = true)
        if (own && verdict != null && verdict != Verdict.COMMENT) return SendResult.OwnReview

        val known = when (val answer = same(submission)) {
            is GitHubApi.Read.Failed -> return SendResult.NotSent(answer.failure)
            is GitHubApi.Read.Found -> answer.value ?: return SendResult.NotSent(InboxFailure.InvalidResponse("too many reviews"))
        }
        val id = store.openSubmission(submission, known.toSet(), last) ?: return SendResult.Busy
        // From here on a stop of the app leaves the submission open, and only [check] may decide about it.
        return when (val answer = post(submission)) {
            is GitHubApi.Write.Refused -> {
                store.closeAsNotSent(id)
                SendResult.NotSent(answer.failure)
            }
            is GitHubApi.Write.Done -> {
                val remote = (answer.json as? JsonObject)?.text("id")?.toLongOrNull()
                if (remote == null) check(submission.key) ?: SendResult.Uncertain else sent(id, remote)
            }
            GitHubApi.Write.Unknown -> check(submission.key) ?: SendResult.Uncertain
        }
    }

    override suspend fun check(key: ReviewKey): SendResult? {
        val open = store.openSubmission(key) ?: return null
        if (account(key) is GitHubApi.Read.Failed) return SendResult.Uncertain
        val asked = now()
        val found = (same(open.submission) as? GitHubApi.Read.Found)?.value ?: return SendResult.Uncertain
        val remote = found.firstOrNull { it !in open.known }
        return when {
            remote != null -> sent(open.id, remote)
            asked - open.startedAt < SETTLE_SECONDS -> SendResult.Uncertain
            else -> {
                store.closeAsNotSent(open.id)
                SendResult.NotSent(InboxFailure.NotFound)
            }
        }
    }

    private fun sent(id: Long, remote: Long): SendResult {
        store.closeAsSent(id, remote)
        return SendResult.Sent(remote)
    }

    /** All line comments of a review, to be kept with [WorkspaceStore.saveComments]. */
    suspend fun comments(key: ReviewKey): GitHubApi.Read<List<RemoteComment>> {
        (account(key) as? GitHubApi.Read.Failed)?.let { return it }
        val rows = when (val answer = api.list("${key.pull}/comments?per_page=100")) {
            is GitHubApi.Read.Failed -> return answer
            is GitHubApi.Read.Found -> answer.value
        }
        if (rows.truncated) return GitHubApi.Read.Failed(InboxFailure.InvalidResponse("too many comments"))
        return GitHubApi.Read.Found(
            rows.rows.map {
                commentOf(it, key)
                    ?: return GitHubApi.Read.Failed(InboxFailure.InvalidResponse("a comment misses a required field"))
            },
        )
    }

    private suspend fun account(key: ReviewKey): GitHubApi.Read<String> {
        require(key.host == api.host.name) { "The review is on another host" }
        return api.account(key.account)
    }

    private suspend fun post(submission: Submission): GitHubApi.Write = when (submission) {
        is Submission.Reply -> api.write(
            WriteMethod.POST, "${submission.key.pull}/comments/${submission.thread}/replies",
            buildJsonObject { put("body", submission.body) },
        )
        is Submission.Review -> api.write(
            WriteMethod.POST, "${submission.key.pull}/reviews",
            buildJsonObject {
                // Ties the review to what the user saw, also when a commit arrives at this moment.
                put("commit_id", submission.revision)
                put("event", submission.verdict.name)
                put("body", submission.body)
                putJsonArray("comments") {
                    for (comment in submission.comments) addJsonObject {
                        put("path", comment.anchor.path)
                        put("side", comment.anchor.side.word)
                        put("line", comment.anchor.line)
                        put("body", comment.body)
                    }
                }
            },
        )
    }

    /** Ids of what the host has from this account with the content of [submission]. Null when the host has too many to tell. */
    private suspend fun same(submission: Submission): GitHubApi.Read<List<Long>?> {
        val path = if (submission is Submission.Reply) "comments" else "reviews"
        val rows = when (val answer = api.list("${submission.key.pull}/$path?per_page=100")) {
            is GitHubApi.Read.Failed -> return answer
            is GitHubApi.Read.Found -> answer.value
        }
        if (rows.truncated) return GitHubApi.Read.Found(null)
        val equal = rows.rows.filterIsInstance<JsonObject>().filter { row ->
            val mine = submission.key.account.equals(row.child("user")?.text("login"), ignoreCase = true)
            mine && sameText(row.text("body"), submission.body) && when (submission) {
                is Submission.Reply -> row.text("in_reply_to_id")?.toLongOrNull() == submission.thread
                is Submission.Review -> row.text("state") == submission.verdict.state && row.text("commit_id") == submission.revision
            }
        }.mapNotNull { it.text("id")?.toLongOrNull() }
        if (submission !is Submission.Review || submission.comments.isEmpty()) return GitHubApi.Read.Found(equal)
        return GitHubApi.Read.Found(
            equal.filter { id ->
                when (val answer = api.list("${submission.key.pull}/reviews/$id/comments?per_page=100")) {
                    is GitHubApi.Read.Failed -> return answer
                    is GitHubApi.Read.Found -> sameComments(answer.value.rows, submission.comments)
                }
            },
        )
    }

    private fun sameComments(rows: List<JsonElement>, comments: List<Submission.Comment>): Boolean {
        val there = rows.filterIsInstance<JsonObject>().map { it.text("path") to plain(it.text("body")) }
        return there.groupingBy { it }.eachCount() == comments.map { it.anchor.path to plain(it.body) }.groupingBy { it }.eachCount()
    }

    private fun commentOf(row: JsonElement, key: ReviewKey): RemoteComment? {
        val comment = row as? JsonObject ?: return null
        val side = DiffSide.entries.firstOrNull { it.word == comment.text("side") }
        val line = comment.text("line")?.toIntOrNull()?.takeIf { it > 0 }
        val revision = comment.text("commit_id") ?: return null
        val path = comment.text("path") ?: return null
        return RemoteComment(
            id = comment.text("id")?.toLongOrNull() ?: return null,
            author = comment.child("user")?.text("login") ?: "ghost",
            body = comment.text("body") ?: return null,
            createdAt = comment.text("created_at") ?: return null,
            // GitHub leaves out the line of a comment that later commits made outdated, and of one on a whole file.
            anchor = if (side != null && line != null) LineAnchor(key, revision, path, side, line) else null,
            replyTo = comment.text("in_reply_to_id")?.toLongOrNull(),
        )
    }
}

internal val ReviewKey.pull: String get() = "/repos/$owner/$repo/pulls/$number"

private val DiffSide.word: String get() = if (this == DiffSide.OLD) "LEFT" else "RIGHT"

/** What GitHub calls a review once it is sent. */
private val Verdict.state: String
    get() = when (this) {
        Verdict.COMMENT -> "COMMENTED"
        Verdict.APPROVE -> "APPROVED"
        Verdict.REQUEST_CHANGES -> "CHANGES_REQUESTED"
    }

/** A host may change line ends and the space around a text. */
private fun plain(text: String?): String = text.orEmpty().replace("\r\n", "\n").trim()

private fun sameText(left: String?, right: String?): Boolean = plain(left) == plain(right)

internal fun JsonObject.child(name: String): JsonObject? = this[name] as? JsonObject
