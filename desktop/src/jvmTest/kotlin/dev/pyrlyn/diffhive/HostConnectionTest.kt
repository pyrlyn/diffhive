package dev.pyrlyn.diffhive

import kotlin.test.*
import kotlinx.coroutines.runBlocking

/** GitHub with everything it has. */
class GitHubContractTest : HostContractTest() {
    private val github = FakeGitHub()
    override val atlasHere = atlas
    override val writes get() = github.writes.size
    override val connection = found(runBlocking { connectGitHub(github.api { clock }, store(), { clock }) })

    override fun push(revision: String) { github.head = revision }
    override fun signInAs(login: String) { github.login = login }

    init {
        github.checkRuns += """{"name":"build","status":"completed","conclusion":"success"}"""
    }

    @AfterTest fun stop() = github.close()

    @Test fun gitHubHasEverythingButNestedGroups() = assertEquals(
        HostCapabilities(
            nestedOwners = false, comments = true, verdicts = Verdict.entries.toSet(), lineComments = true, replies = true,
            mergeEvidence = true, merge = true,
        ),
        can,
    )

    @Test fun withoutAWriterOrAStoreThereIsNothingToSend() {
        val readOnly = GitHubApi(github.host, AccessToken("secret-token"), JdkHttpTransport(), { clock })
        val one = found(runBlocking { connectGitHub(readOnly, store(), { clock }) }).capabilities
        assertEquals(can.copy(verdicts = emptySet(), lineComments = false, replies = false, merge = false), one)
        val two = found(runBlocking { connectGitHub(github.api { clock }, null, { clock }) }).capabilities
        assertEquals(can.copy(comments = false, verdicts = emptySet(), lineComments = false, replies = false), two)
    }

    @Test fun anUnexpectedAccountIsNotConnected() = assertEquals(
        HostRead.Failed(InboxFailure.WrongAccount("alex", "octo")),
        runBlocking { connectGitHub(github.api { clock }, store(), { clock }, expectedAccount = "alex") },
    )
}

/** A host that is as unlike GitHub as the contract allows: nested groups, two verdicts, no line comments, no merging. */
class SmallHostContractTest : HostContractTest() {
    private val small = SmallHost()
    override val atlasHere = RepositoryRef("example/tools", "atlas")
    override val writes get() = small.writes
    override val connection = HostConnection(
        small.host, "octo", small, nestedOwners = true,
        reviews = ReviewPart(small, setOf(Verdict.COMMENT, Verdict.APPROVE), lineComments = false, replies = false),
        merges = MergePart(small),
    )

    override fun push(revision: String) { small.head = revision }
    override fun signInAs(login: String) { small.login = login }
}

/** In memory, without any network. It is not an adapter for a real host. */
private class SmallHost : InboxProvider, ReviewSender, MergeEvidenceReader {
    val host = "small.example"
    var login = "octo"
    var head = "r7"
    var writes = 0

    override suspend fun load(repositories: List<RepositoryRef>): InboxResult = InboxResult.Loaded(
        host, login,
        repositories.map {
            val key = ReviewKey(host, login, it.owner, it.name, 7)
            if (it.name != "atlas") RepositoryInbox.Failed(it, InboxFailure.NotFound)
            else RepositoryInbox.Loaded(it, listOf(ReviewItem(key, head, "Change 7", "alex", "", CheckState.UNKNOWN, emptyList())))
        },
    )

    override suspend fun send(confirmed: ConfirmedSubmission): SendResult {
        val submission = confirmed.submission
        return when {
            submission.key.account != login -> SendResult.NotSent(InboxFailure.WrongAccount(submission.key.account, login))
            submission.revision != head -> SendResult.Stale(head)
            else -> SendResult.Sent((++writes).toLong())
        }
    }

    override suspend fun check(key: ReviewKey): SendResult? = null

    override suspend fun evidence(key: ReviewKey): HostRead<MergeEvidence> =
        if (key.account != login) HostRead.Failed(InboxFailure.WrongAccount(key.account, login))
        else HostRead.Found(
            MergeEvidence(
                key, head, "Change 7", "main", open = true, merged = false, draft = false, conflicts = false,
                MergePolicy.ALLOWED, setOf(MergeMethod.MERGE), CheckEvidence(head, emptyList()),
            ),
        )
}

private fun <T> found(answer: HostRead<T>): T = assertIs<HostRead.Found<T>>(answer).value

