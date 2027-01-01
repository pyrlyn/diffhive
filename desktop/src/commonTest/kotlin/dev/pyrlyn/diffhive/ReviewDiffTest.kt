package dev.pyrlyn.diffhive

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class ReviewDiffTest {
    private val key = ReviewKey("github.com", "me", "example", "atlas", 42)
    private val twoHunks = "@@ -1,2 +1,2 @@\n a\n-b\n+c\n@@ -10 +10,2 @@\n d\n+e"
    private val diff = ReviewDiff(
        key,
        "head-1",
        listOf(
            fileDiffOf("old.kt", "new.kt", FileChange.RENAMED, twoHunks),
            FileDiff("logo.bin", "logo.bin", FileChange.MODIFIED, binary = true),
            fileDiffOf("gone.kt", null, FileChange.DELETED, "@@ -1,9 +0,0 @@\n-x"),
        ),
    )

    @Test fun theListHoldsEveryFileHunkAndRowOnce() {
        val expected = listOf(
            DiffEntry.FileHeader(0),
            DiffEntry.HunkHeader(0, 0), DiffEntry.Row(0, 0, 0), DiffEntry.Row(0, 0, 1), DiffEntry.Row(0, 0, 2),
            DiffEntry.HunkHeader(0, 1), DiffEntry.Row(0, 1, 0), DiffEntry.Row(0, 1, 1),
            DiffEntry.FileHeader(1), DiffEntry.Notice(1),
            DiffEntry.FileHeader(2), DiffEntry.HunkHeader(2, 0), DiffEntry.Row(2, 0, 0), DiffEntry.Notice(2),
        )
        assertEquals(expected, List(diff.size) { diff[it] })
        assertEquals("e", diff.row(DiffEntry.Row(0, 1, 1)).text)
        for (outside in listOf(-1, diff.size)) assertFailsWith<IndexOutOfBoundsException> { diff[outside] }
        assertEquals(0, ReviewDiff(key, "head-1", emptyList()).size)
    }

    @Test fun navigationStopsAtFilesAndHunksAndDoesNotWrap() {
        fun walk(from: Int, stop: DiffStop, direction: Direction) =
            generateSequence(from) { at -> diff.step(at, stop, direction).takeIf { it != at } }.toList()
        assertEquals(listOf(0, 1, 5, 11), walk(0, DiffStop.HUNK, Direction.NEXT))
        assertEquals(listOf(13, 11, 5, 1), walk(13, DiffStop.HUNK, Direction.PREVIOUS))
        assertEquals(listOf(3, 8, 10), walk(3, DiffStop.FILE, Direction.NEXT))
        assertEquals(listOf(9, 8, 0), walk(9, DiffStop.FILE, Direction.PREVIOUS))
    }

    @Test fun anAnchorLeadsBackToItsLine() {
        assertEquals(LineAnchor(key, "head-1", "new.kt", DiffSide.OLD, 2), diff.anchorAt(3))
        assertEquals(LineAnchor(key, "head-1", "new.kt", DiffSide.NEW, 2), diff.anchorAt(4))
        assertEquals(LineAnchor(key, "head-1", "gone.kt", DiffSide.OLD, 1), diff.anchorAt(12))
        for (index in 0 until diff.size) {
            val anchor = diff.anchorAt(index)
            if (diff[index] is DiffEntry.Row) assertEquals(index, diff.indexOf(anchor!!)) else assertNull(anchor)
        }
    }

    @Test fun anAnchorOfAnotherRevisionOrReviewLeadsNowhere() {
        val anchor = diff.anchorAt(4)!!
        assertNull(diff.indexOf(anchor.copy(revision = "head-2")))
        assertNull(diff.indexOf(anchor.copy(key = key.copy(account = "other"))))
        assertNull(diff.indexOf(anchor.copy(line = 5)), "the line is not in the diff")
        assertNull(diff.indexOf(anchor.copy(path = "old.kt")))
    }

    @Test fun aLargeDiffIsReadByIndex() {
        val patch = buildString {
            append("@@ -0,0 +1,40000 @@")
            repeat(40_000) { append("\n+line ").append(it) }
        }
        val large = ReviewDiff(key, "head-1", List(50) { fileDiffOf(null, "f$it", FileChange.ADDED, patch) })
        assertEquals(50 * 40_002, large.size)
        assertEquals(DiffEntry.Row(49, 0, 39_999), large[large.size - 1])
        assertEquals(large.size - 1, large.indexOf(LineAnchor(key, "head-1", "f49", DiffSide.NEW, 40_000)))
    }
}
