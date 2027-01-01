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

enum class WriteMethod { POST, PUT }

/** The only way to change something on a host. It is apart from [HttpTransport], so what only reads cannot write. */
interface HttpWriter {
    /** Sends one request, once, without following redirects. Null means that the host may or may not have done it. */
    suspend fun send(method: WriteMethod, url: String, headers: Map<String, String>, body: String): HttpAnswer?
}

/**
 * One connection to the REST API. It keeps the rate limit for everything that uses it: after the host reported an
 * exhausted limit, nothing is sent until the reported time.
 */
class GitHubApi(
    val host: GitHubHost,
    private val token: AccessToken,
    private val transport: HttpTransport,
    private val now: () -> Long,
    private val writer: HttpWriter? = null,
) {
    private var blockedUntil: Long? = null

    val canWrite: Boolean get() = writer != null

    sealed interface Read<out T> {
        class Found<T>(val value: T, internal val next: String? = null) : Read<T>
        class Failed(val failure: InboxFailure) : Read<Nothing>
    }

    /** [truncated] means that the host has more rows than were read. */
    class Rows(val rows: List<JsonElement>, val truncated: Boolean)

    sealed interface Write {
        class Done(val json: JsonElement) : Write

        /** The host answered that it did nothing. */
        class Refused(val failure: InboxFailure) : Write

        /** No answer, or one that does not say what happened. */
        data object Unknown : Write
    }

    /** [path] starts with a slash and is below the API root. */
    suspend fun get(path: String): Read<JsonElement> = read(host.apiRoot + path)

    /** The login the token belongs to; a failure when it is not [expected]. */
    suspend fun account(expected: String? = null): Read<String> = when (val answer = get("/user")) {
        is Read.Failed -> answer
        is Read.Found -> {
            val login = (answer.value as? JsonObject)?.text("login")
            when {
                login == null -> Read.Failed(InboxFailure.InvalidResponse("the account has no login"))
                expected != null && !expected.equals(login, ignoreCase = true) ->
                    Read.Failed(InboxFailure.WrongAccount(expected, login))
                else -> Read.Found(login)
            }
        }
    }

    /**
     * All pages of a list up to [maxPages]. A partial list would look complete, so a failure on any page fails it.
     * [field] names the list when a page is an object around it.
     */
    suspend fun list(path: String, maxPages: Int = 10, field: String? = null): Read<Rows> {
        val rows = mutableListOf<JsonElement>()
        var url: String? = host.apiRoot + path
        var pages = 0
        while (url != null && pages < maxPages) {
            val page = when (val answer = read(url)) {
                is Read.Failed -> return answer
                is Read.Found -> answer
            }
            val list = (if (field == null) page.value else (page.value as? JsonObject)?.get(field)) as? JsonArray
                ?: return Read.Failed(InboxFailure.InvalidResponse("the answer is not a list"))
            rows.addAll(list)
            // The token goes with every request, so a next page anywhere else is refused.
            if (page.next != null && !page.next.startsWith("${host.apiRoot}/")) {
                return Read.Failed(InboxFailure.InvalidResponse("the next page is outside the API"))
            }
            url = page.next
            pages++
        }
        return Read.Found(Rows(rows, truncated = url != null))
    }

    private suspend fun read(url: String): Read<JsonElement> {
        limitFailure()?.let { return Read.Failed(it) }
        val answer = transport.get(url, headers()) ?: return Read.Failed(InboxFailure.Unreachable)
        rememberLimit(answer)
        if (answer.status != 200) return Read.Failed(failure(answer.status))
        val json = parsed(answer.body) ?: return Read.Failed(InboxFailure.InvalidResponse("the answer is not JSON"))
        return Read.Found(json, nextLink(answer.headers["link"]))
    }

    /** Sends [body] once. It is never repeated here, whatever the answer. */
    suspend fun write(method: WriteMethod, path: String, body: JsonObject): Write {
        val writer = writer ?: return Write.Refused(InboxFailure.Forbidden)
        limitFailure()?.let { return Write.Refused(it) }
        val headers = headers() + ("Content-Type" to "application/json")
        val answer = writer.send(method, host.apiRoot + path, headers, body.toString()) ?: return Write.Unknown
        rememberLimit(answer)
        return when (answer.status) {
            in 200..299 -> parsed(answer.body)?.let { Write.Done(it) } ?: Write.Unknown
            // A proxy answers 408 when it stopped waiting for the host.
            408 -> Write.Unknown
            in 300..499 -> Write.Refused(failure(answer.status))
            else -> Write.Unknown
        }
    }

    private fun headers() = mapOf(
        "Accept" to "application/vnd.github+json",
        "Authorization" to token.authorization,
        "User-Agent" to "diffhive",
        "X-GitHub-Api-Version" to "2022-11-28",
    )

    private fun parsed(body: String): JsonElement? = try {
        Json.parseToJsonElement(body)
    } catch (_: SerializationException) {
        null
    }

    private fun limitFailure(): InboxFailure? {
        val until = blockedUntil ?: return null
        if (now() < until) return InboxFailure.RateLimited(until)
        blockedUntil = null
        return null
    }

    private fun failure(status: Int): InboxFailure = when (status) {
        401 -> InboxFailure.Unauthorized
        403, 429 -> blockedUntil?.let { InboxFailure.RateLimited(it) } ?: InboxFailure.Forbidden
        404 -> InboxFailure.NotFound
        301, 302, 307, 308 -> InboxFailure.Moved
        else -> InboxFailure.InvalidResponse("HTTP $status")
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

internal fun JsonObject.text(name: String): String? =
    (this[name] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

/** The `rel="next"` target of a `Link` header, or null on the last page. */
internal fun nextLink(header: String?): String? =
    header?.let { LINK.findAll(it) }?.firstOrNull { it.groupValues[2] == "next" }?.groupValues?.get(1)

private val LINK = Regex("<([^>]*)>\\s*;\\s*rel=\"([^\"]*)\"")