/** An adapter with a mistake must not reach the window. */
class HostConnectionTest {
    private val atlas = RepositoryRef("example", "atlas")
    private val key = ReviewKey("small.example", "octo", "example", "atlas", 7)

    private fun item(key: ReviewKey) = ReviewItem(key, "r7", "Change", "alex", "", CheckState.UNKNOWN, emptyList())

    private fun inbox(host: String = "small.example", vararg answers: RepositoryInbox) = object : InboxProvider {
        override suspend fun load(repositories: List<RepositoryRef>) = InboxResult.Loaded(host, "octo", answers.toList())
    }

    private fun connection(
        inbox: InboxProvider = inbox(),
        account: String = "octo",
        comments: CommentReader? = null,
        merges: MergePart? = null,
    ) = HostConnection("small.example", account, inbox, comments = comments, merges = merges)

    private fun load(inbox: InboxProvider) = runBlocking { connection(inbox).load(listOf(atlas)) }

    @Test fun answersFromElsewhereAreNotPassedOn() {
        assertIs<InboxResult.Failed>(load(inbox("other.example")))
        for (wrong in listOf(key.copy(host = "other.example"), key.copy(account = "alex"), key.copy(repo = "fern"))) {
            val result = load(inbox("small.example", RepositoryInbox.Loaded(atlas, listOf(item(key), item(wrong)))))
            val answer = assertIs<InboxResult.Loaded>(result).repositories.single()
            assertEquals(InboxFailure.InvalidResponse("a review is from elsewhere"), assertIs<RepositoryInbox.Failed>(answer).failure)
        }
        val other = key.copy(number = 8)
        val comment = RemoteComment(1, "alex", "Hi", "2026-01-01T00:00:00Z", LineAnchor(other, "r7", "a.kt", DiffSide.NEW, 1))
        val evidence = MergeEvidence(
            other, "r7", "", "main", open = true, merged = false, draft = false, conflicts = false,
            MergePolicy.ALLOWED, setOf(MergeMethod.MERGE), CheckEvidence("r7", emptyList()),
        )
        val wrong = connection(comments = { HostRead.Found(listOf(comment)) }, merges = MergePart({ HostRead.Found(evidence) }))
        assertIs<HostRead.Failed>(runBlocking { wrong.comments(key) })
        assertIs<HostRead.Failed>(runBlocking { wrong.evidence(key) })
    }

    @Test fun aMissingAnswerIsNotAnEmptyInbox() {
        val answer = assertIs<InboxResult.Loaded>(load(inbox())).repositories.single()
        assertEquals(InboxFailure.InvalidResponse("there is no answer"), assertIs<RepositoryInbox.Failed>(answer).failure)
    }

    @Test fun theAdapterIsAskedOnceAndOnlyForWhatItsHostCanHave() {
        val asked = mutableListOf<RepositoryRef>()
        val inbox = object : InboxProvider {
            override suspend fun load(repositories: List<RepositoryRef>): InboxResult {
                asked += repositories
                return InboxResult.Loaded("small.example", "octo", repositories.map { RepositoryInbox.Loaded(it, emptyList()) })
            }
        }
        val nested = RepositoryRef("example/team", "app")
        runBlocking { connection(inbox).load(listOf(nested, atlas, RepositoryRef("Example", "Atlas"))) }
        assertEquals(listOf(atlas), asked)
    }

    @Test fun partsMustMakeSense() {
        val sender = SmallHost()
        assertFailsWith<IllegalArgumentException> { ReviewPart(sender, emptySet(), lineComments = false, replies = false) }
        assertFailsWith<IllegalArgumentException> { ReviewPart(sender, emptySet(), lineComments = true, replies = true) }
        assertFailsWith<IllegalArgumentException> { HostConnections(listOf(connection(), connection(account = "Octo"))) }
    }

    @Test fun nestedNamesAreReadOnlyOnRequest() {
        assertNull(RepositoryRef.parse("example/team/app"))
        assertEquals(RepositoryRef("example/team", "app"), RepositoryRef.parse("example/team/app", nestedOwners = true))
        for (bad in listOf("app", "a//app", "a/../app", "/a/app", "a/b/")) assertNull(RepositoryRef.parse(bad, nestedOwners = true), bad)
        assertFailsWith<IllegalArgumentException> { RepositoryRef("example/..", "app") }
    }
}
