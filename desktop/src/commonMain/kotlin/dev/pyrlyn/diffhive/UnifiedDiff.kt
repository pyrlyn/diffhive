package dev.pyrlyn.diffhive

/** The two versions a diff compares. Context lines are on both. */
enum class DiffSide { OLD, NEW }

enum class FileChange { ADDED, DELETED, MODIFIED, RENAMED, COPIED }

/** One row of a hunk; a line number is null on the side that does not have the line. */
data class DiffRow(
    val kind: DiffKind,
    val text: String,
    val oldLine: Int?,
    val newLine: Int?,
    /** The file ends with this line and without a line break. */
    val endsWithoutNewline: Boolean = false,
)

/** A run of rows. [heading] is the enclosing function or section, when git found one. */
data class DiffHunk(val oldStart: Int, val newStart: Int, val heading: String, val rows: List<DiffRow>)

/** Why the rows of a file are not all there. Such a file must never look fully shown. */
enum class DiffGap {
    /** The text ends in the middle of a hunk. */
    CUT_OFF,

    /** More rows, or a longer row, than [DiffLimits] allows. */
    TOO_LARGE,

    /** A part that is not a two-sided unified diff, such as the diff of a merge. */
    UNREADABLE,

    /** The host sent no rows, as GitHub does for a large file. */
    NOT_PROVIDED,
}

data class FileDiff(
    /** Null for an added file. */
    val oldPath: String?,
    /** Null for a deleted file. */
    val newPath: String?,
    val change: FileChange,
    val hunks: List<DiffHunk> = emptyList(),
    /** Git has no rows for it. */
    val binary: Boolean = false,
    val gap: DiffGap? = null,
) {
    init {
        require(oldPath != null || newPath != null)
    }

    /** The name a host knows the file by in this diff: the new one, or the old one of a deleted file. */
    val path: String get() = newPath ?: oldPath.orEmpty()
}

/** A diff comes from outside, so its size is not trusted. */
data class DiffLimits(val rowsPerFile: Int = 50_000, val charsPerRow: Int = 10_000)

/**
 * Reads the output of `git diff` (also of `git show` and a host's `.diff` address). Never fails: what cannot be read is
 * left out and named by [FileDiff.gap]. Text before the first file, such as a commit message, is skipped.
 */
fun parseUnifiedDiff(text: String, limits: DiffLimits = DiffLimits()): List<FileDiff> {
    val reader = LineReader(text)
    val files = mutableListOf<FileDiff>()
    while (reader.hasNext) {
        if (reader.peek().startsWith(FILE_START)) files += readFile(reader, limits) else reader.skip()
    }
    return files
}

/** One file of a host that sends its rows apart from its names, as GitHub's `patch`; [patch] is null when it sent none. */
fun fileDiffOf(
    oldPath: String?,
    newPath: String?,
    change: FileChange,
    patch: String?,
    limits: DiffLimits = DiffLimits(),
): FileDiff {
    if (patch == null) return FileDiff(oldPath, newPath, change, gap = DiffGap.NOT_PROVIDED)
    val body = HunkReader(LineReader(patch), limits).read()
    return FileDiff(oldPath, newPath, change, body.hunks, gap = body.gap)
}

private const val FILE_START = "diff --"
private const val NO_FILE = "/dev/null"

private class LineReader(private val text: String) {
    private var at = 0
    private var end = lineEnd()

    val hasNext: Boolean get() = at < text.length

    fun peek(): String = text.substring(at, end)

    fun first(): Char? = if (at < end) text[at] else null

    fun skip() {
        at = end + 1
        end = lineEnd()
    }

    /** The line with at most [max] characters, and whether that was all of it. Only `\n` ends a line: `\r` is text. */
    fun next(max: Int): Pair<String, Boolean> {
        var stop = minOf(end, at + max)
        val whole = stop == end
        if (!whole && stop > at && text[stop - 1].isHighSurrogate()) stop--
        return (text.substring(at, stop) to whole).also { skip() }
    }

