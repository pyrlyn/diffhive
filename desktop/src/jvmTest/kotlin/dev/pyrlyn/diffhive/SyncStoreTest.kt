package dev.pyrlyn.diffhive

import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import kotlin.random.Random
import kotlin.test.*

private class Offline : Exception()

/**
 * A sync server in memory with the rules of `docs/sync-contract.md`: one log for each sync account, one version number
 * that only grows, drafts refused on an old base and every other kind decided by the time of the change.
 */
private class SyncServerInMemory {
    private class Log {
        var version = 0L
        val records = linkedMapOf<Pair<String, String>, Pair<SyncRecord, Long>>()
        val answers = mutableMapOf<String, SyncAnswer>()
    }

    private val logs = mutableMapOf<String, Log>()
    private var oldest = 0L
    var calls = 0
    val seen = mutableListOf<SyncMutation>()

    /** What to do with a call, by its number: null lets it pass. */
    var fault: (Int) -> Lost? = { null }

    enum class Lost { QUESTION, ANSWER }

    fun records(scope: String) = logs[scope]?.records?.values?.map { it.first }.orEmpty()

    private fun <T> call(block: () -> T): T {
        val lost = fault(calls++)
        if (lost == Lost.QUESTION) throw Offline()
        val answer = block()
        if (lost == Lost.ANSWER) throw Offline()
        return answer
    }

    class Page(val records: List<SyncRecord>, val cursor: String, val more: Boolean)

    /** Null when the cursor is too old. */
    fun pull(scope: String, cursor: String?): Page? = call {
        val log = logs.getOrPut(scope, ::Log)
        val from = cursor?.toLong() ?: 0
        if (cursor != null && from < oldest) return@call null
        val rest = log.records.values.map { it.first }.filter { it.version > from }.sortedBy { it.version }
        Page(rest.take(2), (rest.take(2).lastOrNull()?.version ?: maxOf(from, log.version)).toString(), rest.size > 2)
    }

    fun push(scope: String, changes: List<SyncMutation>): List<SyncAnswer> = call {
        val log = logs.getOrPut(scope, ::Log)
        seen += changes
        changes.map { change -> log.answers.getOrPut(change.mutation) { apply(log, change) } }
    }

    private fun apply(log: Log, change: SyncMutation): SyncAnswer {
        val key = change.kind.word to change.id
        val (now, at) = log.records[key] ?: (null to 0L)
        if (now != null && now.version != change.base) {
            if (change.kind == SyncKind.DRAFT) return SyncAnswer(change.mutation, SyncOutcome.CONFLICT, now)
            if (at > change.modifiedAt) return SyncAnswer(change.mutation, SyncOutcome.SUPERSEDED, now)
        }
        val next = SyncRecord(change.kind.word, change.id, ++log.version, change.value, deleted = change.value == null)
        log.records[key] = next to change.modifiedAt
        return SyncAnswer(change.mutation, SyncOutcome.APPLIED, next)
    }

    /** Forgets what was deleted, as a server does after a while, and refuses cursors from before. */
    fun compact(scope: String) {
        val log = logs.getValue(scope)
        log.records.values.removeAll { it.first.deleted }
        oldest = ++log.version
    }
}

class SyncStoreTest {
    private val folder: Path = Files.createTempDirectory("diffhive-sync")
    private val server = SyncServerInMemory()
    private val devices = mutableListOf<Device>()
    private var clock = 1_000L
    private var ids = 0

