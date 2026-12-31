package dev.pyrlyn.diffhive

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A credential that never appears in logs, errors or data class output. */
class AccessToken(private val value: String) {
    init {
        require(value.isNotEmpty() && value.all { it in '!'..'~' }) { "The access token has invalid characters" }
    }

    internal val authorization: String get() = "Bearer $value"
    override fun toString(): String = "AccessToken(redacted)"
}

/** The only operation a provider can use: there is no way to express a write. */
interface HttpTransport {
    /** Sends one GET without following redirects. Null means that no complete answer arrived. */
    suspend fun get(url: String, headers: Map<String, String>): HttpAnswer?
}

/** [headers] has lowercase names. */
data class HttpAnswer(val status: Int, val headers: Map<String, String>, val body: String)

/** A host name and the API root that belongs to it; the token is sent only below [apiRoot]. */
data class GitHubHost(val name: String, val apiRoot: String) {
    companion object {
        val DOT_COM = GitHubHost("github.com", "https://api.github.com")

        /** `github.com` or the name of a GitHub Enterprise Server; no scheme, path or credentials. */
        fun parse(text: String): GitHubHost? {
            val name = text.trim().lowercase()
            if (name == DOT_COM.name) return DOT_COM
            val valid = HOST_NAME.matches(name)
            return if (valid) GitHubHost(name, "https://$name/api/v3") else null
        }

        private val HOST_NAME = Regex("[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+(:[0-9]{1,5})?")
    }
}

/**
 * Reads the open pull requests of selected GitHub repositories.
 *
 * Every load first asks which account the token belongs to, because that account is part of each
 * [ReviewKey]. It stops as soon as the host reports an exhausted rate limit, and later loads send
 * nothing until the reported time has passed.
 */
class GitHubInboxProvider(
    private val host: GitHubHost,
    private val token: AccessToken,
    private val transport: HttpTransport,
    private val now: () -> Long,
    private val expectedAccount: String? = null,
    private val maxPages: Int = 10,
) : InboxProvider {
    private var blockedUntil: Long? = null

    override suspend fun load(repositories: List<RepositoryRef>): InboxResult {
        val account = when (val answer = read("${host.apiRoot}/user")) {
            is Read.Failed -> return InboxResult.Failed(answer.failure)
            is Read.Page -> (answer.json as? JsonObject)?.text("login")
                ?: return InboxResult.Failed(InboxFailure.InvalidResponse("the account has no login"))
        }
        if (expectedAccount != null && !expectedAccount.equals(account, ignoreCase = true)) {
            return InboxResult.Failed(InboxFailure.WrongAccount(expectedAccount, account))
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
        val items = mutableListOf<ReviewItem>()
        var url: String? = "${host.apiRoot}/repos/${repository.owner}/${repository.name}/pulls" +
            "?state=open&sort=created&direction=desc&per_page=100"
        var pages = 0
        while (url != null && pages < maxPages) {
            val page = when (val answer = read(url)) {
                is Read.Failed -> return RepositoryInbox.Failed(repository, answer.failure)
                is Read.Page -> answer
            }
            val rows = page.json as? JsonArray ?: return repository.invalid("the pull request list is not a list")
            for (row in rows) {
                items += reviewItem(row, repository, account)
                    ?: return repository.invalid("a pull request misses a required field")
            }
            // The token goes with every request, so a next page anywhere else is refused.
            if (page.next != null && !page.next.startsWith("${host.apiRoot}/")) {
                return repository.invalid("the next page is outside the API")
            }
            url = page.next
            pages++
        }
        // A pull request opened between two pages moves the last row of one page to the next.
        return RepositoryInbox.Loaded(repository, items.distinctBy { it.key }, truncated = url != null)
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

    private sealed interface Read {
        class Page(val json: JsonElement, val next: String?) : Read
        class Failed(val failure: InboxFailure) : Read
    }

    private suspend fun read(url: String): Read {
        blockedUntil?.let { until ->
            if (now() < until) return Read.Failed(InboxFailure.RateLimited(until))
            blockedUntil = null
        }
        val answer = transport.get(
            url,
            mapOf(
                "Accept" to "application/vnd.github+json",
                "Authorization" to token.authorization,
                "User-Agent" to "diffhive",
                "X-GitHub-Api-Version" to "2022-11-28",
            ),
        ) ?: return Read.Failed(InboxFailure.Unreachable)
        rememberLimit(answer)
        return when (answer.status) {
            200 -> try {
                Read.Page(Json.parseToJsonElement(answer.body), nextLink(answer.headers["link"]))
            } catch (_: SerializationException) {
                Read.Failed(InboxFailure.InvalidResponse("the answer is not JSON"))
            }
            401 -> Read.Failed(InboxFailure.Unauthorized)
            403, 429 -> Read.Failed(blockedUntil?.let { InboxFailure.RateLimited(it) } ?: InboxFailure.Forbidden)
            404 -> Read.Failed(InboxFailure.NotFound)
            301, 302, 307, 308 -> Read.Failed(InboxFailure.Moved)
            else -> Read.Failed(InboxFailure.InvalidResponse("HTTP ${answer.status}"))
        }
    }

    /**
     * The order follows GitHub's rate limit documentation: `retry-after`, then an exhausted quota and
     * its reset time, then at least one minute for a limit reported without a time.
     */
    private fun rememberLimit(answer: HttpAnswer) {
        val limited = answer.status == 429 ||
            (answer.status == 403 && answer.body.contains("rate limit", ignoreCase = true))
        val refused = answer.status == 429 || answer.status == 403
        val retryAfter = answer.headers["retry-after"]?.trim()?.toLongOrNull()?.takeIf { refused && it >= 0 }
        val reset = answer.headers["x-ratelimit-reset"]?.trim()?.toLongOrNull()
            ?.takeIf { answer.headers["x-ratelimit-remaining"]?.trim() == "0" }
        blockedUntil = when {
            retryAfter != null -> now() + retryAfter
            reset != null -> reset
            limited -> now() + 60
            else -> null
        }
    }
}

private val InboxFailure.stopsLoad: Boolean
    get() = this is InboxFailure.Unauthorized || this is InboxFailure.RateLimited || this is InboxFailure.Unreachable

private fun RepositoryRef.invalid(reason: String) = RepositoryInbox.Failed(this, InboxFailure.InvalidResponse(reason))

private fun JsonObject.text(name: String): String? =
    (this[name] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

/** The `rel="next"` target of a `Link` header, or null on the last page. */
internal fun nextLink(header: String?): String? =
    header?.let { LINK.findAll(it) }?.firstOrNull { it.groupValues[2] == "next" }?.groupValues?.get(1)

private val LINK = Regex("<([^>]*)>\\s*;\\s*rel=\"([^\"]*)\"")