    private fun lineEnd(): Int = if (at >= text.length) text.length else text.indexOf('\n', at).let { if (it < 0) text.length else it }
}

private fun readFile(reader: LineReader, limits: DiffLimits): FileDiff {
    val names = namesOfGitLine(reader.peek())
    reader.skip()
    var oldPath = names?.first
    var newPath = names?.second
    var change = FileChange.MODIFIED
    var binary = false
    var body = HunkReader.Body(emptyList(), null)
    while (reader.hasNext) {
        val line = reader.peek()
        if (line.startsWith("@@")) {
            body = HunkReader(reader, limits).read()
            break
        }
        if (line.startsWith(FILE_START)) break
        reader.skip()
        when {
            line.startsWith("new file mode") -> change = FileChange.ADDED
            line.startsWith("deleted file mode") -> change = FileChange.DELETED
            line.startsWith("rename from ") -> oldPath = unquoted(line.removePrefix("rename from "))
            line.startsWith("copy from ") -> oldPath = unquoted(line.removePrefix("copy from "))
            line.startsWith("rename to ") -> {
                change = FileChange.RENAMED
                newPath = unquoted(line.removePrefix("rename to "))
            }
            line.startsWith("copy to ") -> {
                change = FileChange.COPIED
                newPath = unquoted(line.removePrefix("copy to "))
            }
            line.startsWith("--- ") -> pathOf(line.removePrefix("--- "), "a/")?.let { oldPath = it }
            line.startsWith("+++ ") -> pathOf(line.removePrefix("+++ "), "b/")?.let { newPath = it }
            line.startsWith("Binary files ") || line == "GIT binary patch" -> binary = true
        }
    }
    // Without a name the file is still shown, as unreadable, instead of being dropped.
    val known = oldPath ?: newPath
    return FileDiff(
        oldPath = (oldPath ?: known ?: "?").takeIf { change != FileChange.ADDED },
        newPath = (newPath ?: known ?: "?").takeIf { change != FileChange.DELETED },
        change = change,
        hunks = body.hunks,
        binary = binary,
        gap = body.gap ?: if (known == null) DiffGap.UNREADABLE else null,
    )
}

/** Reads hunks up to the next file. The counts in a hunk's header say which lines are its rows, whatever they look like. */
private class HunkReader(private val reader: LineReader, private val limits: DiffLimits) {
    class Body(val hunks: List<DiffHunk>, val gap: DiffGap?)

    private val hunks = mutableListOf<DiffHunk>()
    private var gap: DiffGap? = null
    private var left = limits.rowsPerFile

    fun read(): Body {
        while (reader.hasNext && !reader.peek().startsWith(FILE_START)) {
            val header = HUNK.matchEntire(reader.peek())
            when {
                header != null -> {
                    reader.skip()
                    readHunk(header)
                }
                // A merge has one more `@` and a column for each parent; anything else here belongs to no hunk.
                reader.peek().isNotEmpty() -> skipAs(DiffGap.UNREADABLE)
                else -> reader.skip()
            }
        }
        return Body(hunks, gap)
    }

    private fun skipAs(why: DiffGap) {
        gap = gap ?: why
        reader.skip()
    }

