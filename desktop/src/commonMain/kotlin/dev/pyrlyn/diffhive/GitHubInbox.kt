package dev.pyrlyn.diffhive

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Reads the open pull requests of selected GitHub repositories.
 *
 * Every load first asks which account the token belongs to, because that account is part of each
 * [ReviewKey]. It stops as soon as the host reports an exhausted rate limit, and later loads send
 * nothing until the reported time has passed.
 */
class GitHubInboxProvider(
    private val api: GitHubApi,
    private val expectedAccount: String? = null,
    private val maxPages: Int = 10,
) : InboxProvider {
    private val host get() = api.host

    override suspend fun load(repositories: List<RepositoryRef>): InboxResult {
        val account = when (val answer = api.account(expectedAccount)) {
            is GitHubApi.Read.Failed -> return InboxResult.Failed(answer.failure)
            is GitHubApi.Read.Found -> answer.value
        }
        val answers = mutableListOf<RepositoryInbox>()
        var stopped: InboxFailure? = null
        for (repository in repositories.distinctBy { it.display.lowercase() }) {
            val answer = stopped?.let { RepositoryInbox.Failed(repository, it) } ?: loadRepository(repository, account)
            if (answer is RepositoryInbox.Failed && answer.failure.stopsLoad) stopped = answer.failure
            answers += answer
        }
        return InboxResult.Loaded(host.name, account, answers)
    }

    /** A partial list would look complete, so a failure on any page fails the repository. */
    private suspend fun loadRepository(repository: RepositoryRef, account: String): RepositoryInbox {
        // An owner with a slash would change the address of the request.
        if (repository.nested) return RepositoryInbox.Failed(repository, InboxFailure.Unsupported)
        val list = when (
            val answer = api.list(
                "/repos/${repository.owner}/${repository.name}/pulls?state=open&sort=created&direction=desc&per_page=100",
                maxPages,
            )
        ) {
            is GitHubApi.Read.Failed -> return RepositoryInbox.Failed(repository, answer.failure)
            is GitHubApi.Read.Found -> answer.value
        }
        val items = list.rows.map {
            reviewItem(it, repository, account) ?: return repository.invalid("a pull request misses a required field")
        }
        // A pull request opened between two pages moves the last row of one page to the next.
        return RepositoryInbox.Loaded(repository, items.distinctBy { it.key }, truncated = list.truncated)
    }

    private fun reviewItem(row: JsonElement, repository: RepositoryRef, account: String): ReviewItem? {
        val pull = row as? JsonObject ?: return null
        val base = (pull["base"] as? JsonObject)?.get("repo") as? JsonObject ?: return null
        val owner = (base["owner"] as? JsonObject)?.text("login") ?: return null
        val name = base.text("name") ?: return null
        if (!repository.isSame(owner, name)) return null
        val number = pull.text("number")?.toIntOrNull()?.takeIf { it > 0 } ?: return null
        return ReviewItem(
            key = ReviewKey(host.name, account, owner, name, number),
            revision = (pull["head"] as? JsonObject)?.text("sha") ?: return null,
            title = pull.text("title") ?: return null,
            // GitHub shows the author of a deleted account as "ghost".
            author = (pull["user"] as? JsonObject)?.text("login") ?: "ghost",
            summary = pull.text("body").orEmpty(),
            checks = CheckState.UNKNOWN,
            files = emptyList(),
        )
    }
}

private val InboxFailure.stopsLoad: Boolean
    get() = this is InboxFailure.Unauthorized || this is InboxFailure.RateLimited || this is InboxFailure.Unreachable

private fun RepositoryRef.invalid(reason: String) = RepositoryInbox.Failed(this, InboxFailure.InvalidResponse(reason))
