package dev.pyrlyn.diffhive

/** One row of a result. Columns are counted from 0. */
interface SqlRow {
    fun text(column: Int): String?
    fun long(column: Int): Long?
}

/**
 * One connection to one SQLite file, the only part of the storage that differs between platforms. An argument is a
 * String, an Int, a Long or null, and always travels apart from the statement.
 */
interface SqlDatabase : AutoCloseable {
    /** Runs one statement and returns how many rows it changed. */
    fun execute(sql: String, vararg arguments: Any?): Int

    fun <T> query(sql: String, vararg arguments: Any?, read: (SqlRow) -> T): List<T>

    /** All of [block] or nothing of it, also when it throws. A transaction inside another one joins it. */
    fun <T> transaction(block: () -> T): T
}

/** The statements that lead from version [to] - 1 of the file to version [to]. Never edit one that was released. */
class Migration(val to: Int, val statements: List<String>)

sealed interface DatabaseState {
    data object Ready : DatabaseState

    /** Written by a newer Diffhive. It is left as it is: reading it with older rules could lose data. */
    data class TooNew(val version: Int, val supported: Int) : DatabaseState

    /** An SQLite file of another program. */
    data object Foreign : DatabaseState
}

/** "Dhiv": marks the file as Diffhive's, so that the file of another program is never changed. */
private const val APPLICATION_ID = 0x44686976L

/**
 * Brings the file to the newest version in one transaction: after a failure or a stop in the middle it still has its
 * old version and all its data.
 */
fun SqlDatabase.migrate(migrations: List<Migration> = SCHEMA): DatabaseState = transaction {
    require(migrations.map { it.to } == (1..migrations.size).toList()) { "Migrations must go up by one from 1" }
    val version = number("PRAGMA user_version").toInt()
    val application = number("PRAGMA application_id")
    val empty = number("SELECT count(*) FROM sqlite_master") == 0L
    when {
        application != APPLICATION_ID && !(empty && application == 0L && version == 0) -> DatabaseState.Foreign
        version > migrations.size -> DatabaseState.TooNew(version, migrations.size)
        else -> {
            for (migration in migrations.drop(version)) migration.statements.forEach { execute(it) }
            // A pragma takes no arguments; both values are numbers from this file.
            if (version < migrations.size) {
                execute("PRAGMA application_id = $APPLICATION_ID")
                execute("PRAGMA user_version = ${migrations.size}")
            }
            DatabaseState.Ready
        }
    }
}

internal fun SqlDatabase.number(sql: String, vararg arguments: Any?): Long =
    query(sql, *arguments) { it.long(0) }.firstOrNull() ?: 0L

/**
 * `review` is the identity everything else hangs on. A review that left the inbox stays with `listed = 0`, because a
 * draft or a viewed mark may still belong to it. There is no column for a credential.
 */
