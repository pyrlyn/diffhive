package dev.pyrlyn.diffhive

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The local side of sync: which kinds the user allowed, what the server has, and the changes it does not have yet. A
 * change of a mark or a draft and its entry here are one transaction, so neither exists without the other.
 *
 * It sends nothing. The methods from [cursor] on are what a sync client asks of an app; each is one transaction, so a
 * round may stop between any two of them. Nothing is kept for a kind that is not allowed.
 */
class SyncStore(private val db: SqlDatabase, private val names: SyncNames, private val now: () -> Long) {
    /**
     * Allows one kind for the sync account [scope] and queues what is already here. Another account than before starts
     * from nothing, so the data of one never goes to the other. Ask the user first, and say what leaves the computer:
     * see the sync contract.
     */
    fun allow(scope: String, kind: SyncKind) = db.transaction {
        require(scope.isNotBlank())
        if (state("scope") != scope) {
            forgetAll()
            db.execute("UPDATE sync_state SET scope = ?", scope)
        }
        if (db.execute("INSERT OR IGNORE INTO sync_kind (kind) VALUES (?)", kind.word) == 0) return@transaction
        // Records of this kind may have passed by while it was not allowed.
        readAgain()
        when (kind) {
            SyncKind.PREFERENCES -> Unit
            SyncKind.VIEWED -> viewedFiles().forEach { viewed(it) }
            SyncKind.DRAFT -> db.query("SELECT id FROM draft ORDER BY id") { it.long(0)!! }.forEach(::draftChanged)
        }
    }

    /** Stops one kind. What is on the server stays there, and what is here stays here. */
    fun disallow(kind: SyncKind) = db.transaction {
        db.execute("DELETE FROM sync_kind WHERE kind = ?", kind.word)
        db.execute("DELETE FROM sync_record WHERE kind = ?", kind.word)
        Unit
    }

    fun status(): SyncStatus = SyncStatus(
        kinds = SyncKind.entries.filter(::allowed).toSet(),
        waiting = db.number("SELECT count(DISTINCT record) FROM sync_change WHERE refused = 0").toInt(),
        refused = db.number("SELECT count(*) FROM sync_change WHERE refused = 1").toInt(),
        finishedAt = db.query("SELECT finished_at FROM sync_state") { it.long(0) }.firstOrNull(),
        problem = named<SyncProblem>(state("problem")),
    )

    /** The end of a round: null when it finished. */
    fun ended(problem: SyncProblem?) = db.transaction {
        db.execute("UPDATE sync_state SET problem = ?", problem?.name)
        if (problem == null) db.execute("UPDATE sync_state SET finished_at = ?", now())
        Unit
    }

    fun preferencesChanged(encoded: String) = db.transaction {
        change(SyncKind.PREFERENCES, PREFERENCES_RECORD, null, SyncValue.Preferences(encoded))
    }

    /** The preferences of the user from any device, for a start of the app; null when there are none. */
    fun preferences(): String? = db.query(
        """
        SELECT coalesce((SELECT value FROM sync_change WHERE record = sync_record.id ORDER BY id DESC LIMIT 1), value)
        FROM sync_record WHERE kind = ?
        """,
        SyncKind.PREFERENCES.word,
    ) { it.text(0) }.firstOrNull()?.let { (decoded(it) as? SyncValue.Preferences)?.encoded }

    internal fun viewed(file: RevisionKey, viewed: Boolean = true) =
        SyncValue.Viewed(file).let { change(SyncKind.VIEWED, names.recordOf(file), file.key, it.takeIf { viewed }, subject = it) }

    internal fun draftChanged(id: Long) {
        if (!allowed(SyncKind.DRAFT)) return
        db.execute("UPDATE draft SET record = ? WHERE id = ? AND record IS NULL", names.unique(), id)
        val (record, draft) = drafts("draft.id = ?", id).firstOrNull() ?: return
        change(SyncKind.DRAFT, record, draft.key, SyncValue.Text(draft.copy(id = null)))
    }

