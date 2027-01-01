package dev.pyrlyn.diffhive

/*
 * Names that a screen reader says where the screen shows a symbol, a colour or a position instead of words.
 * Each one contains the visible words, so that voice control finds the control by what is on the screen.
 */

internal fun checkLabel(state: CheckState): String = when (state) {
    CheckState.PASSING -> "CI passed"
    CheckState.PENDING -> "CI pending"
    CheckState.FAILING -> "CI failed"
    CheckState.UNKNOWN -> "CI unknown"
}

/** A card on the board; its lane shows the checks only by position. */
internal fun spokenReview(item: ReviewItem): String =
    "#${item.key.number} ${item.title}, ${item.key.repo}, ${checkLabel(item.checks)}"

/** A file in the outline or the chips, where a check mark or nothing at all shows that it was viewed. */
internal fun spokenFile(path: String, viewed: Boolean): String = if (viewed) "$path, viewed" else "$path, not viewed"

/** A diff row, where a colour and a sign show the kind. [row] is the number on the screen. */
internal fun spokenDiffLine(row: Int, line: DiffLine): String {
    val kind = when (line.kind) {
        DiffKind.CONTEXT -> "unchanged"
        DiffKind.ADDED -> "added"
        DiffKind.REMOVED -> "removed"
    }
    return "Row $row, $kind: ${line.text.trim().ifEmpty { "blank" }}"
}

/** Says which file the button marks; its text is only "Mark viewed" or "Viewed". */
internal fun spokenViewedAction(path: String, viewed: Boolean): String =
    if (viewed) "Viewed, $path" else "Mark viewed, $path"
