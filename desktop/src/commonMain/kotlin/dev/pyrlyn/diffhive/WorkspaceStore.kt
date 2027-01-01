package dev.pyrlyn.diffhive

/** What a host sent for one file: its names and its rows, or no rows at all when [patch] is null. */
data class FilePatch(val oldPath: String?, val newPath: String?, val change: FileChange, val patch: String?) {
    init {
        require(oldPath != null || newPath != null)
    }
}

/** A comment the host has. [anchor] is null for one on the whole review or on a line that is gone. */
data class RemoteComment(
    val id: Long,
    val author: String,
    val body: String,
    val createdAt: String,
    val anchor: LineAnchor? = null,
    val replyTo: Long? = null,
)

/**
 * Text the user wrote and did not send. It belongs to the [revision] it was written at, and stays local until the user
 * sends it. [id] is null until it is saved.
 */
data class Draft(
    val key: ReviewKey,
    val revision: String,
    val body: String,
    val anchor: LineAnchor? = null,
    val replyTo: Long? = null,
    val id: Long? = null,
) {
    init {
        require(anchor == null || (anchor.key == key && anchor.revision == revision)) { "The line is of another revision" }
        require(anchor == null || replyTo == null) { "A reply takes its line from the thread" }
    }
}

data class AccountRef(val host: String, val account: String)

/** [diffBytes] bounds all cached diffs together; [seenSeconds] is how long a review that left the inbox is kept. */
data class StoreLimits(val diffBytes: Long = 256L * 1024 * 1024, val seenSeconds: Long = 90L * 24 * 60 * 60)

/** When a repository was last read in full, and whether the host had more reviews than were read. */
data class RepositorySync(val repository: RepositoryRef, val at: Long, val truncated: Boolean)

/** What one account saw last. [unreadable] counts rows that were left out because they make no sense. */
data class StoredInbox(
    val items: List<ReviewItem>,
    val viewed: Set<RevisionKey>,
    val repositories: List<RepositorySync>,
    val unreadable: Int,
)

/**
 * The local copy of the workspace. Everything is stored below the account that saw it, and every change is one
 * transaction. The host stays the authority for what it sent; only viewed marks and drafts are the user's own, so
 * nothing but [deleteAccount] removes a draft the user did not delete. With [sync] their changes are queued in the same
 * transaction; it has to be on the same database. Calls block: keep them off the UI thread.
 */
