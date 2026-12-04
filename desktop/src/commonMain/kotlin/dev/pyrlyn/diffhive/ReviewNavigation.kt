package dev.pyrlyn.diffhive

/**
 * A local layout preference, not a review status. All desktop renderers and a
 * later web renderer use the same values and transitions.
 */
enum class ReviewViewMode { BOARD_AND_READER, READER_ONLY }

data class ReviewViewPreferences(
    val mode: ReviewViewMode = ReviewViewMode.BOARD_AND_READER,
    val windowMaterial: WindowMaterialPreference = WindowMaterialPreference.SYSTEM,
    val reduceTransparency: Boolean = false,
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
    fun encode(preferences: ReviewViewPreferences): String {
        val mode = when (preferences.mode) {
            ReviewViewMode.BOARD_AND_READER -> "board-and-reader"
            ReviewViewMode.READER_ONLY -> "reader-only"
        }
        val material = when (preferences.windowMaterial) {
            WindowMaterialPreference.SYSTEM -> "system"
            WindowMaterialPreference.OPAQUE -> "opaque"
            WindowMaterialPreference.TRANSLUCENT -> "translucent"
        }
        val reduced = if (preferences.reduceTransparency) "reduce" else "auto"
        return "v3:$mode:$material:$reduced"
    }

    fun decode(stored: String?): ReviewViewPreferences {
        // The previous single-value record retains its mode, using the new
        // default for material. Unknown versions never opt into transparency.
        if (stored == "v1:board-and-reader") return ReviewViewPreferences()
        if (stored == "v1:reader-only") return ReviewViewPreferences(ReviewViewMode.READER_ONLY)
        val parts = stored?.split(':') ?: return ReviewViewPreferences()
        if (!((parts.size == 3 && parts[0] == "v2") || (parts.size == 4 && parts[0] == "v3"))) return ReviewViewPreferences()
        val mode = when (parts[1]) {
            "board-and-reader" -> ReviewViewMode.BOARD_AND_READER
            "reader-only" -> ReviewViewMode.READER_ONLY
            else -> return ReviewViewPreferences()
        }
        val material = when (parts[2]) {
            "system" -> WindowMaterialPreference.SYSTEM
            "opaque" -> WindowMaterialPreference.OPAQUE
            "translucent" -> WindowMaterialPreference.TRANSLUCENT
            else -> return ReviewViewPreferences()
        }
        val reduced = if (parts.size == 3) false else when (parts[3]) {
            "auto" -> false
            "reduce" -> true
            else -> return ReviewViewPreferences()
        }
        return ReviewViewPreferences(mode, material, reduced)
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

/** Same reader tabs and state transitions in every renderer. */
enum class ReaderTab { REVIEW, FILES, CHECKS, DISCUSSION }
