package dev.pyrlyn.diffhive

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What happens to the next write. */
enum class Fault { NONE, REFUSED, LOST_BEFORE, LOST_AFTER, ERROR_AFTER, GARBAGE_AFTER, CLAIMED }

/**
 * GitHub's pull request 7 of example/atlas on the loopback address, with the real JDK transport in front. It remembers
 * what was written, so a test sees what a user of the real host would see. No test writes to a real host.
 */
class FakeGitHub : AutoCloseable {
    private val threads = Executors.newCachedThreadPool()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    val host = GitHubHost("github.com", "http://127.0.0.1:${server.address.port}")

    var login = "octo"
    var author = "alex"
    var head = "r7"
    var fault = Fault.NONE
    val writes = CopyOnWriteArrayList<String>()
    var written: JsonObject? = null
    val reviews = CopyOnWriteArrayList<JsonObject>()
    val comments = CopyOnWriteArrayList<JsonObject>()
    var merged = false
    var draft = false
    var mergeable: Boolean? = true
    var mergeState = "clean"
    val checkRuns = CopyOnWriteArrayList<String>()
    val statuses = CopyOnWriteArrayList<String>()
    private var ids = 100L

    /** Runs when a write arrives, before it is handled. */
    var onWrite: () -> Unit = {}

    /** Runs when the reviews were looked up, before the answer leaves. */
    var onLook: () -> Unit = {}

    private val pull = "/repos/example/atlas/pulls/7"

    init {
        server.executor = threads
        server.createContext("/") { exchange -> exchange.use { handle(it) } }
        server.start()
    }

    fun api(now: () -> Long) = JdkHttpTransport().let { GitHubApi(host, AccessToken("secret-token"), it, now, it) }

    override fun close() {
        server.stop(0)
        threads.shutdownNow()
    }

    private fun handle(exchange: HttpExchange) {
        val path = exchange.requestURI.path
        if (exchange.requestMethod != "GET") return write(exchange, path)
        when {
            path == "/user" -> exchange.answer(200, """{"login":"$login"}""")
            path == "/repos/example/atlas/pulls" -> exchange.answer(
                200,
                """[{"number":7,"title":"Change 7","body":"Why","head":{"sha":"$head"},"user":{"login":"$author"},
                "base":{"repo":{"name":"atlas","owner":{"login":"example"}}}}]""",
            )
            path == pull -> exchange.answer(
                200,
                """{"title":"Change 7","head":{"sha":"$head"},"base":{"ref":"main"},"user":{"login":"$author"},
                "state":"${if (merged) "closed" else "open"}","merged":$merged,"draft":$draft,"mergeable":$mergeable,
                "mergeable_state":"$mergeState","merge_commit_sha":"m1"}""",
            )
            path == "/repos/example/atlas" ->
                exchange.answer(200, """{"allow_squash_merge":true,"allow_rebase_merge":false,"allow_merge_commit":true}""")
            path == "/repos/example/atlas/commits/$head/check-runs" -> exchange.page(checkRuns, "check_runs")
            path == "/repos/example/atlas/commits/$head/status" -> exchange.page(statuses, "statuses")
            path == "$pull/reviews" -> {
                val rows = JsonArray(reviews.toList()).toString()
                onLook()
                exchange.answer(200, rows)
            }
            path == "$pull/comments" -> exchange.answer(200, JsonArray(comments).toString())
            path.startsWith("$pull/reviews/") -> {
                val id = path.removePrefix("$pull/reviews/").removeSuffix("/comments")
                exchange.answer(200, JsonArray(comments.filter { it.text("pull_request_review_id") == id }).toString())
            }
            else -> exchange.answer(404, "{}")
        }
    }

    private fun write(exchange: HttpExchange, path: String) {
        val body = Json.parseToJsonElement(exchange.requestBody.readBytes().decodeToString()) as JsonObject
        writes += "${exchange.requestMethod} $path"
        written = body
        onWrite()
        val fault = fault
        when (fault) {
            Fault.REFUSED -> return exchange.answer(422, """{"message":"Line could not be resolved"}""")
            Fault.CLAIMED -> return exchange.answer(200, "{}") // says yes and does nothing
            Fault.LOST_BEFORE -> return // closed without an answer
            else -> Unit
        }
        val row = when (path) {
            "$pull/reviews" -> addReview(body)
            "$pull/merge" -> {
                if (merged || body.text("sha") != head) return exchange.answer(409, "{}")
                merged = true
                row("merged" to "true", "sha" to "m1")
            }
            else -> addReply(path, body)
        }
        when (fault) {
            Fault.LOST_AFTER -> return
            Fault.ERROR_AFTER -> exchange.answer(502, "")
            Fault.GARBAGE_AFTER -> exchange.answer(200, "<html>")
            else -> exchange.answer(200, row.toString())
        }
    }

    fun addReview(body: JsonObject, by: String = login): JsonObject {
        val state = mapOf("COMMENT" to "COMMENTED", "APPROVE" to "APPROVED", "REQUEST_CHANGES" to "CHANGES_REQUESTED")
        val id = ++ids
        // The real host stores line ends of its own.
        val stored = body.text("body").orEmpty().replace("\n", "\r\n")
        val row = row("id" to id, "user" to user(by), "body" to stored, "state" to state[body.text("event")], "commit_id" to body.text("commit_id"))
        for (line in (body["comments"] as? JsonArray).orEmpty()) {
            val comment = line as JsonObject
            comments += row(
                "id" to ++ids, "pull_request_review_id" to id, "user" to user(by), "created_at" to "2026-01-01T00:00:00Z",
                "commit_id" to body.text("commit_id"), "path" to comment.text("path"), "body" to comment.text("body"),
                "side" to comment.text("side"), "line" to comment.text("line")!!.toLong(),
            )
        }
        reviews += row
        return row
    }

    private fun addReply(path: String, body: JsonObject): JsonObject {
        val thread = path.removePrefix("$pull/comments/").removeSuffix("/replies").toLong()
        val row = row(
            "id" to ++ids, "user" to user(login), "created_at" to "2026-01-02T00:00:00Z", "commit_id" to head,
            "path" to "a.kt", "body" to body.text("body"), "in_reply_to_id" to thread,
        )
        comments += row
        return row
    }

    private fun user(login: String) = JsonObject(mapOf("login" to JsonPrimitive(login)))

    private fun row(vararg fields: Pair<String, Any?>) = JsonObject(
        fields.associate { (name, value) ->
            name to when (value) {
                is JsonElement -> value
                is Number -> JsonPrimitive(value)
                else -> JsonPrimitive(value as String?)
            }
        },
    )

    /** Two rows a page, so that a list of three needs the next page. */
    private fun HttpExchange.page(rows: List<String>, field: String) {
        val page = requestURI.query.substringAfter("&page=", "1").toInt()
        if (rows.size > page * 2) {
            responseHeaders.add("Link", "<${host.apiRoot}${requestURI.path}?per_page=2&page=${page + 1}>; rel=\"next\"")
        }
        answer(200, """{"total_count":${rows.size},"$field":[${rows.drop((page - 1) * 2).take(2).joinToString(",")}]}""")
    }

    private fun HttpExchange.answer(status: Int, body: String) {
        val bytes = body.toByteArray()
        sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isNotEmpty()) responseBody.write(bytes)
    }
}