    private val names = object : SyncNames {
        override fun unique() = "id-${++ids}"
        override fun digest(text: String) =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    @AfterTest fun clean() {
        devices.forEach { it.db.close() }
        assertTrue(folder.toFile().deleteRecursively())
    }

    private val key = ReviewKey("github.com", "octo", "example", "atlas", 7)
    private val other = key.copy(account = "work")
    private fun file(path: String, of: ReviewKey = key) = RevisionKey(of, "r7", path)

    private inner class Device(name: String, val scope: String = "me", vararg reviews: ReviewKey = arrayOf(key)) {
        val db = assertIs<LocalStorage.Open>(LocalStorage.open(folder.resolve(name))).database
        val sync = SyncStore(db, names) { clock }
        val store = WorkspaceStore(db, { clock }, sync = sync)

        init {
            devices += this
            reviews.forEach(::read)
        }

        fun allowAll() = apply { SyncKind.entries.forEach { sync.allow(scope, it) } }

        fun read(key: ReviewKey) = store.save(
            InboxResult.Loaded(
                key.host, key.account,
                listOf(
                    RepositoryInbox.Loaded(
                        RepositoryRef(key.owner, key.repo),
                        listOf(ReviewItem(key, "r7", "Secret title", "alex", "Secret summary", CheckState.PENDING, emptyList())),
                    ),
                ),
            ),
        )

        fun write(text: String, of: ReviewKey = key) = assertNotNull(store.saveDraft(Draft(of, "r7", text)))
        fun texts(of: ReviewKey = key) = store.drafts(of).map { it.body }.sorted()
        fun marks(of: ReviewKey = key) = store.inbox(of.host, of.account).viewed.map { it.path }.sorted()

        /** One round as the shared client does it: every page, then every change, with a few passes for conflicts. */
        fun round() {
            var cursor = sync.cursor()
            var full: MutableSet<Pair<String, String>>? = null
            while (true) {
                val page = server.pull(scope, cursor)
                if (page == null) {
                    cursor = null
                    full = mutableSetOf()
                    continue
                }
                full?.addAll(page.records.map { it.kind to it.id })
                sync.savePage(page.records, page.cursor.takeIf { full == null })
                cursor = page.cursor
                if (!page.more) break
            }
            full?.let { sync.finishFullReading(it, cursor) }
            repeat(3) {
                val changes = sync.pending()
                if (changes.isNotEmpty()) sync.savePush(server.push(scope, changes))
            }
            sync.ended(null)
        }

        fun tryRound() = try {
            round()
            true
        } catch (_: Offline) {
            sync.ended(SyncProblem.OFFLINE)
            false
        }
    }

    private fun everyone(rounds: Int = 2) = repeat(rounds) { devices.forEach { it.round() } }

    @Test fun marksDraftsAndPreferencesReachAnotherDevice() {
        val one = Device("one").allowAll()
        val two = Device("two").allowAll()
        one.store.setViewed(file("a.kt"), true)
        val anchor = LineAnchor(key, "r7", "a.kt", DiffSide.NEW, 3)
        one.store.saveDraft(Draft(key, "r7", "On a line", anchor))
        one.store.saveDraft(Draft(key, "r7", "An answer", replyTo = 5))
        one.sync.preferencesChanged("v3:board")
        assertEquals(4, one.sync.status().waiting)
        everyone()
        assertEquals(listOf("a.kt"), two.marks())
        assertEquals(one.store.drafts(key).map { it.copy(id = null) }, two.store.drafts(key).map { it.copy(id = null) })
        assertEquals("v3:board", two.sync.preferences())
        assertEquals(SyncStatus(SyncKind.entries.toSet(), 0, 0, clock, null), two.sync.status())
        // What came from the host stays out.
        assertFalse("Secret" in server.seen.toString())
        two.store.setViewed(file("a.kt"), false)
        two.store.deleteDraft(key, two.store.drafts(key).first().id!!)
        everyone()
        assertEquals(emptyList(), one.marks())
        assertEquals(listOf("An answer"), one.texts())
    }

    @Test fun onlyAnAllowedKindIsQueued() {
        val one = Device("one")
        one.store.setViewed(file("a.kt"), true)
        one.write("Private")
        one.sync.preferencesChanged("v3:board")
        assertEquals(emptyList(), one.sync.pending())
        one.sync.allow("me", SyncKind.VIEWED)
        one.write("Private too")
        one.round()
        assertEquals(listOf(SyncKind.VIEWED), server.seen.map { it.kind })
        one.sync.disallow(SyncKind.VIEWED)
        one.store.setViewed(file("b.kt"), true)
        assertEquals(emptyList(), one.sync.pending())
        assertEquals(listOf("a.kt", "b.kt"), one.marks())
        assertEquals(1, server.records("me").size)
        // A record of a kind that is not allowed here is not taken either.
        Device("two").allowAll().apply { write("From two"); round() }
        one.round()
        assertEquals(listOf("Private", "Private too"), one.texts())
    }

    @Test fun aChangeAndItsEntryAreOneTransaction() {
        val one = Device("one").allowAll()
        assertFailsWith<IllegalStateException> {
            one.db.transaction {
                one.store.setViewed(file("a.kt"), true)
                one.write("Lost")
                assertEquals(2, one.sync.status().waiting)
                error("stop")
            }
        }
        assertEquals(emptyList(), one.marks() + one.texts())
        assertEquals(0, one.sync.status().waiting)
    }

    @Test fun workWithoutANetworkIsSentLaterAndOnlyInItsLastState() {
        val one = Device("one").allowAll()
        server.fault = { SyncServerInMemory.Lost.QUESTION }
        val draft = one.write("a")
        one.store.saveDraft(draft.copy(body = "ab"))
        one.store.saveDraft(draft.copy(body = "abc"))
        val gone = one.write("never mind")
        one.store.deleteDraft(key, gone.id!!)
        assertFalse(one.tryRound())
        assertEquals(SyncProblem.OFFLINE, one.sync.status().problem)
        server.fault = { null }
        assertTrue(one.tryRound())
        assertNull(one.sync.status().problem)
        assertEquals(listOf("abc"), server.seen.map { (it.value as SyncValue.Text).draft.body })
    }

    @Test fun aChangeAfterALostAnswerMakesNoSecondDraft() {
        val one = Device("one").allowAll()
        val two = Device("two").allowAll()
        val draft = one.write("first")
        server.fault = { if (it == 1) SyncServerInMemory.Lost.ANSWER else null }
        assertFalse(one.tryRound())
        one.store.saveDraft(draft.copy(body = "second"))
        everyone()
        assertEquals(listOf("second"), one.texts())
        assertEquals(listOf("second"), two.texts())
        val first = server.seen.filter { (it.value as SyncValue.Text).draft.body == "first" }
        assertEquals(2, first.size)
        assertEquals(1, first.distinct().size, "the same change was repeated")
    }

    @Test fun aNewerStateFromElsewhereIsSeenAfterALostAnswer() {
        val one = Device("one").allowAll()
        val two = Device("two").allowAll()
        one.write("first")
        server.fault = { if (it == 1) SyncServerInMemory.Lost.ANSWER else null }
        assertFalse(one.tryRound())
        two.round()
        two.store.saveDraft(two.store.drafts(key).single().copy(body = "newer"))
        two.round()
        one.round()
        assertEquals(listOf("newer"), one.texts())
    }

    @Test fun pagesMayComeTwiceAndInAnyOrder() {
        val one = Device("one").allowAll()
        fun mark(version: Long, path: String, set: Boolean) = SyncRecord(
            "viewed", names.recordOf(file(path)), version, SyncValue.Viewed(file(path)).takeIf { set }, deleted = !set,
        )
        val history = listOf(mark(1, "a.kt", true), mark(2, "b.kt", true), mark(3, "a.kt", false), mark(4, "b.kt", false), mark(5, "b.kt", true))
        val random = Random(1)
        repeat(50) {
            one.sync.disallow(SyncKind.VIEWED)
            one.marks().forEach { one.store.setViewed(file(it), false) }
            one.sync.allow("me", SyncKind.VIEWED)
            (history + history).shuffled(random).chunked(3).forEach { page -> one.sync.savePage(page, "x") }
            assertEquals(listOf("b.kt"), one.marks())
        }
    }

    @Test fun aMarkThatWasDeletedBeforeItCameHereCanBeSetAndDeletedAgain() {
        val one = Device("one").allowAll()
        val id = names.recordOf(file("a.kt"))
        one.sync.savePage(listOf(SyncRecord("viewed", id, 1, null, deleted = true)), "1")
        one.sync.savePage(listOf(SyncRecord("viewed", id, 2, SyncValue.Viewed(file("a.kt")), deleted = false)), "2")
        assertEquals(listOf("a.kt"), one.marks())
        one.sync.savePage(listOf(SyncRecord("viewed", id, 3, null, deleted = true)), "3")
        assertEquals(emptyList(), one.marks())
        one.store.deleteAccount(key.host, key.account)
        assertEquals(0, one.db.number("SELECT count(*) FROM sync_record"))
    }

    @Test fun twoTextsForOneDraftAreBothKept() {
        val one = Device("one").allowAll()
        val two = Device("two").allowAll()
        val here = one.write("start")
        everyone()
        one.store.saveDraft(here.copy(body = "from one"))
        two.store.saveDraft(two.store.drafts(key).single().copy(body = "from two"))
        everyone(3)
        assertEquals(listOf("from one", "from two"), one.texts())
        assertEquals(listOf("from one", "from two"), two.texts())
        // The one who loses the record keeps writing in the same draft.
        assertEquals("from one", one.store.drafts(key).single { it.id == here.id }.body)
    }

    @Test fun deletingNeverTakesATextThatWasChangedElsewhere() {
        for (deletesFirst in listOf(true, false)) {
            val one = Device("one-$deletesFirst", "scope-$deletesFirst").allowAll()
            val two = Device("two-$deletesFirst", "scope-$deletesFirst").allowAll()
            one.write("start")
            one.round()
            two.round()
            one.store.deleteDraft(key, one.store.drafts(key).single().id!!)
            two.store.saveDraft(two.store.drafts(key).single().copy(body = "changed"))
            val order = if (deletesFirst) listOf(one, two) else listOf(two, one)
            repeat(2) { order.forEach { it.round() } }
            assertEquals(listOf("changed"), one.texts(), "$deletesFirst")
            assertEquals(listOf("changed"), two.texts(), "$deletesFirst")
        }
    }

    @Test fun theNewestMarkHolds() {
        val one = Device("one").allowAll()
        val two = Device("two").allowAll()
        one.store.setViewed(file("a.kt"), true)
        everyone()
        two.store.setViewed(file("a.kt"), false)
        clock += 10
        one.store.setViewed(file("a.kt"), false)
        one.store.setViewed(file("a.kt"), true)
        everyone()
        assertEquals(listOf("a.kt"), one.marks())
        assertEquals(listOf("a.kt"), two.marks())
    }

    @Test fun aSentDraftLeavesTheOtherDevices() {
        val one = Device("one").allowAll()
        val two = Device("two").allowAll()
        val draft = one.write("Looks good")
        everyone()
        val review = assertIs<Prepared.Ready>(prepareReview(key, "r7", Verdict.COMMENT, listOf(draft))).preview.submission
        one.store.closeAsSent(assertNotNull(one.store.openSubmission(review, emptySet(), last = 0)), 1)
        everyone()
        assertEquals(emptyList(), one.texts() + two.texts())
    }

    @Test fun accountsStayApart() {
        val one = Device("one", "me", key, other).allowAll()
        val two = Device("two", "me", key).allowAll()
        one.write("For octo")
        one.write("For work", other)
        one.store.setViewed(file("a.kt", other), true)
        everyone()
        assertEquals(listOf("For octo"), two.texts())
        assertEquals(0, two.db.number("SELECT count(*) FROM sync_record WHERE value LIKE '%For work%'"))
        // The account is connected later.
        two.read(other)
        two.round()
        assertEquals(listOf("For work"), two.texts(other))
        assertEquals(listOf("a.kt"), two.marks(other))
        assertEquals(emptyList(), two.marks())
        // Removing it here deletes nothing elsewhere.
        two.store.deleteAccount(other.host, other.account)
        everyone()
        assertEquals(listOf("For work"), one.texts(other))
    }

    @Test fun anotherSyncAccountStartsFromNothing() {
        val one = Device("one").allowAll()
        one.write("Mine")
        one.round()
        one.write("Not sent yet")
        one.sync.allow("somebody else", SyncKind.VIEWED)
        assertEquals(setOf(SyncKind.VIEWED), one.sync.status().kinds)
        assertNull(one.sync.cursor())
        assertEquals(emptyList(), one.sync.pending())
        assertEquals(listOf("Mine", "Not sent yet"), one.texts())
    }

    @Test fun whatArrivesBeforeItsReviewIsShownWithIt() {
        val next = key.copy(number = 8)
        val one = Device("one", "me", next).allowAll()
        one.store.setViewed(file("a.kt", next), true)
        one.write("Early", next)
        val two = Device("two").allowAll()
        everyone()
        assertEquals(emptyList(), two.texts(next))
        two.read(next)
        assertEquals(listOf("Early"), two.texts(next))
        assertEquals(listOf("a.kt"), two.marks(next))
        assertEquals(0, two.sync.status().waiting)
    }

    @Test fun afterARefusedCursorEverythingIsReadAgain() {
        val one = Device("one").allowAll()
        val two = Device("two").allowAll()
        one.store.setViewed(file("a.kt"), true)
        one.store.setViewed(file("b.kt"), true)
        one.write("Gone on the server")
        everyone()
        one.store.setViewed(file("a.kt"), false)
        one.store.deleteDraft(key, one.store.drafts(key).single().id!!)
        one.round()
        server.compact("me")
        two.store.setViewed(file("c.kt"), true)
        two.round()
        assertEquals(listOf("b.kt", "c.kt"), two.marks())
        // The text stays, but only on this device.
        assertEquals(listOf("Gone on the server"), two.texts())
        everyone()
        assertEquals(emptyList(), one.texts())
        assertEquals(listOf("b.kt", "c.kt"), one.marks())
    }

    @Test fun aRefusedChangeStaysHereAndStopsNothing() {
        val one = Device("one").allowAll()
        val draft = one.write("Too long")
        one.write("Fine")
        val refused = one.sync.pending().first()
        assertTrue(one.sync.refuse(refused.mutation))
        one.round()
        assertEquals(1, server.records("me").size)
        assertEquals(1 to 0, one.sync.status().let { it.refused to it.waiting })
        assertEquals(listOf("Fine", "Too long"), one.texts())
        one.store.saveDraft(draft.copy(body = "Short"))
        one.round()
        assertEquals(0, one.sync.status().refused)
        assertEquals(2, server.records("me").size)
    }

    @Test fun recordsOfANewerAppAreLeftAlone() {
        val one = Device("one").allowAll()
        one.write("Here")
        one.round()
        val record = server.records("me").single()
        one.sync.savePage(
            listOf(
                SyncRecord("bookmark", "b1", 90, null, deleted = false),
                record.copy(version = 91, value = null),
                SyncRecord("viewed", "v1", 92, SyncValue.Preferences("v9"), deleted = false),
            ),
            "92",
        )
        assertEquals(listOf("Here"), one.texts())
        assertEquals("92", one.sync.cursor())
    }

    /** Every device does random things, and every call may fail before or after the server did its part. */
    @Test fun allDevicesAgreeWhateverHappened() {
        for (seed in 1..40) {
            val random = Random(seed)
            val all = (1..3).map { Device("$seed-$it", "scope-$seed").allowAll() }
            server.fault = {
                when (random.nextInt(6)) {
                    0 -> SyncServerInMemory.Lost.QUESTION
                    1 -> SyncServerInMemory.Lost.ANSWER
                    else -> null
                }
            }
            repeat(40) { step ->
                clock++
                val device = all.random(random)
                val drafts = device.store.drafts(key)
                when (random.nextInt(6)) {
                    0 -> device.store.setViewed(file("${random.nextInt(4)}.kt"), random.nextBoolean())
                    1 -> device.write("new $step")
                    2 -> drafts.randomOrNull(random)?.let { device.store.saveDraft(it.copy(body = "edit $step")) }
                    3 -> drafts.randomOrNull(random)?.let { device.store.deleteDraft(key, it.id!!) }
                    else -> device.tryRound()
                }
            }
            server.fault = { null }
            repeat(4) { all.forEach { it.round() } }
            assertEquals(1, all.map { it.marks() }.distinct().size, "marks of seed $seed")
            assertEquals(1, all.map { it.texts() }.distinct().size, "drafts of seed $seed")
            assertTrue(all.all { it.sync.status().waiting == 0 }, "seed $seed")
            val onServer = server.records("scope-$seed").mapNotNull { (it.value as? SyncValue.Text)?.draft?.body }.sorted()
            assertEquals(onServer, all[0].texts(), "server of seed $seed")
        }
    }
}
