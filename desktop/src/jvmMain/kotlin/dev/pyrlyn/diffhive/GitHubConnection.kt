package dev.pyrlyn.diffhive

import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Reads and writes over the JDK client; whoever gets it as an [HttpTransport] can only read. Redirects are never followed: the request carries the token, and
 * only the provider knows which addresses belong to the host.
 */
internal class JdkHttpTransport(private val timeout: Duration = Duration.ofSeconds(60)) : HttpTransport, HttpWriter {
    private val client = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(15))
        .followRedirects(HttpClient.Redirect.NEVER)
        .build()

    override suspend fun get(url: String, headers: Map<String, String>): HttpAnswer? =
        answer(HttpRequest.newBuilder(URI.create(url)).GET(), headers)

    override suspend fun send(method: WriteMethod, url: String, headers: Map<String, String>, body: String): HttpAnswer? =
        answer(HttpRequest.newBuilder(URI.create(url)).method(method.name, HttpRequest.BodyPublishers.ofString(body)), headers)

    private suspend fun answer(request: HttpRequest.Builder, headers: Map<String, String>): HttpAnswer? {
        headers.forEach { (name, value) -> request.header(name, value) }
        val response = try {
            withTimeoutOrNull(timeout.toMillis()) {
                client.sendAsync(request.build(), HttpResponse.BodyHandlers.ofString()).await()
            }
        } catch (_: IOException) {
            null
        } ?: return null
        val answered = response.headers().map().entries.associate { (name, values) ->
            name.lowercase() to values.joinToString(", ")
        }
        return HttpAnswer(response.statusCode(), answered, response.body())
    }
}

/** A provider and the repositories it may read. */
internal class InboxConnection(val provider: InboxProvider, val repositories: List<RepositoryRef>)

/**
 * The connection is opt-in and comes from the environment of the process. The token is not stored:
 * secure local storage is a separate task.
 */
internal sealed interface GitHubSettings {
    /** Nothing is configured: the offline preview on fixtures. */
    data object Off : GitHubSettings

    /** Something is configured but not usable. [reason] names a variable, never a value. */
    data class Invalid(val reason: String) : GitHubSettings

    class Ready(
        val host: GitHubHost,
        val token: AccessToken,
        val account: String?,
        val repositories: List<RepositoryRef>,
    ) : GitHubSettings {
        fun connect(): InboxConnection = InboxConnection(
            GitHubInboxProvider(GitHubApi(host, token, JdkHttpTransport(), { System.currentTimeMillis() / 1000 }), account),
            repositories,
        )
    }

    companion object {
        const val TOKEN = "DIFFHIVE_GITHUB_TOKEN"
        const val REPOSITORIES = "DIFFHIVE_GITHUB_REPOSITORIES"
        const val ACCOUNT = "DIFFHIVE_GITHUB_ACCOUNT"
        const val HOST = "DIFFHIVE_GITHUB_HOST"

        fun read(environment: Map<String, String>): GitHubSettings {
            val values = listOf(TOKEN, REPOSITORIES, ACCOUNT, HOST)
                .associateWith { environment[it]?.trim().orEmpty() }.filterValues { it.isNotEmpty() }
            if (values.isEmpty()) return Off
            val token = values[TOKEN] ?: return Invalid("$TOKEN is not set")
            val names = values[REPOSITORIES]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
            if (names.isEmpty()) return Invalid("$REPOSITORIES is not set")
            val repositories = names.map {
                RepositoryRef.parse(it) ?: return Invalid("$REPOSITORIES must be a list like owner/name,owner/other")
            }
            val host = values[HOST]?.let {
                GitHubHost.parse(it) ?: return Invalid("$HOST must be a host name like github.com")
            } ?: GitHubHost.DOT_COM
            val access = runCatching { AccessToken(token) }.getOrNull() ?: return Invalid("$TOKEN has invalid characters")
            return Ready(host, access, values[ACCOUNT], repositories)
        }
    }
}
