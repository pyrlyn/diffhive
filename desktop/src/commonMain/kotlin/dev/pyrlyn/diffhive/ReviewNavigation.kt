package dev.pyrlyn.diffhive

/**
 * A local layout preference, not a review status. All desktop renderers and a
 * later web renderer use the same values and transitions.
 */
enum class ReviewViewMode { BOARD_AND_READER, READER_ONLY }

data class ReviewViewPreferences(
    val mode: ReviewViewMode = ReviewViewMode.BOARD_AND_READER,
) {
    fun toggled(): ReviewViewPreferences = copy(
        mode = when (mode) {
            ReviewViewMode.BOARD_AND_READER -> ReviewViewMode.READER_ONLY
            ReviewViewMode.READER_ONLY -> ReviewViewMode.BOARD_AND_READER
        },
    )
}

/**
 * The future storage adapter owns one local preference record. This codec
 * includes no account, review content, credentials, or selected file.
 * Missing, malformed and unsupported newer records fall back to a known safe
 * default. It deliberately does not write to storage itself.
 */
object ReviewViewPreferencesCodec {
    fun encode(preferences: ReviewViewPreferences): String = when (preferences.mode) {
        ReviewViewMode.BOARD_AND_READER -> "v1:board-and-reader"
        ReviewViewMode.READER_ONLY -> "v1:reader-only"
    }

    fun decode(stored: String?): ReviewViewPreferences = when (stored) {
        "v1:reader-only" -> ReviewViewPreferences(ReviewViewMode.READER_ONLY)
        else -> ReviewViewPreferences()
    }
}

/**
 * Fixture board lanes show what check evidence is actually available. They
 * are not approval, ownership, or remotely mutable workflow states. Unknown
 * checks stay distinct from passing. The adapter may add real review
 * lifecycle data later without confusing it with CI evidence.
 */
enum class CheckLane(val evidence: CheckState) {
    FAILING(CheckState.FAILING),
    PENDING(CheckState.PENDING),
    UNKNOWN(CheckState.UNKNOWN),
    PASSING(CheckState.PASSING),
}

data class ReviewLane(val lane: CheckLane, val items: List<ReviewItem>)

enum class ReaderMove {
    PREVIOUS_REVIEW,
    NEXT_REVIEW,
    PREVIOUS_FILE,
    NEXT_FILE,
}
