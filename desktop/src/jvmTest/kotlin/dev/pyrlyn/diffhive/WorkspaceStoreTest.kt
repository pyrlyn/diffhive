package dev.pyrlyn.diffhive

import kotlin.test.*

class WorkspaceStoreTest : StoreFixture() {
    private val seven = review(atlas, 7)
    private val rows = "@@ -1 +1,2 @@\n a\n+b"

    private fun patch(path: String, text: String? = rows) = FilePatch(path, path, FileChange.MODIFIED, text)
    private fun WorkspaceStore.numbers(account: String = "octo") = inbox("github.com", account).items.map { it.key.number }

    @Test fun inboxMarksDiffCommentsAndDraftsSurviveARestart() {
        val line = LineAnchor(seven.key, "r7", "a.kt", DiffSide.NEW, 2)
        val comments = listOf(
            RemoteComment(1, "sam", "Why?", "2026-01-01T00:00:00Z", line),
            RemoteComment(2, "alex", "Because", "2026-01-02T00:00:00Z", replyTo = 1),
        )
        val drafts = store().run {
            save(read(loaded(atlas, seven, review(atlas, 6)), RepositoryInbox.Loaded(fern, emptyList(), truncated = true)))
            assertTrue(setViewed(RevisionKey(seven.key, "r7", "a.kt"), true))
            assertTrue(saveDiff(seven.key, "r7", listOf(patch("a.kt"), patch("big.bin", null))))
            assertTrue(saveComments(seven.key, comments))
            listOf(Draft(seven.key, "r7", "Nice 🙂\n", line), Draft(seven.key, "r7", "Agreed", replyTo = 1), Draft(seven.key, "r7", "Overall"))
                .map { assertNotNull(saveDraft(it)) }
        }
        val after = restart()
        val inbox = after.inbox("github.com", "octo")
        assertEquals(listOf(seven, review(atlas, 6)), inbox.items)
        assertEquals(setOf(RevisionKey(seven.key, "r7", "a.kt")), inbox.viewed)
        assertEquals(listOf(RepositorySync(atlas, 1_000, false), RepositorySync(fern, 1_000, true)), inbox.repositories)
        assertEquals(0, inbox.unreadable)
        val diff = assertNotNull(after.diff(seven.key, "r7"))
        assertEquals(listOf(fileDiffOf("a.kt", "a.kt", FileChange.MODIFIED, rows)), diff.files.take(1))
        assertEquals(DiffGap.NOT_PROVIDED, diff.files[1].gap)
        assertEquals(comments, after.comments(seven.key))
        assertEquals(drafts, after.drafts(seven.key))
        assertEquals(seven.key, inbox.toWorkspace().active?.key)
    }

    @Test fun accountsNeverSeeEachOther() {
        val other = review(atlas, 7, account = "other")
        val store = store()
        store.save(read(loaded(atlas, seven)))
        store.save(read(loaded(atlas, other), account = "other"))
        store.setViewed(RevisionKey(seven.key, "r7", "a.kt"), true)
        store.saveDiff(seven.key, "r7", listOf(patch("a.kt")))
        val draft = assertNotNull(store.saveDraft(Draft(seven.key, "r7", "private words")))
        store.saveComments(seven.key, listOf(RemoteComment(1, "sam", "Why?", "2026")))

        assertEquals(emptySet(), store.inbox("github.com", "other").viewed)
        assertNull(store.diff(other.key, "r7"))
        assertEquals(emptyList(), store.drafts(other.key))
        assertEquals(emptyList(), store.comments(other.key))
        assertFalse(store.deleteDraft(other.key, draft.id!!))
        assertNull(store.saveDraft(Draft(other.key, "r7", "taken over", id = draft.id)))
        assertEquals("private words", store.drafts(seven.key).single().body)

        assertTrue(store.deleteAccount("github.com", "octo"))
        assertEquals(listOf(AccountRef("github.com", "other")), store.accounts())
        assertEquals(listOf(7), store.numbers("other"))
        assertEquals(emptyList(), store.numbers())
        assertFalse(store.deleteAccount("github.com", "octo"))
    }

