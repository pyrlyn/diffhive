package dev.pyrlyn.diffhive

/**
 * A line of one exact revision, the form in which a host takes a comment. [path] is [FileDiff.path] on both sides, as
 * GitHub wants it for a renamed file too.
 */
data class LineAnchor(val key: ReviewKey, val revision: String, val path: String, val side: DiffSide, val line: Int)

/** What one entry of the long list shows. The numbers are indexes into [ReviewDiff.files], its hunks and their rows. */
sealed interface DiffEntry {
    val file: Int

    data class FileHeader(override val file: Int) : DiffEntry

    /** The file is binary, has a [DiffGap] or has no changed rows. */
    data class Notice(override val file: Int) : DiffEntry

    data class HunkHeader(override val file: Int, val hunk: Int) : DiffEntry

    data class Row(override val file: Int, val hunk: Int, val row: Int) : DiffEntry
}

enum class DiffStop { FILE, HUNK }

/**
 * All files of a review at one revision as a single list for a reader that draws only what is in view. Entries are
 * worked out when asked for, so a large diff costs no more than its hunks.
 */
class ReviewDiff(val key: ReviewKey, val revision: String, val files: List<FileDiff>) {
    private class Section(val start: Int, val file: Int, val hunk: Int)

    private val sections = mutableListOf<Section>()

    /** Number of entries. */
    val size: Int

    init {
        var start = 0
        fun add(file: Int, hunk: Int, length: Int) {
            sections += Section(start, file, hunk)
            start += length
        }
        files.forEachIndexed { file, diff ->
            add(file, FILE_HEADER, 1)
            diff.hunks.forEachIndexed { hunk, rows -> add(file, hunk, 1 + rows.rows.size) }
            // After the rows: that is where the reader runs out of them.
            if (diff.hunks.isEmpty() || diff.binary || diff.gap != null) add(file, NOTICE, 1)
        }
        size = start
    }

    operator fun get(index: Int): DiffEntry {
        if (index !in 0 until size) throw IndexOutOfBoundsException("entry $index of $size")
        val section = sections[sectionAt(index)]
        return when {
            section.hunk == FILE_HEADER -> DiffEntry.FileHeader(section.file)
            section.hunk == NOTICE -> DiffEntry.Notice(section.file)
            index == section.start -> DiffEntry.HunkHeader(section.file, section.hunk)
            else -> DiffEntry.Row(section.file, section.hunk, index - section.start - 1)
        }
    }

    fun row(entry: DiffEntry.Row): DiffRow = files[entry.file].hunks[entry.hunk].rows[entry.row]

    /** The next or previous file or hunk from [index]; [index] itself at the end, since navigation does not wrap. */
    fun step(index: Int, stop: DiffStop, direction: Direction): Int {
        val stops = { section: Section -> if (stop == DiffStop.FILE) section.hunk == FILE_HEADER else section.hunk >= 0 }
        val found = when (direction) {
            Direction.NEXT -> sections.firstOrNull { it.start > index && stops(it) }
            Direction.PREVIOUS -> sections.lastOrNull { it.start < index && stops(it) }
        }
        return found?.start ?: index
    }

    /** Where a comment on this entry belongs: a removed line on the old side, any other on the new one. Null without a line. */
    fun anchorAt(index: Int): LineAnchor? {
        val entry = get(index) as? DiffEntry.Row ?: return null
        val row = row(entry)
        val side = if (row.kind == DiffKind.REMOVED) DiffSide.OLD else DiffSide.NEW
        return row.lineOn(side)?.let { LineAnchor(key, revision, files[entry.file].path, side, it) }
    }

    /** The entry of [anchor], or null when it is for another review or revision, or its line is not in this diff. */
    fun indexOf(anchor: LineAnchor): Int? {
        if (anchor.key != key || anchor.revision != revision) return null
        for (section in sections) {
            if (section.hunk < 0 || files[section.file].path != anchor.path) continue
            val row = files[section.file].hunks[section.hunk].rows.indexOfFirst { it.lineOn(anchor.side) == anchor.line }
            if (row >= 0) return section.start + 1 + row
        }
        return null
    }

    private fun sectionAt(index: Int): Int {
        val found = sections.binarySearchBy(index) { it.start }
        return if (found >= 0) found else -found - 2
    }

    private companion object {
        const val FILE_HEADER = -1
        const val NOTICE = -2
    }
}

private fun DiffRow.lineOn(side: DiffSide): Int? = if (side == DiffSide.OLD) oldLine else newLine