    /** Call it before the draft is gone. */
    internal fun draftDeleted(id: Long) {
        val (record, draft) = drafts("draft.record IS NOT NULL AND draft.id = ?", id).firstOrNull() ?: return
        change(SyncKind.DRAFT, record, draft.key, null)
    }

    /** A new account or review is here: what the server has for it can be shown now. */
    internal fun arrived(newAccount: Boolean) {
        if (newAccount) readAgain()
        db.query(
            """
            SELECT id, record_id, kind, latest, value FROM sync_record
            WHERE shown = 0 AND value IS NOT NULL AND id NOT IN (SELECT record FROM sync_change)
            """,
        ) { it.long(0)!! to SyncRecord(it.text(2)!!, it.text(1)!!, it.long(3)!!, decoded(it.text(4)), deleted = false) }
            .forEach { (row, record) -> show(row, record) }
    }

    /**
     * A change that was not handed out yet is replaced: the server never knew it. One that was may have arrived, so it
     * keeps its place and its id, and the new one follows it.
     */
    private fun change(kind: SyncKind, id: String, key: ReviewKey?, value: SyncValue?, subject: SyncValue? = null) {
        if (!allowed(kind)) return
        val row = row(kind, id, key, subject) ?: return
        db.execute("DELETE FROM sync_change WHERE record = ? AND (sent = 0 OR refused = 1)", row)
        val version = db.number("SELECT version FROM sync_record WHERE id = ?", row)
        val maybeThere = db.number("SELECT count(*) FROM sync_change WHERE record = ?", row) > 0
        if (value == null && version == 0L && !maybeThere) {
            // It was never sent, so there is nothing to delete on the server.
            db.execute("DELETE FROM sync_record WHERE id = ? AND latest = 0", row)
            return
        }
        queue(row, version, value)
    }

    private fun queue(row: Long, base: Long, value: SyncValue?) {
        db.execute(
            "INSERT INTO sync_change (record, mutation, base, value, modified_at) VALUES (?, ?, ?, ?, ?)",
            row, names.unique(), base, value?.let(::encoded), now(),
        )
    }

    /**
     * Null when the account is not on this device. [subject] is the marked file: a deletion has only the record's id,
     * which does not say the file.
     */
    private fun row(kind: SyncKind, id: String, key: ReviewKey?, subject: SyncValue?): Long? {
        val account = key?.let {
            db.query("SELECT id FROM account WHERE host = ? AND login = ?", it.host, it.account) { row -> row.long(0) }
                .firstOrNull() ?: return null
        }
        db.execute(
            "INSERT OR IGNORE INTO sync_record (account_id, kind, record_id, subject) VALUES (?, ?, ?, ?)",
            account, kind.word, id, subject?.let(::encoded),
        )
        // A deletion that came first could not say whose record it was.
        db.execute(
            """
            UPDATE sync_record SET account_id = coalesce(account_id, ?), subject = coalesce(subject, ?)
            WHERE kind = ? AND record_id = ?
            """,
            account, subject?.let(::encoded), kind.word, id,
        )
        return db.number("SELECT id FROM sync_record WHERE kind = ? AND record_id = ?", kind.word, id)
    }

    /** Where the next pull starts; null is the beginning. */
    fun cursor(): String? = state("cursor")

    /**
     * Takes over one page. Records may come twice and in any order. One with a change that was not answered yet waits,
     * so that the server and not this device decides which of the two holds. [cursor] is null for a full reading.
     */
    fun savePage(records: List<SyncRecord>, cursor: String?) = db.transaction {
        for (record in records) {
            val kind = kindOf(record.kind)?.takeIf(::allowed) ?: continue
            if (record.value != null && record.value.kind != kind) continue
            // A payload from a newer app.
            if (!record.deleted && record.value == null) continue
            // A deletion is remembered even when the record was never here: an older state may still arrive.
            val row = row(kind, record.id, record.value?.reviewKey, record.value as? SyncValue.Viewed) ?: continue
            if (latest(row, record)) settle(row)
        }
        if (cursor != null) db.execute("UPDATE sync_state SET cursor = ?", cursor)
    }