    @Test fun aDeletedAccountLeavesNothingOnTheDisk() {
        val store = store()
        store.save(read(loaded(atlas, seven)))
        store.saveDraft(Draft(seven.key, "r7", "private words"))
        store.saveDiff(seven.key, "r7", listOf(patch("a.kt", "@@ -0,0 +1 @@\n+secret line")))
        assertContains(bytes(), "private words")
        store.deleteAccount("github.com", "octo")
        for (text in listOf("private words", "secret line", "Change 7", "octo")) assertFalse(text in bytes(), text)
        closeAll()
        for (text in listOf("private words", "secret line", "Change 7", "octo")) assertFalse(text in bytes(), text)
    }

    @Test fun savingAReadFollowsTheSameRulesAsTheWindow() {
        val store = store()
        store.save(read(loaded(atlas, seven, review(atlas, 6)), loaded(fern, review(fern, 3))))
        var window = store.inbox("github.com", "octo").toWorkspace()
        val reads = listOf(
            read(RepositoryInbox.Failed(atlas, InboxFailure.Unreachable), loaded(fern, review(fern, 4), review(fern, 3, "new"))),
            read(loaded(fern, review(fern, 4)), RepositoryInbox.Failed(atlas, InboxFailure.Forbidden)),
            read(loaded(atlas, review(atlas, 9), seven.copy(title = "Renamed"))),
            read(),
        )
        for (answer in reads) {
            clock++
            store.save(answer)
            window = window.refreshed(answer)
            assertEquals(window.items, store.inbox("github.com", "octo").items)
        }
    }

    @Test fun aReadIsSavedWholeOrNotAtAll() {
        val store = store()
        store.save(read(loaded(atlas, seven)))
        // The write of the second repository fails after the first one is done.
        open().execute("CREATE TRIGGER broken BEFORE INSERT ON review WHEN NEW.number = 99 BEGIN SELECT RAISE(ABORT, 'full'); END")
        assertFails { store.save(read(loaded(atlas, review(atlas, 8)), loaded(fern, review(fern, 99)))) }
        assertEquals(listOf(7), store.numbers())
        assertEquals(listOf(7), restart().numbers())
    }

    @Test fun marksAndDraftsBelongToOneRevision() {
        val store = store()
        store.save(read(loaded(atlas, seven)))
        store.setViewed(RevisionKey(seven.key, "r7", "a.kt"), true)
        store.saveDraft(Draft(seven.key, "r7", "old line", LineAnchor(seven.key, "r7", "a.kt", DiffSide.OLD, 1)))
        store.save(read(loaded(atlas, seven.copy(revision = "next"))))
        val files = listOf(ReviewFile("a.kt", emptyList()))
        val inbox = store.inbox("github.com", "octo")
        fun viewedAt(revision: String) =
            inbox.toWorkspace().copy(items = inbox.items.map { it.copy(revision = revision, files = files) }).isViewed
        assertFalse(viewedAt("next"))
        assertTrue(viewedAt("r7"), "going back to the revision brings the mark back")
        assertEquals("r7", store.drafts(seven.key).single().revision)
        assertNull(store.diff(seven.key, "next"))
        store.setViewed(RevisionKey(seven.key, "r7", "a.kt"), false)
        assertEquals(emptySet(), store.inbox("github.com", "octo").viewed)
    }

    @Test fun aReviewThatWasNeverSavedTakesNothing() {
        val store = store()
        val fixture = demoWorkspace().items.first()
        assertFalse(store.setViewed(RevisionKey(fixture.key, fixture.revision, "a.kt"), true))
        assertFalse(store.saveDiff(fixture.key, fixture.revision, listOf(patch("a.kt"))))
        assertFalse(store.saveComments(fixture.key, emptyList()))
        assertNull(store.saveDraft(Draft(fixture.key, fixture.revision, "text")))
        assertEquals(emptyList(), store.accounts())
    }