internal val SCHEMA = listOf(
    Migration(
        1,
        listOf(
            """
            CREATE TABLE account (
                id INTEGER PRIMARY KEY,
                host TEXT NOT NULL CHECK (trim(host) <> ''),
                login TEXT NOT NULL CHECK (trim(login) <> ''),
                UNIQUE (host, login)
            ) STRICT
            """,
            """
            CREATE TABLE repository (
                account_id INTEGER NOT NULL REFERENCES account (id) ON DELETE CASCADE,
                owner TEXT NOT NULL COLLATE NOCASE,
                name TEXT NOT NULL COLLATE NOCASE,
                synced_at INTEGER NOT NULL,
                truncated INTEGER NOT NULL CHECK (truncated IN (0, 1)),
                PRIMARY KEY (account_id, owner, name)
            ) STRICT
            """,
            """
            CREATE TABLE review (
                id INTEGER PRIMARY KEY,
                account_id INTEGER NOT NULL REFERENCES account (id) ON DELETE CASCADE,
                owner TEXT NOT NULL COLLATE NOCASE CHECK (trim(owner) <> ''),
                name TEXT NOT NULL COLLATE NOCASE CHECK (trim(name) <> ''),
                number INTEGER NOT NULL CHECK (number > 0),
                revision TEXT NOT NULL,
                title TEXT NOT NULL,
                author TEXT NOT NULL,
                summary TEXT NOT NULL,
                checks TEXT NOT NULL,
                listed INTEGER NOT NULL CHECK (listed IN (0, 1)),
                position INTEGER NOT NULL,
                seen_at INTEGER NOT NULL,
                UNIQUE (account_id, owner, name, number)
            ) STRICT
            """,
            """
            CREATE TABLE viewed_file (
                review_id INTEGER NOT NULL REFERENCES review (id) ON DELETE CASCADE,
                revision TEXT NOT NULL,
                path TEXT NOT NULL,
                PRIMARY KEY (review_id, revision, path)
            ) STRICT, WITHOUT ROWID
            """,
            """
            CREATE TABLE cached_diff (
                id INTEGER PRIMARY KEY,
                review_id INTEGER NOT NULL REFERENCES review (id) ON DELETE CASCADE,
                revision TEXT NOT NULL,
                size INTEGER NOT NULL,
                used_at INTEGER NOT NULL,
                UNIQUE (review_id, revision)
            ) STRICT
            """,
            """
            CREATE TABLE cached_file (
                diff_id INTEGER NOT NULL REFERENCES cached_diff (id) ON DELETE CASCADE,
                position INTEGER NOT NULL,
                old_path TEXT,
                new_path TEXT,
                change TEXT NOT NULL,
                patch TEXT,
                PRIMARY KEY (diff_id, position),
                CHECK (old_path IS NOT NULL OR new_path IS NOT NULL)
            ) STRICT
            """,
            """
            CREATE TABLE remote_comment (
                review_id INTEGER NOT NULL REFERENCES review (id) ON DELETE CASCADE,
                remote_id INTEGER NOT NULL,
                reply_to INTEGER,
                author TEXT NOT NULL,
                body TEXT NOT NULL,
                revision TEXT,
                path TEXT,
                side TEXT,
                line INTEGER,
                created_at TEXT NOT NULL,
                PRIMARY KEY (review_id, remote_id)
            ) STRICT
            """,
            """
            CREATE TABLE draft (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                review_id INTEGER NOT NULL REFERENCES review (id) ON DELETE CASCADE,
                revision TEXT NOT NULL,
                path TEXT,
                side TEXT,
                line INTEGER,
                reply_to INTEGER,
                body TEXT NOT NULL,
                changed_at INTEGER NOT NULL
            ) STRICT
            """,
            "CREATE INDEX draft_review ON draft (review_id)",
        ),
    ),
    Migration(
        2,
        listOf(
            """
            CREATE TABLE submission (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                review_id INTEGER NOT NULL REFERENCES review (id) ON DELETE CASCADE,
                revision TEXT NOT NULL,
                verdict TEXT CHECK (verdict IN ('COMMENT', 'APPROVE', 'REQUEST_CHANGES')),
                reply_to INTEGER,
                body TEXT NOT NULL,
                draft_id INTEGER,
                state TEXT NOT NULL CHECK (state IN ('OPEN', 'SENT', 'NOT_SENT')),
                remote_id INTEGER,
                started_at INTEGER NOT NULL,
                CHECK ((verdict IS NULL) <> (reply_to IS NULL))
            ) STRICT
            """,
            // Holds for every window on this file: a second send of the same review cannot start.
            "CREATE UNIQUE INDEX submission_open ON submission (review_id) WHERE state = 'OPEN'",
            """
            CREATE TABLE submission_comment (
                submission_id INTEGER NOT NULL REFERENCES submission (id) ON DELETE CASCADE,
                position INTEGER NOT NULL,
                path TEXT NOT NULL,
                side TEXT NOT NULL CHECK (side IN ('OLD', 'NEW')),
                line INTEGER NOT NULL CHECK (line > 0),
                body TEXT NOT NULL,
                draft_id INTEGER,
                PRIMARY KEY (submission_id, position)
            ) STRICT
            """,
            """
            CREATE TABLE submission_known (
                submission_id INTEGER NOT NULL REFERENCES submission (id) ON DELETE CASCADE,
                remote_id INTEGER NOT NULL,
                PRIMARY KEY (submission_id, remote_id)
            ) STRICT, WITHOUT ROWID
            """,
        ),
    ),
    Migration(
        3,
        listOf(
            // The name of a draft on the sync server; null while it is only here.
            "ALTER TABLE draft ADD COLUMN record TEXT",
            "CREATE UNIQUE INDEX draft_record ON draft (record) WHERE record IS NOT NULL",
            """
            CREATE TABLE sync_state (
                id INTEGER PRIMARY KEY CHECK (id = 1),
                scope TEXT,
                cursor TEXT,
                finished_at INTEGER,
                problem TEXT
            ) STRICT
            """,
            "INSERT INTO sync_state (id) VALUES (1)",
            "CREATE TABLE sync_kind (kind TEXT PRIMARY KEY) STRICT, WITHOUT ROWID",
            // `latest` and `value` are the newest state of the server; `version` is the one this device builds on.
            """
            CREATE TABLE sync_record (
                id INTEGER PRIMARY KEY,
                account_id INTEGER REFERENCES account (id) ON DELETE CASCADE,
                kind TEXT NOT NULL,
                record_id TEXT NOT NULL,
                subject TEXT,
                version INTEGER NOT NULL DEFAULT 0,
                latest INTEGER NOT NULL DEFAULT 0,
                value TEXT,
                shown INTEGER NOT NULL DEFAULT 1 CHECK (shown IN (0, 1)),
                UNIQUE (kind, record_id)
            ) STRICT
            """,
            """
            CREATE TABLE sync_change (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                record INTEGER NOT NULL REFERENCES sync_record (id) ON DELETE CASCADE,
                mutation TEXT NOT NULL UNIQUE,
                base INTEGER NOT NULL,
                value TEXT,
                modified_at INTEGER NOT NULL,
                sent INTEGER NOT NULL DEFAULT 0 CHECK (sent IN (0, 1)),
                refused INTEGER NOT NULL DEFAULT 0 CHECK (refused IN (0, 1))
            ) STRICT
            """,
            "CREATE INDEX sync_change_record ON sync_change (record)",
        ),
    ),
)