    /**
     * The end of a full reading, after the server refused the cursor: what it no longer has is deleted here too, except
     * a change that waits and the text of a draft. Such a draft stays on this device alone until it is changed.
     */
    fun finishFullReading(seen: Set<Pair<String, String>>, cursor: String) = db.transaction {
        val gone = db.query("SELECT id, kind, record_id FROM sync_record") { Triple(it.long(0)!!, it.text(1)!!, it.text(2)!!) }
            .filter { (_, kind, id) -> (kind to id) !in seen }
        for ((row, kind, id) in gone) {
            val waits = db.number("SELECT count(*) FROM sync_change WHERE record = ?", row) > 0
            if (waits) {
                db.execute("UPDATE sync_change SET base = 0 WHERE record = ?", row)
                db.execute("UPDATE sync_record SET version = 0, latest = 0, value = NULL WHERE id = ?", row)
                continue
            }
            if (kind == SyncKind.VIEWED.word) show(row, SyncRecord(kind, id, 0, null, deleted = true))
            if (kind == SyncKind.DRAFT.word) db.execute("UPDATE draft SET record = NULL WHERE record = ?", id)
            db.execute("DELETE FROM sync_record WHERE id = ?", row)
        }
        db.execute("UPDATE sync_state SET cursor = ?", cursor)
        Unit
    }

    /** The changes to send, oldest first and at most one for a record. From here on each of them may have arrived. */
    fun pending(): List<SyncMutation> = db.transaction {
        val first = "SELECT min(id) FROM sync_change WHERE refused = 0 GROUP BY record"
        db.execute("UPDATE sync_change SET sent = 1 WHERE id IN ($first)")
        db.query(
            """
            SELECT mutation, record_id, kind, base, sync_change.value, modified_at FROM sync_change
            JOIN sync_record ON sync_record.id = record WHERE sync_change.id IN ($first) ORDER BY sync_change.id
            """,
        ) {
            SyncMutation(it.text(0)!!, it.text(1)!!, kindOf(it.text(2)!!)!!, it.long(3)!!, decoded(it.text(4)), it.long(5)!!)
        }
    }

    /** Takes over the answers to [pending]. An answer that comes twice, or after the change was given up, does nothing. */
    fun savePush(answers: List<SyncAnswer>) = db.transaction {
        for (answer in answers) {
            val (row, change) = db.query("SELECT record, id FROM sync_change WHERE mutation = ?", answer.mutation) { it.long(0)!! to it.long(1)!! }
                .firstOrNull() ?: continue
            val ours = decoded(db.query("SELECT value FROM sync_change WHERE id = ?", change) { it.text(0) }.first())
            db.execute("DELETE FROM sync_change WHERE id = ?", change)
            val record = answer.record
            val newest = latest(row, record)
            val later = db.number("SELECT count(*) FROM sync_change WHERE record = ?", row) > 0
            when (answer.outcome) {
                // The answer to a repeated change may already tell of a newer one from elsewhere.
                SyncOutcome.APPLIED -> if (record.kind == SyncKind.DRAFT.word && record.value != ours && later) merge(row, record, ours)
                else db.execute(
                    "UPDATE sync_record SET version = ?, shown = CASE WHEN ? THEN 1 ELSE shown END WHERE id = ?",
                    record.version, if (newest && record.value == ours) 1 else 0, row,
                )
                SyncOutcome.SUPERSEDED -> db.execute("UPDATE sync_record SET version = ? WHERE id = ?", record.version, row)
                SyncOutcome.CONFLICT -> merge(row, record, ours)
            }
            db.execute("UPDATE sync_change SET base = (SELECT version FROM sync_record WHERE id = ?) WHERE record = ?", row, row)
            settle(row)
        }
    }

    /** The server will never take this change. It stays listed, and a new change of the same record replaces it. */
    fun refuse(mutation: String): Boolean =
        db.execute("UPDATE sync_change SET refused = 1 WHERE mutation = ?", mutation) == 1