    private fun readHunk(header: MatchResult) {
        val (oldFrom, oldCount, newFrom, newCount, heading) = header.destructured
        val numbers = listOf(oldFrom, oldCount.ifEmpty { "1" }, newFrom, newCount.ifEmpty { "1" }).map { it.toIntOrNull() }
        if (null in numbers) {
            gap = gap ?: DiffGap.UNREADABLE
            return
        }
        val (oldStart, oldRows, newStart, newRows) = numbers.filterNotNull()
        val rows = mutableListOf<DiffRow>()
        var old = 0
        var new = 0
        while (old < oldRows || new < newRows) {
            val kind = if (reader.hasNext) kindOf(reader.first()) else null
            val fits = kind != null && (kind == DiffKind.ADDED || old < oldRows) && (kind == DiffKind.REMOVED || new < newRows)
            if (!fits) {
                gap = gap ?: if (reader.hasNext) DiffGap.UNREADABLE else DiffGap.CUT_OFF
                break
            }
            val oldLine = if (kind == DiffKind.ADDED) null else oldStart + old++
            val newLine = if (kind == DiffKind.REMOVED) null else newStart + new++
            val (line, whole) = reader.next(limits.charsPerRow + 1)
            if (!whole || left == 0) gap = gap ?: DiffGap.TOO_LARGE
            if (left > 0) {
                left--
                rows += DiffRow(kind, line.drop(1), oldLine, newLine, endsWithoutNewline = takeEndMark())
            } else {
                takeEndMark()
            }
        }
        if (rows.isNotEmpty()) hunks += DiffHunk(oldStart, newStart, heading, rows)
    }

    /** `\ No newline at end of file`, in the language of the git that wrote it. */
    private fun takeEndMark(): Boolean = (reader.hasNext && reader.first() == '\\').also { if (it) reader.skip() }

    private fun kindOf(mark: Char?): DiffKind? = when (mark) {
        '+' -> DiffKind.ADDED
        '-' -> DiffKind.REMOVED
        // Some tools strip the space of an empty context line.
        ' ', null -> DiffKind.CONTEXT
        else -> null
    }

    private companion object {
        val HUNK = Regex("""@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@ ?(.*)""")
    }
}

/**
 * The names in `diff --git a/x b/x`. An unquoted line with spaces is only clear when both names are equal, which holds
 * whenever no other line of the header names them.
 */
private fun namesOfGitLine(line: String): Pair<String, String>? {
    val names = line.removePrefix("diff --git ").takeIf { it != line } ?: return null
    if (names.startsWith('"') || names.endsWith('"')) {
        val cut = if (names.startsWith('"')) closingQuote(names) + 1 else names.indexOf(" \"")
        if (cut <= 0 || cut >= names.length) return null
        return unquoted(names.substring(0, cut)).removePrefix("a/") to unquoted(names.substring(cut + 1)).removePrefix("b/")
    }
    val old = names.substring(0, names.length / 2)
    val new = names.substring(names.length / 2).removePrefix(" ")
    return if (old.removePrefix("a/") == new.removePrefix("b/")) old.removePrefix("a/") to new.removePrefix("b/") else null
}

private fun closingQuote(text: String): Int {
    var at = 1
    while (at < text.length && text[at] != '"') at += if (text[at] == '\\') 2 else 1
    return at
}

/** Git ends an unquoted name that has a space with a tab. */
private fun pathOf(name: String, prefix: String): String? =
    unquoted(name.removeSuffix("\t")).takeIf { it != NO_FILE }?.removePrefix(prefix)

private val ESCAPES = mapOf('a' to 7, 'b' to 8, 't' to 9, 'n' to 10, 'v' to 11, 'f' to 12, 'r' to 13)

/** Undoes git's quoting of a name: C escapes, with other bytes of UTF-8 as three octal digits. */
private fun unquoted(name: String): String {
    if (name.length < 2 || !name.startsWith('"') || !name.endsWith('"')) return name
    val bytes = mutableListOf<Byte>()
    var at = 1
    while (at < name.length - 1) {
        val octal = if (name[at] == '\\' && at + 3 < name.length) name.substring(at + 1, at + 4).toIntOrNull(8) else null
        when {
            octal != null -> {
                bytes += octal.toByte()
                at += 4
            }
            name[at] == '\\' -> {
                bytes += (ESCAPES[name[at + 1]] ?: name[at + 1].code).toByte()
                at += 2
            }
            else -> {
                val stop = name.indexOf('\\', at).let { if (it < 0) name.length - 1 else it }
                bytes += name.substring(at, stop).encodeToByteArray().toList()
                at = stop
            }
        }
    }
    return bytes.toByteArray().decodeToString()
}
