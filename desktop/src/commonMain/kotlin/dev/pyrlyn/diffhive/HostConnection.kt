package dev.pyrlyn.diffhive

/** What a host answered to a read. It is the same for every host; an adapter translates its own answers into it. */
sealed interface HostRead<out T> {
    data class Found<T>(val value: T) : HostRead<T>
    data class Failed(val failure: InboxFailure) : HostRead<Nothing>
}

/** Reads all line comments of one review. */
fun interface CommentReader {
    suspend fun comments(key: ReviewKey): HostRead<List<RemoteComment>>
}

/** Reads what the host says about merging one review. */
fun interface MergeEvidenceReader {
    suspend fun evidence(key: ReviewKey): HostRead<MergeEvidence>
}

/**
 * What one connection can do. The window offers nothing that is missing here. It follows from the parts an adapter
 * gave, so it cannot claim more than there is.
 */
data class HostCapabilities(
    /** A repository may lie below several groups, such as `group/team/app`. */
    val nestedOwners: Boolean,
    val comments: Boolean,
    /** The verdicts a review can have. Empty: this host takes no reviews from here. */
    val verdicts: Set<Verdict>,
    /** A review takes its line comments along, all of them or none. */
    val lineComments: Boolean,
    val replies: Boolean,
    val mergeEvidence: Boolean,
    val merge: Boolean,
)

/** Sending, as far as the host has it. A host that cannot take a review with its line comments as a whole has no [lineComments]. */
class ReviewPart(
    val sender: ReviewSender,
    val verdicts: Set<Verdict>,
    val lineComments: Boolean,
    val replies: Boolean,
) {
    init {
        require(verdicts.isNotEmpty() || replies) { "There is nothing to send" }
        require(!lineComments || verdicts.isNotEmpty()) { "Line comments travel with a review" }
    }
}

/** Merging needs the evidence first, so there is no merger without a reader. */
class MergePart(val reader: MergeEvidenceReader, val merger: Merger? = null)

/**
 * One account on one host, and the only thing the rest of the app needs to know about a kind of host. An adapter gives
 * the parts its host has. What is missing is refused here with [InboxFailure.Unsupported] before anything is sent, and
 * an answer about another host, account, repository or review is never passed on.
 */
class HostConnection(
    val host: String,
    val account: String,
    private val inbox: InboxProvider,
    private val nestedOwners: Boolean = false,
    private val comments: CommentReader? = null,
    private val reviews: ReviewPart? = null,
    private val merges: MergePart? = null,
) {
    val capabilities = HostCapabilities(
        nestedOwners = nestedOwners,
        comments = comments != null,
        verdicts = reviews?.verdicts.orEmpty(),
        lineComments = reviews?.lineComments == true,
        replies = reviews?.replies == true,
        mergeEvidence = merges != null,
        merge = merges?.merger != null,
    )

    fun owns(key: ReviewKey): Boolean = key.host == host && key.account == account

    /** One answer per repository, in the order of [repositories] and without repetitions. */
    suspend fun load(repositories: List<RepositoryRef>): InboxResult {
        val selected = repositories.distinctBy { it.display.lowercase() }
        val result = when (val answer = inbox.load(selected.filter { nestedOwners || !it.nested })) {
            is InboxResult.Failed -> return answer
            is InboxResult.Loaded -> answer
        }
        if (result.host != host) return InboxResult.Failed(InboxFailure.InvalidResponse("the answer is from another host"))
        if (result.account != account) return InboxResult.Failed(InboxFailure.WrongAccount(account, result.account))
        return result.copy(
            repositories = selected.map { repository ->
                if (repository.nested && !nestedOwners) return@map RepositoryInbox.Failed(repository, InboxFailure.Unsupported)
                val answer = result.repositories.firstOrNull { it.repository == repository }
                when {
                    answer == null -> RepositoryInbox.Failed(repository, InboxFailure.InvalidResponse("there is no answer"))
                    answer is RepositoryInbox.Loaded && answer.items.any { !it.key.isIn(repository) } ->
                        RepositoryInbox.Failed(repository, InboxFailure.InvalidResponse("a review is from elsewhere"))
                    else -> answer
                }
            },
        )
    }

    suspend fun comments(key: ReviewKey): HostRead<List<RemoteComment>> {
        requireOwn(key)
        val answer = comments?.comments(key) ?: return UNSUPPORTED
        val foreign = answer is HostRead.Found && answer.value.any { it.anchor != null && it.anchor.key != key }
        return if (foreign) invalid("a comment is from another review") else answer
    }

    /** What the user confirmed, when the host can take it. Otherwise nothing is sent and the drafts stay. */
    suspend fun send(confirmed: ConfirmedSubmission): SendResult {
        requireOwn(confirmed.submission.key)
        return if (reviews != null && reviews.takes(confirmed.submission)) reviews.sender.send(confirmed)
        else SendResult.NotSent(InboxFailure.Unsupported)
    }

    /** Ask this before [SubmissionPreview] is shown, so that the user never confirms something that cannot be sent. */
    fun takes(preview: SubmissionPreview): Boolean =
        owns(preview.submission.key) && reviews?.takes(preview.submission) == true

    suspend fun check(key: ReviewKey): SendResult? {
        requireOwn(key)
        return reviews?.sender?.check(key)
    }

    suspend fun evidence(key: ReviewKey): HostRead<MergeEvidence> {
        requireOwn(key)
        val answer = merges?.reader?.evidence(key) ?: return UNSUPPORTED
        val foreign = answer is HostRead.Found && answer.value.key != key
        return if (foreign) invalid("the answer is about another review") else answer
    }

    suspend fun merge(confirmed: ConfirmedMerge): MergeResult {
        requireOwn(confirmed.key)
        return merges?.merger?.merge(confirmed) ?: MergeResult.NotMerged(InboxFailure.Unsupported)
    }

    private fun ReviewKey.isIn(repository: RepositoryRef) = owns(this) && repository.isSame(owner, repo)

    /** A review of another account sent from here would go out under the wrong name. */
    private fun requireOwn(key: ReviewKey) = require(owns(key)) { "The review is of another host or account" }

    private companion object {
        val UNSUPPORTED = HostRead.Failed(InboxFailure.Unsupported)

        fun invalid(reason: String) = HostRead.Failed(InboxFailure.InvalidResponse(reason))
    }
}

private fun ReviewPart.takes(submission: Submission): Boolean = when (submission) {
    is Submission.Reply -> replies
    is Submission.Review -> submission.verdict in verdicts && (lineComments || submission.comments.isEmpty())
}

/** All connections of the app. Every review belongs to exactly one of them, or to none when it was removed. */
class HostConnections(private val all: List<HostConnection>) {
    init {
        require(all.distinctBy { it.host to it.account.lowercase() }.size == all.size) { "An account is connected twice" }
    }

    fun of(key: ReviewKey): HostConnection? = all.firstOrNull { it.owns(key) }
}
