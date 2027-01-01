package dev.pyrlyn.diffhive

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.*
import kotlinx.coroutines.runBlocking

/**
 * The provider against a local HTTP server that plays the API, through the real JDK transport.
 * No test reaches the network.
 */
class GitHubInboxTest {
    private class Seen(val method: String, val target: String, val authorization: String?)
    private class Reply(val status: Int, val body: String = "", val headers: Map<String, String> = emptyMap())

    private val seen = CopyOnWriteArrayList<Seen>()
    private val replies = mutableMapOf<String, Reply>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val root get() = "http://127.0.0.1:${server.address.port}"
    private var clock = 1_000L

    private val atlas = RepositoryRef("example", "atlas")
    private val fern = RepositoryRef("example", "fern")

    @BeforeTest fun start() {
        server.createContext("/") { exchange ->
            val target = exchange.requestURI.toString()
            seen += Seen(exchange.requestMethod, target, exchange.requestHeaders.getFirst("Authorization"))
            val reply = replies[target] ?: replies[exchange.requestURI.path] ?: Reply(404, "{}")
            reply.headers.forEach { (name, value) -> exchange.responseHeaders.add(name, value) }
            val body = reply.body.toByteArray()
            exchange.sendResponseHeaders(reply.status, if (body.isEmpty()) -1 else body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        replies["/user"] = Reply(200, """{"login":"octo"}""")
    }

    @AfterTest fun stop() = server.stop(0)

    private fun provider(account: String? = null, maxPages: Int = 10) = GitHubInboxProvider(
        GitHubApi(GitHubHost("github.com", root), AccessToken("secret-token"), JdkHttpTransport(), { clock }), account, maxPages,
    )

    private fun load(vararg repositories: RepositoryRef, from: GitHubInboxProvider = provider()) =
        runBlocking { from.load(repositories.toList()) }

    private fun answers(result: InboxResult) = assertIs<InboxResult.Loaded>(result).repositories
    private fun failure(answer: RepositoryInbox) = assertIs<RepositoryInbox.Failed>(answer).failure

    private fun pull(
        number: Int, repository: RepositoryRef = atlas,
        user: String = """{"login":"alex"}""", body: String = "\"Why\"", head: String = """{"sha":"sha$number"}""",
    ) = """{"number":$number,"title":"Change $number","user":$user,"body":$body,"head":$head,
        "base":{"repo":{"name":"${repository.name}","owner":{"login":"${repository.owner}"}}}}"""

    private fun pulls(repository: RepositoryRef) = "/repos/${repository.display}/pulls"

    @Test fun readsOpenPullRequestsOfSelectedRepositoriesOnly() {
        replies[pulls(atlas)] = Reply(200, "[${pull(2)},${pull(1)}]")
        replies[pulls(fern)] = Reply(200, "[]")
        val result = assertIs<InboxResult.Loaded>(load(atlas, fern, RepositoryRef("Example", "ATLAS")))
        assertEquals("github.com" to "octo", result.host to result.account)
        val first = assertIs<RepositoryInbox.Loaded>(result.repositories[0]).items.first()
        assertEquals(ReviewKey("github.com", "octo", "example", "atlas", 2), first.key)
        assertEquals(listOf("sha2", "Change 2", "alex", "Why"), listOf(first.revision, first.title, first.author, first.summary))
        assertEquals(CheckState.UNKNOWN, first.checks)
        assertEquals(listOf(atlas, fern), result.repositories.map { it.repository })
        assertEquals(listOf("/user", pulls(atlas), pulls(fern)), seen.map { it.target.substringBefore('?') })
        assertTrue(seen.drop(1).all { "state=open" in it.target && "per_page=100" in it.target })
        assertTrue(seen.all { it.method == "GET" && it.authorization == "Bearer secret-token" })
    }

    @Test fun missingAuthorAndBodyAreNotAnError() {
        replies[pulls(atlas)] = Reply(200, "[${pull(1, user = "null", body = "null")}]")
        val item = assertIs<RepositoryInbox.Loaded>(answers(load(atlas)).single()).items.single()
        assertEquals("ghost" to "", item.author to item.summary)
    }

    @Test fun followsNextPagesAndDropsRepeatedRows() {
        replies[pulls(atlas)] = Reply(200, "[${pull(3)},${pull(2)}]", mapOf(
            "Link" to "<$root/repositories/1/pulls?page=2>; rel=\"next\", <$root/repositories/1/pulls?page=2>; rel=\"last\""))
        replies["/repositories/1/pulls?page=2"] = Reply(200, "[${pull(2)},${pull(1)}]", mapOf(
            "Link" to "<$root/repositories/1/pulls?page=1>; rel=\"prev\""))
        val inbox = assertIs<RepositoryInbox.Loaded>(answers(load(atlas)).single())
        assertEquals(listOf(3, 2, 1), inbox.items.map { it.key.number })
        assertFalse(inbox.truncated)
    }

    @Test fun pageLimitIsReportedAsTruncated() {
        replies[pulls(atlas)] = Reply(200, "[${pull(3)}]", mapOf("Link" to "<$root/more>; rel=\"next\""))
        val inbox = assertIs<RepositoryInbox.Loaded>(answers(load(atlas, from = provider(maxPages = 1))).single())
        assertTrue(inbox.truncated)
        assertEquals(2, seen.size)
    }

    @Test fun failureOnALaterPageFailsTheRepository() {
        replies[pulls(atlas)] = Reply(200, "[${pull(3)}]", mapOf("Link" to "<$root/more>; rel=\"next\""))
        replies["/more"] = Reply(500, "{}")
        assertEquals(InboxFailure.InvalidResponse("HTTP 500"), failure(answers(load(atlas)).single()))
    }

    @Test fun tokenIsNotSentToANextPageOrRedirectOutsideTheApi() {
        val other = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val leaked = CopyOnWriteArrayList<String>()
        other.createContext("/") { exchange ->
            leaked += exchange.requestURI.toString()
            exchange.sendResponseHeaders(200, -1)
            exchange.close()
        }
        other.start()
        try {
            val elsewhere = "http://127.0.0.1:${other.address.port}/pulls"
            replies[pulls(atlas)] = Reply(200, "[]", mapOf("Link" to "<$elsewhere>; rel=\"next\""))
            replies[pulls(fern)] = Reply(301, "{}", mapOf("Location" to elsewhere))
            val (first, second) = answers(load(atlas, fern))
            assertIs<InboxFailure.InvalidResponse>(failure(first))
            assertEquals(InboxFailure.Moved, failure(second))
            assertEquals(emptyList<String>(), leaked.toList())
        } finally {
            other.stop(0)
        }
    }

    @Test fun anotherAccountIsRefusedBeforeAnyRepositoryIsRead() {
        replies[pulls(atlas)] = Reply(200, "[]")
        val result = load(atlas, from = provider(account = "someone"))
        assertEquals(InboxResult.Failed(InboxFailure.WrongAccount("someone", "octo")), result)
        assertEquals(listOf("/user"), seen.map { it.target })
        assertIs<InboxResult.Loaded>(load(atlas, from = provider(account = "Octo")))
    }

    @Test fun refusedTokenReadsNoRepository() {
        replies["/user"] = Reply(401, "{}")
        assertEquals(InboxResult.Failed(InboxFailure.Unauthorized), load(atlas))
        assertEquals(1, seen.size)
    }

    @Test fun oneFailingRepositoryDoesNotHideTheOthers() {
        replies[pulls(atlas)] = Reply(403, """{"message":"Resource not accessible"}""")
        replies[pulls(fern)] = Reply(200, "[${pull(1, fern)}]")
        val (first, second, third) = answers(load(atlas, fern, RepositoryRef("example", "gone")))
        assertEquals(InboxFailure.Forbidden, failure(first))
        assertEquals(1, assertIs<RepositoryInbox.Loaded>(second).items.size)
        assertEquals(InboxFailure.NotFound, failure(third))
    }

    @Test fun rowsOfAnotherRepositoryOrWithoutRequiredFieldsAreRefused() {
        val broken = listOf(pull(1, fern), pull(0), pull(1, head = "{}"), pull(1, head = "null"), "7")
        for (row in broken) {
            replies[pulls(atlas)] = Reply(200, "[$row]")
            assertIs<InboxFailure.InvalidResponse>(failure(answers(load(atlas)).single()), row)
        }
        for (body in listOf("{}", "not json", "")) {
            replies[pulls(atlas)] = Reply(200, body)
            assertIs<InboxFailure.InvalidResponse>(failure(answers(load(atlas)).single()), body)
        }
    }

    @Test fun exhaustedQuotaStopsTheLoadUntilItsResetTime() {
        val spent = mapOf("X-RateLimit-Remaining" to "0", "X-RateLimit-Reset" to "1500")
        replies[pulls(atlas)] = Reply(403, """{"message":"API rate limit exceeded"}""", spent)
        replies[pulls(fern)] = Reply(200, "[]")
        val provider = provider()
        val limited = InboxFailure.RateLimited(1500)
        assertEquals(listOf<InboxFailure>(limited, limited), answers(load(atlas, fern, from = provider)).map(::failure))
        assertEquals(2, seen.size)
        clock = 1499
        assertEquals(InboxResult.Failed(limited), load(fern, from = provider))
        assertEquals(2, seen.size)
        clock = 1500
        assertIs<RepositoryInbox.Loaded>(answers(load(fern, from = provider)).single())
    }

    @Test fun lastAllowedRequestStillCounts() {
        replies[pulls(atlas)] = Reply(200, "[${pull(1)}]", mapOf("X-RateLimit-Remaining" to "0", "X-RateLimit-Reset" to "1500"))
        val (first, second) = answers(load(atlas, fern))
        assertEquals(1, assertIs<RepositoryInbox.Loaded>(first).items.size)
        assertEquals(InboxFailure.RateLimited(1500), failure(second))
        assertEquals(2, seen.size)
    }

    @Test fun secondaryLimitWaitsAsToldOrAtLeastAMinute() {
        replies[pulls(atlas)] = Reply(429, "{}", mapOf("Retry-After" to "30"))
        assertEquals(InboxFailure.RateLimited(1030), failure(answers(load(atlas)).single()))
        replies[pulls(atlas)] = Reply(403, """{"message":"You have exceeded a secondary rate limit"}""")
        assertEquals(InboxFailure.RateLimited(1060), failure(answers(load(atlas)).single()))
    }

    @Test fun closedPortIsUnreachable() {
        server.stop(0)
        assertEquals(InboxResult.Failed(InboxFailure.Unreachable), load(atlas))
    }
}