    /** [ours] was made on an old version. A newer change from here, if there is one, stands for it. */
    private fun merge(row: Long, record: SyncRecord, ours: SyncValue?) {
        val newest = db.query("SELECT value FROM sync_change WHERE record = ? ORDER BY id DESC LIMIT 1", row) { it.text(0) }
        val mine = if (newest.isEmpty()) ours else decoded(newest.first())
        db.execute("DELETE FROM sync_change WHERE record = ?", row)
        db.execute("UPDATE sync_record SET version = ? WHERE id = ?", record.version, row)
        when (mergeDrafts(mine, record.value)) {
            DraftMerge.TAKE_THEIRS -> db.execute("UPDATE sync_record SET shown = 0 WHERE id = ?", row)
            DraftMerge.KEEP_OURS -> queue(row, record.version, mine)
            DraftMerge.KEEP_BOTH -> {
                // The draft the user is writing in keeps its local id; theirs appears beside it.
                val here = db.query("SELECT id FROM draft WHERE record = ?", record.id) { it.long(0)!! }.firstOrNull()
                db.execute("UPDATE draft SET record = NULL WHERE record = ?", record.id)
                here?.let(::draftChanged)
                db.execute("UPDATE sync_record SET shown = 0 WHERE id = ?", row)
            }
        }
    }

    /** Remembers the newest state of the server. False when this one is old. */
    private fun latest(row: Long, record: SyncRecord): Boolean = db.execute(
        "UPDATE sync_record SET latest = ?, value = ?, shown = 0 WHERE id = ? AND latest < ?",
        record.version, record.value?.let(::encoded), row, record.version,
    ) == 1

    /** Shows the newest state of the server, unless a change from here has no answer yet. */
    private fun settle(row: Long) {
        if (db.number("SELECT count(*) FROM sync_change WHERE record = ?", row) > 0) return
        db.query("SELECT kind, record_id, latest, value FROM sync_record WHERE id = ? AND shown = 0", row) {
            SyncRecord(it.text(0)!!, it.text(1)!!, it.long(2)!!, decoded(it.text(3)), deleted = it.text(3) == null)
        }.forEach { show(row, it) }
    }

    /** Changes the marks and drafts themselves, without queueing that as a change of the user. */
    private fun show(row: Long, record: SyncRecord) {
        val shown = when (val value = record.value) {
            is SyncValue.Preferences -> true
            is SyncValue.Viewed -> review(value.file.key)?.let { review ->
                db.execute("INSERT OR IGNORE INTO viewed_file (review_id, revision, path) VALUES (?, ?, ?)", review, value.file.revision, value.file.path)
            } != null
            is SyncValue.Text -> showDraft(record.id, value.draft)
            null -> {
                if (record.kind == SyncKind.DRAFT.word) db.execute("DELETE FROM draft WHERE record = ?", record.id)
                val subject = db.query("SELECT subject FROM sync_record WHERE id = ?", row) { it.text(0) }.first()
                (decoded(subject) as? SyncValue.Viewed)?.file?.let { file ->
                    db.execute(
                        "DELETE FROM viewed_file WHERE review_id = ? AND revision = ? AND path = ?",
                        review(file.key), file.revision, file.path,
                    )
                }
                true
            }
        }
        db.execute("UPDATE sync_record SET version = latest, shown = ? WHERE id = ?", if (shown) 1 else 0, row)
    }

    private fun showDraft(record: String, draft: Draft): Boolean {
        val review = review(draft.key) ?: return false
        db.execute("DELETE FROM draft WHERE record = ? AND review_id <> ?", record, review)
        val place = arrayOf<Any?>(draft.revision, draft.anchor?.path, draft.anchor?.side?.name, draft.anchor?.line, draft.replyTo, draft.body, now())
        val changed = db.execute(
            "UPDATE draft SET revision = ?, path = ?, side = ?, line = ?, reply_to = ?, body = ?, changed_at = ? WHERE record = ?",
            *place, record,
        )
        if (changed == 0) db.execute(
            """
            INSERT INTO draft (revision, path, side, line, reply_to, body, changed_at, record, review_id)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """,
            *place, record, review,
        )
        return true
    }

    private fun allowed(kind: SyncKind): Boolean = db.number("SELECT count(*) FROM sync_kind WHERE kind = ?", kind.word) > 0