class WorkspaceStore(
    private val db: SqlDatabase,
    private val now: () -> Long,
    private val limits: StoreLimits = StoreLimits(),
    private val sync: SyncStore? = null,
) {
    /**
     * Takes over a finished read, as [refreshed] does for the window: a repository that failed keeps what it had, and
     * one that is no longer selected leaves the inbox.
     */
    fun save(result: InboxResult.Loaded) = db.transaction {
        val accounts = db.number("SELECT count(*) FROM account")
        val account = accountId(result.host, result.account)
        val kept = result.repositories.filterIsInstance<RepositoryInbox.Failed>().map { it.repository }
        val listed = db.query(
            "SELECT DISTINCT owner, name FROM review WHERE account_id = ? AND listed = 1", account,
        ) { it.text(0).orEmpty() to it.text(1).orEmpty() }
        for ((owner, name) in listed) {
            if (kept.any { it.isSame(owner, name) }) continue
            db.execute("UPDATE review SET listed = 0 WHERE account_id = ? AND owner = ? AND name = ?", account, owner, name)
        }
        result.repositories.forEachIndexed { index, answer ->
            if (answer is RepositoryInbox.Loaded) saveRepository(account, index, answer) else move(account, index, answer.repository)
        }
        sync?.arrived(newAccount = db.number("SELECT count(*) FROM account") > accounts)
    }

    private fun saveRepository(account: Long, index: Int, answer: RepositoryInbox.Loaded) {
        db.execute(
            """
            INSERT INTO repository (account_id, owner, name, synced_at, truncated) VALUES (?, ?, ?, ?, ?)
            ON CONFLICT DO UPDATE SET synced_at = excluded.synced_at, truncated = excluded.truncated
            """,
            account, answer.repository.owner, answer.repository.name, now(), if (answer.truncated) 1 else 0,
        )
        answer.items.forEachIndexed { row, item ->
            // The host's spelling of owner and name wins; a transfer or a rename makes a new review.
            db.execute(
                """
                INSERT INTO review (account_id, owner, name, number, revision, title, author, summary, checks, listed,
                    position, seen_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?)
                ON CONFLICT DO UPDATE SET owner = excluded.owner, name = excluded.name, revision = excluded.revision,
                    title = excluded.title, author = excluded.author, summary = excluded.summary,
                    checks = excluded.checks, listed = 1, position = excluded.position, seen_at = excluded.seen_at
                """,
                account, item.key.owner, item.key.repo, item.key.number, item.revision, item.title, item.author,
                item.summary, item.checks.name, index * POSITIONS + row, now(),
            )
        }
    }

    /** A kept repository still follows the order of the selection. */
    private fun move(account: Long, index: Int, repository: RepositoryRef) {
        db.execute(
            """
            UPDATE review SET position = ? + position % $POSITIONS
            WHERE account_id = ? AND owner = ? AND name = ? AND listed = 1
            """,
            index * POSITIONS, account, repository.owner, repository.name,
        )
    }

    fun accounts(): List<AccountRef> =
        db.query("SELECT host, login FROM account ORDER BY host, login") { AccountRef(it.text(0).orEmpty(), it.text(1).orEmpty()) }

    /** The last known inbox, for a start without a network. Its diffs are read one by one with [diff]. */
    fun inbox(host: String, account: String): StoredInbox {
        var unreadable = 0
        val rows = db.query(
            """
            SELECT owner, name, number, revision, title, author, summary, checks FROM review
            JOIN account ON account.id = account_id WHERE host = ? AND login = ? AND listed = 1 ORDER BY position, number DESC
            """,
            host, account,
        ) { row ->
            orNull {
                ReviewItem(
                    key = ReviewKey(host, account, row.text(0).orEmpty(), row.text(1).orEmpty(), row.long(2)!!.toInt()),
                    revision = row.text(3)!!,
                    title = row.text(4)!!,
                    author = row.text(5)!!,
                    summary = row.text(6)!!,
                    // An unknown word must not read as a passed check.
                    checks = named<CheckState>(row.text(7)) ?: CheckState.UNKNOWN,
                    files = emptyList(),
                )
            }.also { if (it == null) unreadable++ }
        }
        val repositories = db.query(
            """
            SELECT owner, name, synced_at, truncated FROM repository
            JOIN account ON account.id = account_id WHERE host = ? AND login = ? ORDER BY owner, name
            """,
            host, account,
        ) { row ->
            orNull { RepositorySync(RepositoryRef(row.text(0)!!, row.text(1)!!), row.long(2)!!, row.long(3) == 1L) }
                .also { if (it == null) unreadable++ }
        }
        return StoredInbox(rows.filterNotNull(), viewed(host, account), repositories.filterNotNull(), unreadable)
    }

    private fun viewed(host: String, account: String): Set<RevisionKey> = db.query(
        """
        SELECT owner, name, number, viewed_file.revision, path FROM viewed_file
        JOIN review ON review.id = review_id JOIN account ON account.id = account_id WHERE host = ? AND login = ?
        """,
        host, account,
    ) { row ->
        orNull {
            val key = ReviewKey(host, account, row.text(0).orEmpty(), row.text(1).orEmpty(), row.long(2)!!.toInt())
            RevisionKey(key, row.text(3)!!, row.text(4)!!)
        }
    }.filterNotNull().toSet()

    /** False when the review was never saved: a mark of a fixture has nothing to belong to. */
    fun setViewed(file: RevisionKey, viewed: Boolean): Boolean = db.transaction {
        val review = reviewId(file.key) ?: return@transaction false
        val statement = if (viewed) "INSERT OR IGNORE INTO viewed_file (review_id, revision, path) VALUES (?, ?, ?)"
        else "DELETE FROM viewed_file WHERE review_id = ? AND revision = ? AND path = ?"
        if (db.execute(statement, review, file.revision, file.path) == 1) sync?.viewed(file, viewed)
        true
    }

    /**
     * Keeps the files of one revision, and lets go of the diffs used longest ago until all fit. False when the review
     * is unknown or this diff alone is over the limit; then nothing changes.
     */
    fun saveDiff(key: ReviewKey, revision: String, files: List<FilePatch>): Boolean = db.transaction {
        val size = files.sumOf { file -> listOf(file.oldPath, file.newPath, file.patch).sumOf { it?.encodeToByteArray()?.size ?: 0 }.toLong() }
        val review = reviewId(key)
        if (review == null || size > limits.diffBytes) return@transaction false
        db.execute("DELETE FROM cached_diff WHERE review_id = ? AND revision = ?", review, revision)
        makeRoom(limits.diffBytes - size)
        db.execute("INSERT INTO cached_diff (review_id, revision, size, used_at) VALUES (?, ?, ?, ?)", review, revision, size, now())
        val diff = db.number("SELECT id FROM cached_diff WHERE review_id = ? AND revision = ?", review, revision)
        files.forEachIndexed { position, file ->
            db.execute(
                "INSERT INTO cached_file (diff_id, position, old_path, new_path, change, patch) VALUES (?, ?, ?, ?, ?, ?)",
                diff, position, file.oldPath, file.newPath, file.change.name, file.patch,
            )
        }
        true
    }

    private fun makeRoom(bytes: Long) {
        var total = db.number("SELECT sum(size) FROM cached_diff")
        val oldest = db.query("SELECT id, size FROM cached_diff ORDER BY used_at, id") { it.long(0)!! to it.long(1)!! }
        for ((id, size) in oldest) {
            if (total <= bytes) return
            db.execute("DELETE FROM cached_diff WHERE id = ?", id)
            total -= size
        }
    }

    /** The cached diff of exactly this revision. Null when it is not there or not whole: then it has to be read again. */
    fun diff(key: ReviewKey, revision: String, limits: DiffLimits = DiffLimits()): ReviewDiff? = db.transaction {
        val review = reviewId(key) ?: return@transaction null
        val id = db.query("SELECT id FROM cached_diff WHERE review_id = ? AND revision = ?", review, revision) { it.long(0)!! }
            .firstOrNull() ?: return@transaction null
        db.execute("UPDATE cached_diff SET used_at = ? WHERE id = ?", now(), id)
        val files = db.query(
            "SELECT old_path, new_path, change, patch FROM cached_file WHERE diff_id = ? ORDER BY position", id,
        ) { row ->
            val change = named<FileChange>(row.text(2))
            orNull { change?.let { fileDiffOf(row.text(0), row.text(1), it, row.text(3), limits) } }
        }
        if (null in files) null else ReviewDiff(key, revision, files.filterNotNull())
    }

    /** Replaces the comments of a review with what the host has now. False when the review is unknown. */
    fun saveComments(key: ReviewKey, comments: List<RemoteComment>): Boolean = db.transaction {
        val review = reviewId(key) ?: return@transaction false
        db.execute("DELETE FROM remote_comment WHERE review_id = ?", review)
        for (comment in comments) {
            db.execute(
                """
                INSERT INTO remote_comment (review_id, remote_id, reply_to, author, body, revision, path, side, line, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                review, comment.id, comment.replyTo, comment.author, comment.body, comment.anchor?.revision,
                comment.anchor?.path, comment.anchor?.side?.name, comment.anchor?.line, comment.createdAt,
            )
        }
        true
    }

    fun comments(key: ReviewKey): List<RemoteComment> {
        val review = reviewId(key) ?: return emptyList()
        return db.query(
            """
            SELECT remote_id, author, body, created_at, reply_to, revision, path, side, line FROM remote_comment
            WHERE review_id = ? ORDER BY created_at, remote_id
            """,
            review,
        ) { row ->
            RemoteComment(
                row.long(0)!!, row.text(1)!!, row.text(2)!!, row.text(3)!!,
                anchorOf(key, row.text(5), row.text(6), row.text(7), row.long(8)), row.long(4),
            )
        }
    }

    /** Adds a draft, or changes the text of one that has an id. Null when its review or the draft is unknown. */
    fun saveDraft(draft: Draft): Draft? = db.transaction {
        val review = reviewId(draft.key) ?: return@transaction null
        if (draft.id != null) {
            val changed = db.execute(
                "UPDATE draft SET body = ?, changed_at = ? WHERE id = ? AND review_id = ?", draft.body, now(), draft.id, review,
            )
            if (changed == 1) sync?.draftChanged(draft.id)
            return@transaction draft.takeIf { changed == 1 }
        }
        db.execute(
            "INSERT INTO draft (review_id, revision, path, side, line, reply_to, body, changed_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
            review, draft.revision, draft.anchor?.path, draft.anchor?.side?.name, draft.anchor?.line, draft.replyTo,
            draft.body, now(),
        )
        val id = db.number("SELECT last_insert_rowid()")
        sync?.draftChanged(id)
        draft.copy(id = id)
    }

    /** Drafts of every revision, oldest first. A draft whose line cannot be read keeps its text and loses the line. */
    fun drafts(key: ReviewKey): List<Draft> {
        val review = reviewId(key) ?: return emptyList()
        return db.query(
            "SELECT id, revision, body, path, side, line, reply_to FROM draft WHERE review_id = ? ORDER BY id", review,
        ) { row ->
            val revision = row.text(1)!!
            val anchor = anchorOf(key, revision, row.text(3), row.text(4), row.long(5))
            Draft(key, revision, row.text(2)!!, anchor, row.long(6).takeIf { anchor == null }, row.long(0))
        }
    }

    fun deleteDraft(key: ReviewKey, id: Long): Boolean = db.transaction {
        val review = reviewId(key) ?: return@transaction false
        if (db.number("SELECT count(*) FROM draft WHERE id = ? AND review_id = ?", id, review) == 0L) return@transaction false
        sync?.draftDeleted(id)
        db.execute("DELETE FROM draft WHERE id = ?", id) == 1
    }

    /**
     * Removes reviews that left the inbox longer than [StoreLimits.seenSeconds] ago, with their marks, diffs and
     * comments, and brings the diffs under their limit. A review with a draft, or with a submission that may have
     * reached the host, stays. Returns how many were removed.
     */
    fun cleanUp(): Int = db.transaction {
        makeRoom(limits.diffBytes)
        db.execute(
            """
            DELETE FROM review WHERE listed = 0 AND seen_at < ? AND id NOT IN (SELECT review_id FROM draft)
                AND id NOT IN (SELECT review_id FROM submission WHERE state = 'OPEN')
            """,
            now() - limits.seenSeconds,
        )
    }

    /** Drops every cached diff and comment. Marks, drafts and the inbox stay. */
    fun clearCache() = db.transaction {
        db.execute("DELETE FROM cached_diff")
        db.execute("DELETE FROM remote_comment")
        Unit
    }

    /** Removes the account and everything stored below it, drafts included. */
    fun deleteAccount(host: String, account: String): Boolean {
        val deleted = db.execute("DELETE FROM account WHERE host = ? AND login = ?", host, account) == 1
        // Without this the deleted text stays in the write-ahead log beside the file.
        if (deleted) db.query("PRAGMA wal_checkpoint(TRUNCATE)") { }
        return deleted
    }

    /**
     * Writes down that [submission] is about to be sent. [known] are the same submissions the host already has, asked
     * for after [last] was read with [lastSubmission]. Null when the review is unknown or another submission of it is
     * open or was started since [last], in this window or another: [known] may miss that one. Null also when a
     * confirmed draft was consumed or no longer contains its confirmed text.
     */
    internal fun openSubmission(submission: Submission, known: Set<Long>, last: Long): Long? = db.transaction {
        val review = reviewId(submission.key) ?: return@transaction null
        val busy = db.number("SELECT count(*) FROM submission WHERE review_id = ? AND (state = 'OPEN' OR id > ?)", review, last)
        if (busy > 0) return@transaction null
        val content = submission as? Submission.Review
        // Check the confirmed drafts in the same write transaction as the OPEN reservation. Another window
        // may already have completed before this send started, or the user may have edited the draft.
        val confirmedDrafts = listOfNotNull(submission.draft?.let { it to submission.body }) +
            content?.comments.orEmpty().mapNotNull { comment -> comment.draft?.let { it to comment.body } }
        if (confirmedDrafts.any { (id, body) ->
                db.number(
                    "SELECT count(*) FROM draft WHERE id = ? AND review_id = ? AND revision = ? AND body = ?",
                    id, review, submission.revision, body,
                ) != 1L
            }) return@transaction null
        db.execute(
            """
            INSERT INTO submission (review_id, revision, verdict, reply_to, body, draft_id, state, started_at)
            VALUES (?, ?, ?, ?, ?, ?, 'OPEN', ?)
            """,
            review, submission.revision, content?.verdict?.name, (submission as? Submission.Reply)?.thread,
            submission.body, submission.draft, now(),
        )
        val id = db.number("SELECT last_insert_rowid()")
        content?.comments.orEmpty().forEachIndexed { position, comment ->
            db.execute(
                "INSERT INTO submission_comment (submission_id, position, path, side, line, body, draft_id) VALUES (?, ?, ?, ?, ?, ?, ?)",
                id, position, comment.anchor.path, comment.anchor.side.name, comment.anchor.line, comment.body, comment.draft,
            )
        }
        known.forEach { db.execute("INSERT INTO submission_known (submission_id, remote_id) VALUES (?, ?)", id, it) }
        id
    }

    /** The newest submission of this review, whatever became of it. 0 when there was none. */
    internal fun lastSubmission(key: ReviewKey): Long {
        val review = reviewId(key) ?: return 0
        return db.number("SELECT coalesce(max(id), 0) FROM submission WHERE review_id = ?", review)
    }

    /** The submission of this review whose result is not known, also after a restart. */
    fun openSubmission(key: ReviewKey): OpenSubmission? {
        val review = reviewId(key) ?: return null
        return db.query(
            """
            SELECT id, revision, verdict, reply_to, body, draft_id, started_at FROM submission
            WHERE review_id = ? AND state = 'OPEN'
            """,
            review,
        ) { row ->
            val id = row.long(0)!!
            val revision = row.text(1)!!
            val thread = row.long(3)
            val content = if (thread != null) Submission.Reply(key, revision, thread, row.text(4)!!, row.long(5))
            else Submission.Review(
                key, revision, Verdict.valueOf(row.text(2)!!), row.text(4)!!, commentsOf(id, key, revision), row.long(5),
            )
            val known = db.query("SELECT remote_id FROM submission_known WHERE submission_id = ?", id) { it.long(0)!! }
            OpenSubmission(id, content, known.toSet(), row.long(6)!!)
        }.firstOrNull()
    }

    private fun commentsOf(submission: Long, key: ReviewKey, revision: String): List<Submission.Comment> = db.query(
        "SELECT path, side, line, body, draft_id FROM submission_comment WHERE submission_id = ? ORDER BY position", submission,
    ) { row ->
        val anchor = LineAnchor(key, revision, row.text(0)!!, DiffSide.valueOf(row.text(1)!!), row.long(2)!!.toInt())
        Submission.Comment(anchor, row.text(3)!!, row.long(4))
    }

    /** The host has it: its drafts are done. A draft the user changed since then is new text and stays. */
    internal fun closeAsSent(id: Long, remoteId: Long): Boolean = db.transaction {
        if (db.execute("UPDATE submission SET state = 'SENT', remote_id = ? WHERE id = ? AND state = 'OPEN'", remoteId, id) == 0) {
            return@transaction false
        }
        val sent = db.query(
            """
            SELECT id FROM draft WHERE (id, body) IN (SELECT draft_id, body FROM submission WHERE id = ?)
                OR (id, body) IN (SELECT draft_id, body FROM submission_comment WHERE submission_id = ?)
            """,
            id, id,
        ) { it.long(0)!! }
        for (draft in sent) {
            sync?.draftDeleted(draft)
            db.execute("DELETE FROM draft WHERE id = ?", draft)
        }
        true
    }

    /** The host does not have it: the drafts stay, and the user may send them again. */
    internal fun closeAsNotSent(id: Long): Boolean =
        db.execute("UPDATE submission SET state = 'NOT_SENT' WHERE id = ? AND state = 'OPEN'", id) == 1

    private fun accountId(host: String, login: String): Long {
        db.execute("INSERT OR IGNORE INTO account (host, login) VALUES (?, ?)", host, login)
        return db.number("SELECT id FROM account WHERE host = ? AND login = ?", host, login)
    }

    private fun reviewId(key: ReviewKey): Long? = db.query(
        """
        SELECT review.id FROM review JOIN account ON account.id = account_id
        WHERE host = ? AND login = ? AND owner = ? AND name = ? AND number = ?
        """,
        key.host, key.account, key.owner, key.repo, key.number,
    ) { it.long(0) }.firstOrNull()

    private companion object {
        /** Room for the reviews of one repository in the order of the inbox. */
        const val POSITIONS = 1_000_000L
    }
}

/** The state of a start from the local copy: the same as after a refresh that gave these reviews. */
fun StoredInbox.toWorkspace(preferences: ReviewViewPreferences = ReviewViewPreferences()): Workspace =
    Workspace(items, viewed = viewed, viewPreferences = preferences)

internal fun anchorOf(key: ReviewKey, revision: String?, path: String?, side: String?, line: Long?): LineAnchor? {
    val known = named<DiffSide>(side)
    return if (revision == null || path == null || known == null || line == null || line !in 1..Int.MAX_VALUE) null
    else LineAnchor(key, revision, path, known, line.toInt())
}

internal inline fun <reified T : Enum<T>> named(name: String?): T? = enumValues<T>().firstOrNull { it.name == name }

/** For a row that SQLite holds but the model refuses; the tables refuse most of them already. */
private inline fun <T : Any> orNull(read: () -> T?): T? = try {
    read()
} catch (_: IllegalArgumentException) {
    null
} catch (_: NullPointerException) {
    null
}