    @Test fun theDiffCacheStaysUnderItsLimit() {
        val text = "@@ -0,0 +1 @@\n+" + "x".repeat(84)
        val size = text.length + 2L
        val store = store(limits = StoreLimits(diffBytes = 3 * size))
        store.save(read(loaded(atlas, *Array(5) { review(atlas, it + 1) })))
        fun save(number: Int, body: String = text) =
            store.saveDiff(key(atlas, number), "r$number", listOf(FilePatch(null, "aa", FileChange.ADDED, body))).also { clock++ }
        fun cached() = (1..5).filter { open().number("SELECT count(*) FROM cached_diff JOIN review ON review.id = review_id WHERE number = ?", it) > 0 }

        for (number in 1..3) assertTrue(save(number))
        assertEquals(listOf(1, 2, 3), cached())
        store.diff(key(atlas, 1), "r1")
        clock++
        assertTrue(save(4))
        assertEquals(listOf(1, 3, 4), cached(), "the one used longest ago goes")
        assertTrue(save(4), "the same diff again needs no more room")
        assertEquals(listOf(1, 3, 4), cached())
        assertFalse(save(5, text + "x".repeat(3 * size.toInt())))
        assertEquals(listOf(1, 3, 4), cached(), "one that never fits removes nothing")
        store.clearCache()
        assertEquals(emptyList(), cached())
        assertEquals(5, store.numbers().size)
    }

    @Test fun cleaningUpKeepsListedReviewsAndDrafts() {
        val store = store(limits = StoreLimits(seenSeconds = 100))
        store.save(read(loaded(atlas, review(atlas, 1), review(atlas, 2), review(atlas, 3))))
        store.saveDraft(Draft(key(atlas, 2), "r2", "not sent"))
        for (number in 1..2) store.setViewed(RevisionKey(key(atlas, number), "r$number", "a.kt"), true)
        store.save(read(loaded(atlas, review(atlas, 3))))
        clock += 100
        assertEquals(0, store.cleanUp(), "not older than the limit")
        clock += 1
        assertEquals(1, store.cleanUp())
        assertEquals(listOf(3), store.numbers())
        assertEquals("not sent", store.drafts(key(atlas, 2)).single().body)
        assertEquals(setOf(2), store.inbox("github.com", "octo").viewed.map { it.key.number }.toSet())
    }

    @Test fun rowsThatMakeNoSenseAreLeftOutAndCounted() {
        val store = store()
        store.save(read(loaded(atlas, seven, review(atlas, 6), review(atlas, 5))))
        store.saveDiff(seven.key, "r7", listOf(patch("a.kt"), patch("b.kt")))
        store.saveDraft(Draft(seven.key, "r7", "still mine", LineAnchor(seven.key, "r7", "a.kt", DiffSide.NEW, 1)))
        val raw = open()
        assertFails { raw.execute("UPDATE review SET number = 0 WHERE number = 6") }
        assertFails { raw.execute("UPDATE review SET number = 'six' WHERE number = 6") }
        raw.execute("PRAGMA ignore_check_constraints = ON")
        raw.execute("UPDATE review SET number = 0 WHERE number = 6")
        raw.execute("UPDATE review SET checks = 'GREAT' WHERE number = 5")
        raw.execute("UPDATE cached_file SET change = 'FOLDED' WHERE position = 1")
        raw.execute("UPDATE draft SET line = -4")

        val inbox = store.inbox("github.com", "octo")
        assertEquals(listOf(7, 5), inbox.items.map { it.key.number })
        assertEquals(1, inbox.unreadable)
        assertEquals(CheckState.UNKNOWN, inbox.items.last().checks, "never a passed check")
        assertNull(store.diff(seven.key, "r7"), "half a diff must not look whole")
        assertEquals(Draft(seven.key, "r7", "still mine", id = 1), store.drafts(seven.key).single())
    }

    @Test fun editingADraftKeepsItsPlace() {
        val store = store()
        store.save(read(loaded(atlas, seven)))
        val first = store.saveDraft(Draft(seven.key, "r7", "one"))!!
        val second = store.saveDraft(Draft(seven.key, "r7", "two"))!!
        assertEquals(first.copy(body = "it's \"1\"; --"), store.saveDraft(first.copy(body = "it's \"1\"; --")))
        assertEquals(listOf("it's \"1\"; --", "two"), store.drafts(seven.key).map { it.body })
        assertTrue(store.deleteDraft(seven.key, second.id!!))
        assertFalse(store.deleteDraft(seven.key, second.id))
        assertNull(store.saveDraft(second), "a deleted draft does not come back")
    }
}