    private fun forgetAll() {
        db.execute("DELETE FROM sync_record")
        db.execute("DELETE FROM sync_kind")
        db.execute("UPDATE draft SET record = NULL")
        db.execute("UPDATE sync_state SET scope = NULL, cursor = NULL, finished_at = NULL, problem = NULL")
    }

    private fun readAgain() = db.execute("UPDATE sync_state SET cursor = NULL")

    private fun state(column: String): String? = db.query("SELECT $column FROM sync_state") { it.text(0) }.firstOrNull()

    private fun review(key: ReviewKey): Long? = db.query(
        """
        SELECT review.id FROM review JOIN account ON account.id = account_id
        WHERE host = ? AND login = ? AND owner = ? AND name = ? AND number = ?
        """,
        key.host, key.account, key.owner, key.repo, key.number,
    ) { it.long(0) }.firstOrNull()

    private fun viewedFiles(): List<RevisionKey> = db.query(
        """
        SELECT host, login, owner, name, number, viewed_file.revision, path FROM viewed_file
        JOIN review ON review.id = review_id JOIN account ON account.id = account_id
        """,
    ) { RevisionKey(keyOf(it), it.text(5)!!, it.text(6)!!) }

    private fun drafts(condition: String, id: Long): List<Pair<String, Draft>> = db.query(
        """
        SELECT host, login, owner, name, number, draft.revision, body, path, side, line, reply_to, draft.record FROM draft
        JOIN review ON review.id = review_id JOIN account ON account.id = account_id WHERE $condition
        """,
        id,
    ) {
        val key = keyOf(it)
        val anchor = anchorOf(key, it.text(5), it.text(7), it.text(8), it.long(9))
        it.text(11)!! to Draft(key, it.text(5)!!, it.text(6)!!, anchor, it.long(10).takeIf { anchor == null })
    }

    private fun keyOf(row: SqlRow) =
        ReviewKey(row.text(0)!!, row.text(1)!!, row.text(2)!!, row.text(3)!!, row.long(4)!!.toInt())
}

private fun kindOf(word: String): SyncKind? = SyncKind.entries.firstOrNull { it.word == word }

private val SyncValue.reviewKey: ReviewKey?
    get() = when (this) {
        is SyncValue.Preferences -> null
        is SyncValue.Viewed -> file.key
        is SyncValue.Text -> draft.key
    }

/** The form in the local file. It never leaves the computer; the contract has the one for the server. */
private fun encoded(value: SyncValue): String = buildJsonObject {
    value.reviewKey?.let { key ->
        put("host", key.host)
        put("account", key.account)
        put("owner", key.owner)
        put("repo", key.repo)
        put("number", key.number)
    }
    when (value) {
        is SyncValue.Preferences -> put("preferences", value.encoded)
        is SyncValue.Viewed -> {
            put("revision", value.file.revision)
            put("viewed", value.file.path)
        }
        is SyncValue.Text -> {
            put("revision", value.draft.revision)
            put("body", value.draft.body)
            value.draft.anchor?.let { anchor ->
                put("path", anchor.path)
                put("side", anchor.side.name)
                put("line", anchor.line)
            }
            value.draft.replyTo?.let { put("reply_to", it) }
        }
    }
}.toString()

private fun decoded(text: String?): SyncValue? {
    val json = text?.let { Json.parseToJsonElement(it) as JsonObject } ?: return null
    json.text("preferences")?.let { return SyncValue.Preferences(it) }
    val key = ReviewKey(
        json.text("host")!!, json.text("account")!!, json.text("owner")!!, json.text("repo")!!, json.text("number")!!.toInt(),
    )
    val revision = json.text("revision")!!
    json.text("viewed")?.let { return SyncValue.Viewed(RevisionKey(key, revision, it)) }
    val anchor = anchorOf(key, revision, json.text("path"), json.text("side"), json.text("line")?.toLong())
    return SyncValue.Text(Draft(key, revision, json.text("body")!!, anchor, json.text("reply_to")?.toLong()))
}
