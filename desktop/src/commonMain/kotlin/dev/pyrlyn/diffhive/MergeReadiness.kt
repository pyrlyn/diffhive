package dev.pyrlyn.diffhive

/** One check of a commit, as the host names it. [detail] is the host's own word for the result. */
data class CheckResult(val name: String, val state: CheckState, val detail: String)

/** All checks of exactly [revision]. [complete] is false when the host has more than were read. */
data class CheckEvidence(val revision: String, val results: List<CheckResult>, val complete: Boolean = true) {
    /** One failure is enough to fail. Passing needs a check that passed, and no check that is open or unclear. */
    val state: CheckState
        get() = when {
            results.any { it.state == CheckState.FAILING } -> CheckState.FAILING
            results.any { it.state == CheckState.PENDING } -> CheckState.PENDING
            complete && results.any { it.state == CheckState.PASSING } -> CheckState.PASSING
            else -> CheckState.UNKNOWN
        }
}

/** What the rules of the host say about a merge, as far as it tells. */
enum class MergePolicy { ALLOWED, BLOCKED, BEHIND, UNKNOWN }

enum class MergeMethod { MERGE, SQUASH, REBASE }

/** Everything known about merging one pull request, read at one moment. It gets old: read it again before acting. */
data class MergeEvidence(
    val key: ReviewKey,
    val revision: String,
    val title: String,
    val base: String,
    val open: Boolean,
    val merged: Boolean,
    val draft: Boolean,
    /** Null while the host is still working it out. */
    val conflicts: Boolean?,
    val policy: MergePolicy,
    val methods: Set<MergeMethod>,
    val checks: CheckEvidence,
)

/** Why a pull request cannot be merged from here. There is no way around one. */
enum class MergeBlocker {
    MERGED,
    CLOSED,
    DRAFT,

    /** The head is not the revision the user looked at. */
    NEW_COMMITS,
    CONFLICTS,

    /** A rule of the repository, such as a missing approval or a required check. */
    POLICY,
    BEHIND,
    CHECKS_FAILING,
    CHECKS_PENDING,

    /** The host allows no method the app knows, or not the chosen one. */
    METHOD,

    /** The host has no answer yet. Not knowing is not a yes. */
    UNKNOWN,
}

/**
 * All blockers for merging the [revision] the user looked at; empty means ready. The host may let an administrator pass
 * its rules, so a rule that says no stops the merge here already.
 */
fun MergeEvidence.blockers(revision: String): Set<MergeBlocker> = when {
    merged -> setOf(MergeBlocker.MERGED)
    !open -> setOf(MergeBlocker.CLOSED)
    else -> buildSet {
        if (draft) add(MergeBlocker.DRAFT)
        if (revision != this@blockers.revision || checks.revision != this@blockers.revision) add(MergeBlocker.NEW_COMMITS)
        if (conflicts == true) add(MergeBlocker.CONFLICTS)
        when (policy) {
            MergePolicy.ALLOWED -> Unit
            MergePolicy.BLOCKED -> add(MergeBlocker.POLICY)
            MergePolicy.BEHIND -> add(MergeBlocker.BEHIND)
            MergePolicy.UNKNOWN -> add(MergeBlocker.UNKNOWN)
        }
        if (conflicts == null) add(MergeBlocker.UNKNOWN)
        when (checks.state) {
            CheckState.FAILING -> add(MergeBlocker.CHECKS_FAILING)
            CheckState.PENDING -> add(MergeBlocker.CHECKS_PENDING)
            // No check at all is not a blocker: many repositories have none. An incomplete list is.
            CheckState.UNKNOWN -> if (!checks.complete) add(MergeBlocker.UNKNOWN)
            CheckState.PASSING -> Unit
        }
        if (methods.isEmpty()) add(MergeBlocker.METHOD)
    }
}

/** What the user is asked to confirm: this pull request, this revision, this method. Show all of it. */
class MergePreview internal constructor(val evidence: MergeEvidence, val method: MergeMethod) {
    /** True when no check says that the revision works; say so next to the button. */
    val unproven: Boolean get() = evidence.checks.state != CheckState.PASSING

    fun confirm(): ConfirmedMerge = ConfirmedMerge(evidence.key, evidence.revision, method)
}

/** Proof that the user confirmed one merge. There is none for several pull requests at once. */
class ConfirmedMerge internal constructor(val key: ReviewKey, val revision: String, val method: MergeMethod)

/** Null when there is a blocker for [revision] or the repository does not allow [method]. */
fun MergeEvidence.prepare(revision: String, method: MergeMethod): MergePreview? =
    if (blockers(revision).isEmpty() && method in methods) MergePreview(this, method) else null

sealed interface MergeResult {
    /** The host was asked afterwards and says that the confirmed revision is merged. */
    data class Merged(val commit: String?) : MergeResult

    /** It changed since the user confirmed. Nothing was sent. */
    data class Blocked(val blockers: Set<MergeBlocker>) : MergeResult

    /** The host said no, or could not be read before. Nothing was merged by this. */
    data class NotMerged(val failure: InboxFailure) : MergeResult

    /** Merged, but not the revision the user confirmed: somebody else did it. */
    data class MergedOther(val revision: String) : MergeResult

    /** No clear answer. Read the evidence again; confirming again is safe, a pull request merges only once. */
    data object Uncertain : MergeResult
}

interface Merger {
    suspend fun merge(confirmed: ConfirmedMerge): MergeResult
}

/** Shows the checks of a review on the board. Checks of another revision change nothing. */
fun Workspace.checked(key: ReviewKey, evidence: CheckEvidence): Workspace {
    val next = copy(
        items = items.map { if (it.key == key && it.revision == evidence.revision) it.copy(checks = evidence.state) else it },
    )
    return if (next.active != null) next else next.copy(selected = next.visible.firstOrNull()?.key, fileIndex = 0)
}
