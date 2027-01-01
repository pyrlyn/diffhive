package dev.pyrlyn.diffhive

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Reads the checks and the merge rules of one GitHub pull request, and merges it when the user confirmed that. */
class GitHubMerge(private val api: GitHubApi) : Merger {
    suspend fun evidence(key: ReviewKey): GitHubApi.Read<MergeEvidence> {
        require(key.host == api.host.name) { "The review is on another host" }
        (api.account(key.account) as? GitHubApi.Read.Failed)?.let { return it }
        val pull = when (val answer = pull(key)) {
            is GitHubApi.Read.Failed -> return answer
            is GitHubApi.Read.Found -> answer.value
        }
        val repository = when (val answer = api.get("/repos/${key.owner}/${key.repo}")) {
            is GitHubApi.Read.Failed -> return answer
            is GitHubApi.Read.Found -> answer.value as? JsonObject ?: return invalid("the repository is not an object")
        }
        val revision = pull.head ?: return invalid("the pull request has no head")
        val checks = when (val answer = checks(key, revision)) {
            is GitHubApi.Read.Failed -> return answer
            is GitHubApi.Read.Found -> answer.value
        }
        return GitHubApi.Read.Found(
            MergeEvidence(
                key = key,
                revision = revision,
                title = pull.text("title").orEmpty(),
                base = pull.child("base")?.text("ref") ?: return invalid("the pull request has no base"),
                open = pull.text("state") == "open",
                merged = pull.text("merged") == "true",
                // A missing field must not read as "no draft".
                draft = pull.text("draft") != "false",
                conflicts = when (pull.text("mergeable")) {
                    "true" -> false
                    "false" -> true
                    else -> null
                },
                policy = policyOf(pull.text("mergeable_state")),
                methods = MergeMethod.entries.filter { repository.text(it.setting) == "true" }.toSet(),
                checks = checks,
            ),
        )
    }

    /** The check runs and the older commit statuses of one commit; a repository may use both. */
    suspend fun checks(key: ReviewKey, revision: String): GitHubApi.Read<CheckEvidence> {
        val commit = "/repos/${key.owner}/${key.repo}/commits/$revision"
        val runs = when (val answer = api.list("$commit/check-runs?filter=latest&per_page=100", field = "check_runs")) {
            is GitHubApi.Read.Failed -> return answer
            is GitHubApi.Read.Found -> answer.value
        }
        val statuses = when (val answer = api.list("$commit/status?per_page=100", field = "statuses")) {
            is GitHubApi.Read.Failed -> return answer
            is GitHubApi.Read.Found -> answer.value
        }
        val results = runs.rows.map(::runOf) + statuses.rows.map(::statusOf)
        return GitHubApi.Read.Found(CheckEvidence(revision, results, complete = !runs.truncated && !statuses.truncated))
    }

    /**
     * Reads everything again, sends one request for the exact revision, and believes only what the pull request says
     * afterwards. Repeating it does no harm: GitHub merges a pull request once and refuses another revision.
     */
    override suspend fun merge(confirmed: ConfirmedMerge): MergeResult {
        val before = when (val answer = evidence(confirmed.key)) {
            is GitHubApi.Read.Failed -> return MergeResult.NotMerged(answer.failure)
            is GitHubApi.Read.Found -> answer.value
        }
        val blockers = before.blockers(confirmed.revision)
        if (blockers.isNotEmpty()) return MergeResult.Blocked(blockers)
        if (confirmed.method !in before.methods) return MergeResult.Blocked(setOf(MergeBlocker.METHOD))
        val answer = api.write(
            WriteMethod.PUT, "${confirmed.key.pull}/merge",
            buildJsonObject {
                put("sha", confirmed.revision)
                put("merge_method", confirmed.method.name.lowercase())
            },
        )
        val after = (pull(confirmed.key) as? GitHubApi.Read.Found)?.value
        return when {
            after?.text("merged") == "true" -> {
                val head = after.head
                if (head == confirmed.revision) MergeResult.Merged(after.text("merge_commit_sha")) else MergeResult.MergedOther(head.orEmpty())
            }
            answer is GitHubApi.Write.Refused -> MergeResult.NotMerged(answer.failure)
            else -> MergeResult.Uncertain
        }
    }

    private suspend fun pull(key: ReviewKey): GitHubApi.Read<JsonObject> = when (val answer = api.get(key.pull)) {
        is GitHubApi.Read.Failed -> answer
        is GitHubApi.Read.Found ->
            (answer.value as? JsonObject)?.let { GitHubApi.Read.Found(it) } ?: invalid("the pull request is not an object")
    }

    private fun invalid(reason: String) = GitHubApi.Read.Failed(InboxFailure.InvalidResponse(reason))

    private fun runOf(row: JsonElement): CheckResult {
        val run = row as? JsonObject
        val detail = (if (run?.text("status") == "completed") run.text("conclusion") else run?.text("status")).orEmpty()
        val state = when (detail) {
            "success" -> CheckState.PASSING
            "failure", "timed_out", "cancelled", "action_required", "startup_failure" -> CheckState.FAILING
            "queued", "in_progress", "waiting", "requested", "pending" -> CheckState.PENDING
            // "neutral", "skipped" and "stale" say nothing about the revision, and a new word is not a pass.
            else -> CheckState.UNKNOWN
        }
        return CheckResult(run?.text("name").orEmpty(), state, detail)
    }

    private fun statusOf(row: JsonElement): CheckResult {
        val status = row as? JsonObject
        val detail = status?.text("state").orEmpty()
        val state = when (detail) {
            "success" -> CheckState.PASSING
            "failure", "error" -> CheckState.FAILING
            "pending" -> CheckState.PENDING
            else -> CheckState.UNKNOWN
        }
        return CheckResult(status?.text("context").orEmpty(), state, detail)
    }

    private fun policyOf(state: String?): MergePolicy = when (state) {
        // "unstable": only checks that are not required are open or failed; [CheckEvidence] has them.
        "clean", "unstable", "has_hooks" -> MergePolicy.ALLOWED
        // "dirty" and "draft" have fields of their own, but are a no as well.
        "blocked", "dirty", "draft" -> MergePolicy.BLOCKED
        "behind" -> MergePolicy.BEHIND
        else -> MergePolicy.UNKNOWN
    }
}

private val JsonObject.head: String? get() = child("head")?.text("sha")

private val MergeMethod.setting: String
    get() = when (this) {
        MergeMethod.MERGE -> "allow_merge_commit"
        MergeMethod.SQUASH -> "allow_squash_merge"
        MergeMethod.REBASE -> "allow_rebase_merge"
    }
