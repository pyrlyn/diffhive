package dev.pyrlyn.diffhive

/**
 * What can be synced: only data that belongs to the user. Everything the host sent, such as titles, diffs and comments,
 * is read from the host by each device and has no kind here. [word] is the kind's name in the contract.
 */
enum class SyncKind(val word: String) { PREFERENCES("preferences"), VIEWED("viewed"), DRAFT("draft") }

sealed interface SyncValue {
    val kind: SyncKind

    /** The form of [ReviewViewPreferencesCodec]. */
    data class Preferences(val encoded: String) : SyncValue {
        override val kind get() = SyncKind.PREFERENCES
    }

    /** The user has viewed this file. Taking the mark back deletes the record. */
    data class Viewed(val file: RevisionKey) : SyncValue {
        override val kind get() = SyncKind.VIEWED
    }

    /** [draft] without its local id, which means nothing on another device. */
    data class Text(val draft: Draft) : SyncValue {
        init {
            require(draft.id == null)
        }

        override val kind get() = SyncKind.DRAFT
    }
}

/**
 * What the server has for one record. [value] is null for a deleted record, and for one this version of the app cannot
 * read; [deleted] tells them apart. [version] only grows.
 */
data class SyncRecord(val kind: String, val id: String, val version: Long, val value: SyncValue?, val deleted: Boolean)

/**
 * One change to send. [mutation] is the same on every try, so a change whose answer was lost is applied once. [base] is
 * the version it was made on, 0 for a new record. A null [value] deletes the record.
 */
data class SyncMutation(val mutation: String, val id: String, val kind: SyncKind, val base: Long, val value: SyncValue?, val modifiedAt: Long)

enum class SyncOutcome {
    APPLIED,

    /** A newer write won; the record has it. */
    SUPERSEDED,

    /** The change was made on an old version of a [SyncKind.DRAFT]. */
    CONFLICT,
}

/** [record] is what the server has now: the new state when applied, the one that won otherwise. */
data class SyncAnswer(val mutation: String, val outcome: SyncOutcome, val record: SyncRecord)

/** What becomes of a draft that was changed here and elsewhere. Text the user wrote is never dropped. */
enum class DraftMerge {
    /** Both say the same, or it was only deleted here: the other device's state holds. */
    TAKE_THEIRS,

    /** It was only deleted there: the text from here is sent again. */
    KEEP_OURS,

    /** Two texts: theirs keeps the record, ours becomes a draft of its own. */
    KEEP_BOTH,
}

/** Null is "deleted" on both sides. */
fun mergeDrafts(ours: SyncValue?, theirs: SyncValue?): DraftMerge = when {
    ours == theirs || ours == null -> DraftMerge.TAKE_THEIRS
    theirs == null -> DraftMerge.KEEP_OURS
    else -> DraftMerge.KEEP_BOTH
}

/** Why the last round did not finish. */
enum class SyncProblem { OFFLINE, SIGN_IN, QUOTA, APP_TOO_OLD }

/** All there is to show about sync. [refused] changes are kept here, and the server will never take them. */
data class SyncStatus(
    val kinds: Set<SyncKind>,
    val waiting: Int,
    val refused: Int,
    val finishedAt: Long?,
    val problem: SyncProblem?,
)

/** Names for records and changes. [digest] is the lowercase hex SHA-256 of a text in UTF-8. */
interface SyncNames {
    fun unique(): String
    fun digest(text: String): String
}

internal const val PREFERENCES_RECORD = "window"

/** Two devices that mark the same file make the same record. Owner and repository are case-insensitive on the host. */
internal fun SyncNames.recordOf(file: RevisionKey): String = with(file.key) {
    digest(listOf(host, account, owner.lowercase(), repo.lowercase(), "$number", file.revision, file.path).joinToString("\u0000"))
}
